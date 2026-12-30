package com.tvremote.app

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tvremote.androidtv.AtvAddress
import com.tvremote.androidtv.AtvException
import com.tvremote.androidtv.AtvPairing
import com.tvremote.androidtv.AtvSession
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.DiscoveredTv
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
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.withTimeoutOrNull

data class PocState(
    val saved: List<SavedTv> = emptyList(),
    val nearby: List<DiscoveredTv> = emptyList(),
    val searchAsked: Boolean = false,
    val awaitingCode: Boolean = false,
    val wrongCode: Boolean = false,
    val current: SavedTv? = null,
    val connection: ConnectionState = ConnectionState(),
    val log: List<String> = emptyList(),
)

class PocViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(PocState())
    val state: StateFlow<PocState> = _state.asStateFlow()

    private val isDebugBuild = application.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val store = SavedTvStore(application.savedTvFile)
    private val savedTvs = store.tvs.catch {
        if (it !is IOException) throw it
        log("Saved TVs cannot be read: ${it.describe()}")
        emit(emptyList())
    }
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
    private var pairingTv: DiscoveredTv? = null

    init {
        viewModelScope.launch { savedTvs.collect { saved -> _state.update { it.copy(saved = saved) } } }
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
                _state.map { it.connection.phase != Phase.CONNECTED || it.searchAsked }
                    .distinctUntilChanged()
                    .collectLatest { needed -> if (needed) search() }
            }
            val last = savedTvs.first().firstOrNull()
            if (last != null && pairing == null) connect(last)
        }
    }

    fun stop() {
        running?.cancel()
        connecting?.cancel()
    }

    fun searchForMore() = _state.update { it.copy(searchAsked = true) }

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
        val previous = connecting
        connecting = viewModelScope.launch {
            previous?.cancelAndJoin()
            keepConnected(tv)
        }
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
                _state.update { it.copy(searchAsked = false) }
                try {
                    store.save(tv.copy(name = location.name, host = location.host))
                } catch (e: IOException) {
                    log("TV address not saved: ${e.describe()}")
                }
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
                _state.update { it.copy(current = tv, connection = now) }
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

    fun disconnect() {
        connecting?.cancel()
    }

    fun forget(tv: SavedTv) {
        if (_state.value.current?.key == tv.key) disconnect()
        viewModelScope.launch {
            try {
                store.forget(tv.key)
                log("Forgot ${tv.name}")
            } catch (e: IOException) {
                log("Could not forget ${tv.name}: ${e.describe()}")
            }
        }
    }

    fun pair(tv: DiscoveredTv) {
        connecting?.cancel()
        viewModelScope.launch {
            closePairing()
            try {
                val attempt = AtvPairing(tv.address(), identity.await())
                pairing = attempt
                pairingTv = tv
                attempt.start("TV Remote PoC")
                log("The TV is showing a code")
                _state.update { it.copy(awaitingCode = true) }
            } catch (e: IOException) {
                log("Pairing failed to start: ${e.describe()}")
                abandonPairing()
            }
        }
    }

    fun cancelPairing() {
        viewModelScope.launch { abandonPairing() }
    }

    fun submitCode(code: String) {
        val attempt = pairing ?: return
        val tv = pairingTv ?: return
        log("Sending code")
        _state.update { it.copy(wrongCode = false) }
        viewModelScope.launch {
            try {
                val paired = SavedTv(attempt.finish(code.trim()), tv.name, tv.host)
                store.save(paired)
                log("Paired with ${tv.name}")
                val replaced = _state.value.takeIf { it.connection.phase == Phase.IDENTITY_CHANGED }?.current
                if (replaced?.name == tv.name) store.forget(replaced.key)
                closePairing()
                connect(paired)
            } catch (e: AtvException.WrongCode) {
                log("Wrong code")
                _state.update { it.copy(wrongCode = true) }
            } catch (e: IOException) {
                log("Pairing failed: ${e.describe()}")
                abandonPairing()
            }
        }
    }

    fun key(keyCode: Int) {
        if (!send { sendKey(keyCode) }) log("Not connected, key dropped")
    }

    fun type(text: String) {
        if (text.isNotEmpty() && !send { sendText(text) }) log("Not connected, text dropped")
    }

    fun open(link: String) {
        if (link.isBlank()) {
            log("Enter a link first")
            return
        }
        if (!send { openLink(link) }) log("Not connected, link dropped")
    }

    private fun send(command: AtvSession.() -> Boolean): Boolean = connection?.send(command) == true

    /** Times volume key → volume report, the only command this TV protocol answers. Ends at the starting volume. */
    fun measureDelay() {
        val connection = connection ?: return
        viewModelScope.launch {
            val times = mutableListOf<Long>()
            repeat(20) { step ->
                val before = connection.state.value.status.volume
                val start = SystemClock.elapsedRealtimeNanos()
                key(if (step % 2 == 0) KeyEvent.KEYCODE_VOLUME_UP else KeyEvent.KEYCODE_VOLUME_DOWN)
                withTimeoutOrNull(2_000) { connection.state.first { it.status.volume != before } }
                    ?.let { times += (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000 }
                delay(150)
            }
            val sorted = times.sorted()
            log("Delay: ${sorted.size}/20 answered, p50 ${sorted.getOrNull(sorted.size / 2)} ms, max ${sorted.lastOrNull()} ms, all $times")
        }
    }

    override fun onCleared() {
        // Closing a TLS socket writes to the network, which the main thread may not do.
        pairing?.let { Thread(it::close).start() }
    }

    /** Pairing again interrupts the connection, so an unfinished attempt has to bring it back. */
    private suspend fun abandonPairing() {
        closePairing()
        val state = _state.value
        state.saved.find { it.key == state.current?.key }?.let(::connect)
    }

    private suspend fun closePairing() {
        val old = pairing
        pairing = null
        pairingTv = null
        _state.update { it.copy(awaitingCode = false, wrongCode = false) }
        withContext(Dispatchers.IO) { old?.close() }
    }

    private fun DiscoveredTv.address() = AtvAddress(host, network?.socketFactory ?: SocketFactory.getDefault())

    private fun Throwable.describe() =
        generateSequence(this) { it.cause }.joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }

    private fun log(line: String) {
        if (isDebugBuild) Log.i("TvRemotePoc", line)
        _state.update { it.copy(log = (listOf(line) + it.log).take(40)) }
    }
}
