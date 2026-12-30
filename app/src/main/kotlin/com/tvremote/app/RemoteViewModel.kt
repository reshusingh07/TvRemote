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
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.KeyAction
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
import com.tvremote.androidtv.TvConnection
import com.tvremote.androidtv.discoverAndroidTvs
import com.tvremote.androidtv.loadKeystoreIdentity
import com.tvremote.androidtv.networkArrivals
import java.io.IOException
import javax.net.SocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class RemoteState(
    /** Null until the storage has been read. */
    val saved: Saved? = null,
    val nearby: List<DiscoveredTv> = emptyList(),
    val isChoosingTv: Boolean = false,
    /** The TV asked to pair, whether or not it is showing its code yet. */
    val pairingWith: DiscoveredTv? = null,
    val awaitingCode: Boolean = false,
    /** Counted, so that a second wrong code can be told from the first. */
    val wrongCodes: Int = 0,
    val pairingFailed: Boolean = false,
    val currentKey: String? = null,
    val connection: ConnectionState = ConnectionState(),
) {
    val current: SavedTv? get() = saved?.tvs?.let { tvs -> tvs.find { it.key == currentKey } ?: tvs.firstOrNull() }
}

internal enum class Screen { WELCOME, CHOOSE_TV, ENTER_CODE, REMOTE }

/** Null while the storage is still being read, so that Welcome does not flash by on every start. */
internal fun screenFor(state: RemoteState, isAllowed: Boolean): Screen? = when {
    state.saved == null -> null
    !isAllowed -> Screen.WELCOME
    state.awaitingCode -> Screen.ENTER_CODE
    state.isChoosingTv || state.saved.tvs.isEmpty() -> Screen.CHOOSE_TV
    else -> Screen.REMOTE
}

