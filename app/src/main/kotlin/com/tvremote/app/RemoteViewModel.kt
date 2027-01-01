package com.tvremote.app

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tvremote.androidtv.AtvAddress
import com.tvremote.androidtv.AtvException
import com.tvremote.androidtv.AtvPairing
import com.tvremote.androidtv.AtvSession
import com.tvremote.androidtv.ClientIdentity
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.KeyAction
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
import com.tvremote.androidtv.TvConnection
import com.tvremote.androidtv.discoverAndroidTvs
import com.tvremote.androidtv.loadKeystoreIdentity
import com.tvremote.androidtv.networkArrivals
import com.tvremote.androidtv.replaceKeystoreIdentity
import java.io.IOException
import javax.net.SocketFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class Voice {
    OFF,

    /** Waiting for the TV. The microphone is still off. */
    STARTING,
    LISTENING,

    /** The TV has heard enough and is still showing its voice search. */
    PROCESSING,

    /** The TV has moved on. It never tells whether it understood. */
    DONE,
    FAILED,
}

private const val ASSISTANT = "com.google.android.katniss"

/** Often the TV is faster than this, which would only flicker. */
private const val PROCESSING_MIN_MILLIS = 450L
private const val PROCESSING_MAX_MILLIS = 2_000L
private const val DONE_MILLIS = 700L

internal data class RemoteState(
    /** Null until the storage has been read. */
    val saved: Saved? = null,
    val nearby: List<DiscoveredTv> = emptyList(),
    val isChoosingTv: Boolean = false,
    val isListOpen: Boolean = false,
    /** The TV asked to pair, whether or not it is showing its code yet. */
    val pairingWith: DiscoveredTv? = null,
    val awaitingCode: Boolean = false,
    /** Counted, so that a second wrong code can be told from the first. */
    val wrongCodes: Int = 0,
    /** The TV ended the pairing before it got its code. */
    val hasCodeExpired: Boolean = false,
    val pairingFailed: Boolean = false,
    /** Key of a TV that was just paired and got a number, because another one has its name. */
    val needsName: String? = null,
    val currentKey: String? = null,
    /** The phone's own key, without which no TV can be paired or used. */
    val hasPhoneKeyFailed: Boolean = false,
    val connection: ConnectionState = ConnectionState(),
    val voice: Voice = Voice.OFF,
) {
    val current: SavedTv?
        get() = saved?.run { tvs.find { it.key == currentKey } ?: tvs.find { it.key == lastUsed } ?: tvs.firstOrNull() }
}

internal enum class Screen { WELCOME, PHONE_KEY, CHOOSE_TV, ENTER_CODE, REMOTE }

/** Null while the storage is still being read, so that Welcome does not flash by on every start. */
internal fun screenFor(state: RemoteState, isAllowed: Boolean): Screen? = when {
    state.saved == null -> null
    !isAllowed -> Screen.WELCOME
    state.hasPhoneKeyFailed -> Screen.PHONE_KEY
    state.awaitingCode -> Screen.ENTER_CODE
    state.isChoosingTv || state.saved.tvs.isEmpty() -> Screen.CHOOSE_TV
    else -> Screen.REMOTE
}

/** After a reset the TV may have a new address, so the search result comes first. Of several, none is guessed. */
internal fun RemoteState.locationToPairAgain(tv: SavedTv): DiscoveredTv {
    val named = nearby.filter { it.name == tv.name }
    return named.find { it.host == tv.host } ?: named.singleOrNull() ?: DiscoveredTv(tv.name, tv.host, network = null)
}

/** The saved TV that [tv] is after a reset. With several of that name around, it may just as well be another one. */
internal fun RemoteState.replacedBy(tv: DiscoveredTv): SavedTv? =
    current?.takeIf { old -> connection.phase == Phase.IDENTITY_CHANGED && old.name == tv.name && nearby.count { it.name == tv.name } <= 1 }