internal class RemoteViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(RemoteState())
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    private val isDebugBuild = application.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val store = SavedTvStore(application.savedTvFile)
    private val identity = viewModelScope.async(Dispatchers.IO) {
        val start = SystemClock.elapsedRealtime()
        loadKeystoreIdentity().also { log("Identity ready in ${SystemClock.elapsedRealtime() - start} ms") }
    }

    private var openedAt = 0L
    private var running: Job? = null
    private var connecting: Job? = null

    @Volatile
    private var connection: TvConnection? = null
    private var pairing: AtvPairing? = null
    private var checking: Job? = null

    init {
        viewModelScope.launch {
            store.saved.catch {
                if (it !is IOException) throw it
                log("Saved TVs cannot be read: ${it.describe()}")
                emit(Saved())
            }.collect { saved -> _state.update { it.copy(saved = saved) } }
        }
    }

    /** Connects to the last used TV. Only runs while the app is open, to save battery. */
    fun start() {
        if (running?.isActive == true) return
        openedAt = SystemClock.elapsedRealtime()
        running = viewModelScope.launch {
            launch {
                networkArrivals(getApplication()).collect {
                    log("Network available: $it")
                    connection?.retryNow()
                }
            }
            launch {
                _state.map { it.connection.phase != Phase.CONNECTED || it.isChoosingTv }
                    .distinctUntilChanged()
                    .collectLatest { needed -> if (needed) search() }
            }
            _state.first { it.saved != null }
            _state.value.current?.let { if (_state.value.pairingWith == null) connect(it) }
        }
    }

    fun stop() {
        running?.cancel()
        connecting?.cancel()
    }

    fun chooseTv() = _state.update { it.copy(isChoosingTv = true, pairingFailed = false) }

    fun stopChoosing() {
        _state.update { it.copy(isChoosingTv = false) }
        if (_state.value.pairingWith != null) cancelPairing()
    }

    /** A TV that is already paired only needs connecting. */
    fun choose(tv: DiscoveredTv) {
        val known = _state.value.saved?.tvs?.find { it.name == tv.name && it.host == tv.host }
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
        connection?.takeIf { it.tv.name == name }?.retryNow()
    }

    fun connect(tv: SavedTv) {
        if (_state.value.pairingWith != null) viewModelScope.launch { closePairing() }
        val previous = connecting
        connecting = viewModelScope.launch {
            previous?.cancelAndJoin()
            keepConnected(tv)
        }
    }

    /** Until the user connects again, or leaves the app and comes back. */
    fun disconnect() {
        connecting?.cancel()
    }

    private suspend fun keepConnected(tv: SavedTv) {
        var startedAt = 0L
        val next = TvConnection(
            tv = tv,
            nearby = { _state.value.nearby },
            open = { location ->
                startedAt = SystemClock.elapsedRealtime()
                log("Trying ${location.host} network=${location.network}")
                val address = location.address()
                AtvSession(address, identity.await(), tv.key, onMessage = { if (isDebugBuild) log("TV: $it") })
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
        val watcher = viewModelScope.launch {
            next.state.collect { now ->
                if (now.phase != _state.value.connection.phase) log("State: ${now.phase}")
                _state.update { it.copy(currentKey = tv.key, connection = now) }
            }
        }
        try {
            next.run()
        } finally {
            watcher.cancel()
            connection = null
            _state.update { it.copy(connection = next.state.value) }
        }
    }

    fun forget(tv: SavedTv) {
        viewModelScope.launch {
            val wasCurrent = _state.value.current?.key == tv.key
            // Joined, because a connection that is just starting would save the TV again.
            if (wasCurrent) connecting?.cancelAndJoin()
            store("forget ${tv.name}") { forget(tv.key) }
            if (wasCurrent) _state.value.saved?.tvs?.find { it.key != tv.key }?.let(::connect)
        }
    }

    /** An empty label brings back the TV's own name. */
    fun rename(tv: SavedTv, label: String) {
        viewModelScope.launch { store("rename ${tv.name}") { rename(tv.key, label.trim()) } }
    }

    fun editShortcuts(edit: (List<Shortcut>) -> List<Shortcut>) {
        viewModelScope.launch { store("save the shortcuts") { editShortcuts(edit) } }
    }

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

    /** After a reset the TV may have a new address, so the search result comes first. */
    fun pairAgain() {
        val tv = _state.value.current ?: return
        val named = _state.value.nearby.filter { it.name == tv.name }
        pair(named.find { it.host == tv.host } ?: named.firstOrNull() ?: DiscoveredTv(tv.name, tv.host, network = null))
    }

    private fun pair(tv: DiscoveredTv) {
        if (_state.value.pairingWith != null) return
        connecting?.cancel()
        _state.update { it.copy(pairingWith = tv, pairingFailed = false) }
        viewModelScope.launch {
            var attempt: AtvPairing? = null
            try {
                val identity = identity.await()
                if (_state.value.pairingWith !== tv) return@launch
                attempt = AtvPairing(tv.address(), identity)
                pairing = attempt
                attempt.start("TV Remote PoC")
                if (pairing !== attempt) return@launch
                log("The TV is showing a code")
                _state.update { it.copy(awaitingCode = true) }
            } catch (e: IOException) {
                // Closing the socket is how a pairing is cancelled, so that is not a failure to report.
                if (pairing !== attempt) return@launch
                log("Pairing failed to start: ${e.describe()}")
                failPairing()
            }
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
            if (pairing !== attempt) return@launch
            log("Sending code")
            try {
                val replaced = _state.value.takeIf { it.connection.phase == Phase.IDENTITY_CHANGED }
                    ?.current?.takeIf { it.name == tv.name }
                val paired = SavedTv(attempt.finish(code), tv.name, tv.host, replaced?.label.orEmpty())
                store.save(paired)
                log("Paired with ${tv.name}")
                if (replaced != null && replaced.key != paired.key) store.forget(replaced.key)
                val saved = store.saved.first()
                closePairing { copy(saved = saved, currentKey = paired.key, connection = ConnectionState(), isChoosingTv = false) }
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

    fun open(link: String): Boolean = send("link") { openLink(link) }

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
        _state.update { it.copy(pairingWith = null, awaitingCode = false, wrongCodes = 0).next() }
        withContext(Dispatchers.IO) { old?.close() }
    }

    private fun DiscoveredTv.address() = AtvAddress(host, network?.socketFactory ?: SocketFactory.getDefault())

    private fun Throwable.describe() =
        generateSequence(this) { it.cause }.joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }

    private fun log(line: String) {
        if (isDebugBuild) Log.i("TvRemote", line)
    }
}