/** [openSession] and [openPairing] replace the real connections, null uses the TV's address and the phone's identity. */
internal class RemoteViewModel @JvmOverloads constructor(
    application: Application,
    private val loadIdentity: suspend (mayCreate: Boolean) -> ClientIdentity = ::loadKeystoreIdentity,
    private val replaceIdentity: suspend () -> ClientIdentity = ::replaceKeystoreIdentity,
    private val openPairing: ((tv: DiscoveredTv) -> AtvPairing)? = null,
    private val openSession: ((tv: SavedTv, location: DiscoveredTv) -> AtvSession)? = null,
) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(RemoteState())
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    /** From 0 to 1. Apart from [state], because it changes 50 times a second. */
    val voiceLevel: StateFlow<Float> get() = _voiceLevel
    private val _voiceLevel = MutableStateFlow(0f)

    private val isDebugBuild = application.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val store = SavedTvStore(application.savedTvFile)
    private var identity = loadingIdentity(::savedIdentity)

    private var openedAt = 0L
    private var running: Job? = null

    /** A pairing can still end after the user has left the app. */
    private var hasLeft = false
    private var connecting: Job? = null

    @Volatile
    private var connection: TvConnection? = null
    private var pairing: AtvPairing? = null
    private var checking: Job? = null
    private var speaking: Job? = null

    init {
        viewModelScope.launch {
            store.saved.catch {
                if (it !is IOException) throw it
                log("Saved TVs cannot be read: ${it.describe()}")
                emit(Saved())
            }.collect { saved -> _state.update { it.copy(saved = saved) } }
        }
    }

    /** The one the paired TVs know. Without any, a new one costs nothing. */
    private suspend fun savedIdentity() = loadIdentity(_state.first { it.saved != null }.saved?.tvs.isNullOrEmpty())

    private fun loadingIdentity(load: suspend () -> ClientIdentity) = viewModelScope.async(Dispatchers.IO) {
        val start = SystemClock.elapsedRealtime()
        try {
            load().also { log("Identity ready in ${SystemClock.elapsedRealtime() - start} ms") }
        } catch (e: AtvException.NoPhoneKey) {
            log("No identity: ${e.describe()}")
            _state.update { it.copy(hasPhoneKeyFailed = true) }
            throw e
        }
    }

    fun retryPhoneKey() = reloadIdentity(::savedIdentity)

    /** Every TV has to be paired again afterwards, so only after asking the user. */
    fun replacePhoneKey() = reloadIdentity(replaceIdentity)

    private fun reloadIdentity(load: suspend () -> ClientIdentity) {
        _state.update { it.copy(hasPhoneKeyFailed = false) }
        identity = loadingIdentity(load)
        _state.value.current?.let(::connect)
    }

    /** Connects to the last used TV. Only runs while the app is open, to save battery. */
    fun start() {
        if (running?.isActive == true) return
        hasLeft = false
        openedAt = SystemClock.elapsedRealtime()
        running = viewModelScope.launch {
            launch {
                networkArrivals(getApplication()).collect {
                    log("Network available: $it")
                    connection?.retryNow()
                }
            }
            launch {
                _state.map { it.connection.phase != Phase.CONNECTED || it.isChoosingTv || it.isListOpen }
                    .distinctUntilChanged()
                    .collectLatest { needed -> if (needed) search() }
            }
            _state.first { it.saved != null }
            _state.value.current?.let { if (_state.value.pairingWith == null) connect(it) }
        }
    }

    fun stop() {
        hasLeft = true
        running?.cancel()
        hangUp()
    }

    fun chooseTv() = _state.update { it.copy(isChoosingTv = true, pairingFailed = false) }

    fun stopChoosing() {
        _state.update { it.copy(isChoosingTv = false) }
        if (_state.value.pairingWith != null) cancelPairing()
    }

    /** The list shows which TVs are around, so the search has to run meanwhile. */
    fun showList(isOpen: Boolean) = _state.update { it.copy(isListOpen = isOpen) }

    /** A TV that is already paired only needs connecting. */
    fun choose(tv: DiscoveredTv) {
        val known = _state.value.saved?.tvs?.paired(tv)
        if (known == null) return pair(tv)
        _state.update { it.copy(isChoosingTv = false) }
        connect(known)
    }

    fun connectTo(address: String) {
        // Some keyboards only offer a decimal comma.
        val host = address.trim().replace(',', '.')
        choose(_state.value.nearby.find { it.host == host } ?: DiscoveredTv(host, host, network = null))
    }

    private suspend fun search() {
        log("Searching")
        discoverAndroidTvs(getApplication(), onAnswer = ::retryIfWaitingFor).collect { tvs ->
            log("Found: ${tvs.joinToString { "${it.name} ${it.host} network=${it.network}" }}")
            _state.update { it.copy(nearby = tvs) }
            tvs.forEach { retryIfWaitingFor(it.name) }
        }
    }

    private fun retryIfWaitingFor(name: String) {
        connection?.takeIf { it.tv.name == name }?.seen()
    }

    fun connect(tv: SavedTv) {
        if (_state.value.pairingWith != null) viewModelScope.launch { closePairing() }
        viewModelScope.launch { store("remember ${tv.name}") { use(tv.key) } }
        val previous = connecting
        hangUp()
        if (hasLeft) return _state.update { it.copy(currentKey = tv.key, connection = ConnectionState()) }
        // Right away, or leaving the app now would bring back the old TV.
        _state.update { it.copy(currentKey = tv.key, connection = ConnectionState(Phase.CONNECTING)) }
        connecting = viewModelScope.launch {
            // Also when this one is cancelled itself, so that the next one waits for all of them.
            withContext(NonCancellable) { previous?.join() }
            ensureActive()
            keepConnected(tv)
        }
    }

    /** Until the user connects again, or leaves the app and comes back. */
    fun disconnect() {
        hangUp()
        _state.update { it.copy(connection = ConnectionState()) }
    }

    /** Keys are refused right away, because the old TV may no longer get them. */
    private fun hangUp() {
        connecting?.cancel()
        speaking?.cancel()
        connection = null
    }

    private suspend fun keepConnected(tv: SavedTv) {
        var startedAt = 0L
        val next = TvConnection(
            tv = tv,
            nearby = { _state.value.nearby },
            open = { location ->
                startedAt = SystemClock.elapsedRealtime()
                log("Trying ${location.host} network=${location.network}")
                openSession?.invoke(tv, location)
                    ?: AtvSession(location.address(), identity.await(), tv.key, onMessage = { if (isDebugBuild) log("TV: $it") })
            },
            onConnected = { location ->
                val now = SystemClock.elapsedRealtime()
                log("Connected in ${now - startedAt} ms, ${now - openedAt} ms after opening the app")
                // A TV added by address gets its own name once the search has seen it.
                val name = _state.value.nearby.find { it.host == location.host }?.name ?: location.name
                store("save the TV address") { save(tv.copy(name = name, host = location.host)) }
            },
            onLost = { session, cause ->
                val after = SystemClock.elapsedRealtime() - startedAt
                log("Ended after $after ms, ${session.pings} pings, last heard ${session.silence} ago: ${cause.describe()}")
            },
        )
        connection = next
        // Until this one has ended, the user may already have chosen another TV.
        fun show(now: ConnectionState) = _state.update { if (it.currentKey == tv.key) it.copy(connection = now) else it }
        val watcher = viewModelScope.launch {
            next.state.collect { now ->
                if (now.phase != _state.value.connection.phase) log("State: ${now.phase}")
                show(now)
            }
        }
        try {
            next.run()
        } catch (e: AtvException.NoPhoneKey) {
            log("Cannot connect without an identity")
        } finally {
            watcher.cancel()
            connection = null
            show(next.state.value)
        }
    }

    fun forget(tv: SavedTv) {
        viewModelScope.launch {
            val wasCurrent = _state.value.current?.key == tv.key
            // Joined, because a connection that is just starting would save the TV again.
            if (wasCurrent) {
                connecting?.cancelAndJoin()
                // Whatever was wrong with this TV says nothing about the next one.
                _state.update { it.copy(connection = ConnectionState()) }
            }
            store("forget ${tv.name}") { forget(tv.key) }
        }
    }

    /** An empty label brings back the TV's own name. */
    fun rename(tv: SavedTv, label: String) {
        viewModelScope.launch { store("rename ${tv.name}") { rename(tv.key, label.trim()) } }
    }

    fun stopNaming() = _state.update { it.copy(needsName = null) }

    fun useSwipePad(isSwipePad: Boolean) {
        viewModelScope.launch { store("save the pad choice") { useSwipePad(isSwipePad) } }
    }

    private suspend fun store(what: String, change: suspend SavedTvStore.() -> Unit) {
        try {
            store.change()
        } catch (e: IOException) {
            log("Could not $what: ${e.describe()}")
        }
    }

    fun pairAgain() {
        val tv = _state.value.current ?: return
        pair(_state.value.locationToPairAgain(tv))
    }

    private fun pair(tv: DiscoveredTv) {
        if (_state.value.pairingWith != null) return
        // A TV that no longer accepts this phone needs a new code, even though its key is known.
        val refusing = _state.value.takeIf { it.connection.phase == Phase.PAIR_AGAIN }?.current?.key
        val known = _state.value.saved?.tvs.orEmpty().filter { it.key != refusing }.associateBy { it.key }
        hangUp()
        _state.update { it.copy(pairingWith = tv, pairingFailed = false) }
        viewModelScope.launch {
            var attempt: AtvPairing? = null
            try {
                val identity = identity.await()
                if (_state.value.pairingWith !== tv) return@launch
                attempt = openPairing?.invoke(tv) ?: AtvPairing(tv.address(), identity)
                pairing = attempt
                val moved = known[attempt.start("TV Remote PoC", known.keys)]?.copy(host = tv.host)
                if (pairing !== attempt) return@launch
                if (moved != null) {
                    log("Already paired with ${moved.name}, now at ${moved.host}")
                    store("save the TV address") { save(moved) }
                    if (pairing !== attempt) return@launch
                    _state.update { it.copy(isChoosingTv = false) }
                    return@launch connect(moved)
                }
                log("The TV is showing a code")
                _state.update { it.copy(awaitingCode = true) }
                attempt.awaitEnd()
                // The TV also hangs up after the right code.
                checking?.join()
                if (pairing !== attempt) return@launch
                log("The TV ended the pairing")
                _state.update { it.copy(hasCodeExpired = true) }
            } catch (e: IOException) {
                // Closing the socket is how a pairing is cancelled, so that is not a failure to report.
                if (pairing !== attempt) return@launch
                log("Pairing failed to start: ${e.describe()}")
                failPairing()
            }
        }
    }

    fun requestNewCode() {
        val tv = _state.value.pairingWith ?: return
        viewModelScope.launch {
            closePairing()
            pair(tv)
        }
    }

    fun cancelPairing() {
        viewModelScope.launch { abandonPairing() }
    }

    fun submitCode(code: String) {
        val attempt = pairing ?: return
        val tv = _state.value.pairingWith ?: return
        val previous = checking
        checking = viewModelScope.launch {
            // One at a time, because the answers do not say which code they are for.
            previous?.join()
            if (pairing !== attempt || _state.value.hasCodeExpired) return@launch
            log("Sending code")
            try {
                val replaced = _state.value.replacedBy(tv)
                val paired = SavedTv(attempt.finish(code), tv.name, tv.host, replaced?.label.orEmpty())
                val wanted = _state.value.saved?.tvs?.find { it.key == paired.key } ?: paired
                store.save(paired, replaced?.key)
                log("Paired with ${tv.name}")
                val saved = store.saved.first()
                val isNumbered = saved.tvs.any { it.key == paired.key && it.label != wanted.label }
                closePairing {
                    copy(saved = saved, currentKey = paired.key, connection = ConnectionState(), isChoosingTv = false, needsName = paired.key.takeIf { isNumbered })
                }
                connect(paired)
            } catch (e: AtvException.WrongCode) {
                if (pairing !== attempt) return@launch
                log("Wrong code")
                _state.update { it.copy(wrongCodes = it.wrongCodes + 1) }
            } catch (e: IOException) {
                if (pairing !== attempt) return@launch
                log("Pairing failed: ${e.describe()}")
                failPairing()
            }
        }
    }

    /** Each of these is false when the TV did not get the command. */
    fun key(keyCode: Int): Boolean = send("key") { sendKey(keyCode) }

    /** Every hold has to be ended, or the key stays down on the TV. */
    fun hold(keyCode: Int, isHeld: Boolean): Boolean =
        send("hold") { sendKey(keyCode, if (isHeld) KeyAction.HOLD_START else KeyAction.HOLD_END) }

    fun type(text: String): Boolean = send("text") { sendText(text) }

    /** Lets the TV listen through this phone until it has heard enough. Called again meanwhile, it stops. */
    fun speak() {
        val previous = speaking
        val isStop = previous?.isActive == true && _state.value.voice != Voice.DONE
        previous?.cancel()
        if (isStop) return
        speaking = viewModelScope.launch {
            // It may still be releasing the microphone.
            previous?.join()
            var end = Voice.FAILED
            try {
                show(Voice.STARTING)
                val tv = connection
                val sound = microphone(onLevel = { _voiceLevel.value = it })
                    .onStart { show(Voice.LISTENING) }
                    .onCompletion { _voiceLevel.value = 0f }
                if (tv?.speak(sound) == true) {
                    show(Voice.PROCESSING)
                    delay(PROCESSING_MIN_MILLIS)
                    withTimeoutOrNull(PROCESSING_MAX_MILLIS - PROCESSING_MIN_MILLIS) { tv.state.first { it.status.foregroundApp != ASSISTANT } }
                    show(Voice.DONE)
                    delay(DONE_MILLIS)
                    end = Voice.OFF
                } else {
                    log("The TV did not listen until the end")
                }
            } catch (e: CancellationException) {
                end = Voice.OFF
                throw e
            } catch (e: IOException) {
                log("Voice failed: ${e.describe()}")
            } finally {
                show(end)
            }
        }
    }

    private fun show(voice: Voice) = _state.update { it.copy(voice = voice) }

    fun forgetVoiceFailure() = _state.update { if (it.voice == Voice.FAILED) it.copy(voice = Voice.OFF) else it }

    private fun send(what: String, command: AtvSession.() -> Boolean): Boolean {
        val isSent = connection?.send(command) == true
        if (!isSent) log("Not connected, $what dropped")
        return isSent
    }

    override fun onCleared() {
        // Closing a TLS socket writes to the network, which the main thread may not do.
        pairing?.let { Thread(it::close).start() }
    }

    /** Pairing again interrupts the connection, so an unfinished attempt has to bring it back. */
    private suspend fun abandonPairing(next: RemoteState.() -> RemoteState = { this }) {
        closePairing(next)
        _state.value.current?.let(::connect)
    }

    private suspend fun failPairing() = abandonPairing { copy(isChoosingTv = true, pairingFailed = true) }

    /** [next] is part of the same change, or another screen would show for a moment. */
    private suspend fun closePairing(next: RemoteState.() -> RemoteState = { this }) {
        val old = pairing
        pairing = null
        _state.update { it.copy(pairingWith = null, awaitingCode = false, wrongCodes = 0, hasCodeExpired = false).next() }
        withContext(Dispatchers.IO) { old?.close() }
    }

    private fun DiscoveredTv.address() = AtvAddress(host, network?.socketFactory ?: SocketFactory.getDefault())

    private fun Throwable.describe() =
        generateSequence(this) { it.cause }.joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }

    private fun log(line: String) {
        if (isDebugBuild) Log.i("TvRemote", line)
    }
}
