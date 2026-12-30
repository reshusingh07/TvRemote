package com.tvremote.app

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tvremote.androidtv.AtvAddress
import com.tvremote.androidtv.AtvException
import com.tvremote.androidtv.AtvPairing
import com.tvremote.androidtv.AtvSession
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.discoverAndroidTvs
import com.tvremote.androidtv.loadKeystoreIdentity
import java.io.IOException
import javax.net.SocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class PocState(
    val tvs: List<DiscoveredTv> = emptyList(),
    val awaitingCode: Boolean = false,
    val wrongCode: Boolean = false,
    val paired: Set<String> = emptySet(),
    val connectedTo: String? = null,
    val status: AtvStatus = AtvStatus(),
    val log: List<String> = emptyList(),
)

/**
 * A network handle dies with its network (hotspot or Wi-Fi restarted), so every other try goes without it.
 * Ends when [attempt] returns false.
 */
internal suspend fun retryWithAndWithoutNetwork(delayMs: Long, attempt: suspend (useNetwork: Boolean) -> Boolean) {
    var useNetwork = true
    while (attempt(useNetwork)) {
        useNetwork = !useNetwork
        delay(delayMs)
    }
}

class PocViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(PocState())
    val state: StateFlow<PocState> = _state.asStateFlow()

    private val savedKeys = application.getSharedPreferences("paired", Context.MODE_PRIVATE)
    private val identity = viewModelScope.async(Dispatchers.IO) {
        val start = SystemClock.elapsedRealtime()
        loadKeystoreIdentity().also { log("Identity ready in ${SystemClock.elapsedRealtime() - start} ms") }
    }

    private val lastTv = application.getSharedPreferences("last", Context.MODE_PRIVATE)
    private var openedAt = 0L
    private var target: DiscoveredTv? = null
    private var search: Job? = null
    private var connection: Job? = null
    private var session: AtvSession? = null
    private var pairing: AtvPairing? = null
    private var pairingTv: DiscoveredTv? = null

    init {
        _state.update { it.copy(paired = savedKeys.all.keys.toSet()) }
    }

    /** Tries the last known address at once; the search corrects it if the TV has moved. */
    fun start() {
        openedAt = SystemClock.elapsedRealtime()
        val name = lastTv.getString("name", null)
        val host = lastTv.getString("host", null)
        if (name != null && host != null && connection?.isActive != true) connect(DiscoveredTv(name, host, null))
        startSearch()
    }

    fun stop() {
        search?.cancel()
        connection?.cancel()
    }

    private fun startSearch() {
        search?.cancel()
        search = viewModelScope.launch {
            log("Searching")
            discoverAndroidTvs(getApplication())
                .catch { log("Search failed: $it") }
                .collect { tvs ->
                    log("Found: ${tvs.joinToString { "${it.name} ${it.host} network=${it.network}" }}")
                    _state.update { it.copy(tvs = tvs) }
                    val moved = tvs.find { it.name == target?.name && it.host != target?.host }
                    if (moved != null && connection?.isActive == true && !_state.value.status.ready) connect(moved)
                }
        }
    }

    fun connect(tv: DiscoveredTv) {
        val previous = connection
        target = tv
        connection = viewModelScope.launch {
            previous?.cancelAndJoin()
            val tvKey = savedKeys.getString(tv.name, null)
            if (tvKey == null) {
                log("Pair with ${tv.name} first")
                return@launch
            }
            // shortcut: fixed retry delay, replace with backoff and network callbacks in Phase 1
            retryWithAndWithoutNetwork(RETRY_DELAY_MS) { useNetwork ->
                val latest = _state.value.tvs.find { it.name == tv.name } ?: tv
                serve(if (useNetwork) latest else latest.copy(network = null), tvKey)
            }
        }
    }

    /** Returns whether trying again can help. */
    private suspend fun serve(tv: DiscoveredTv, tvKey: String): Boolean = coroutineScope {
        val phone = identity.await()
        val start = SystemClock.elapsedRealtime()
        val session = AtvSession(tv.address(), phone, tvKey, onMessage = { log("TV: $it") })
        this@PocViewModel.session = session
        val watcher = launch {
            session.status.collect { status ->
                if (status.ready && !_state.value.status.ready) {
                    val now = SystemClock.elapsedRealtime()
                    log("Connected in ${now - start} ms, ${now - openedAt} ms after opening the app")
                    lastTv.edit { putString("name", tv.name).putString("host", tv.host) }
                }
                _state.update { it.copy(connectedTo = tv.name.takeIf { status.ready }, status = status) }
            }
        }
        try {
            session.run()
        } catch (e: IOException) {
            log("Connection ended after ${SystemClock.elapsedRealtime() - start} ms: ${e.describe()}")
            e !is AtvException
        } finally {
            watcher.cancel()
            _state.update { it.copy(connectedTo = null, status = AtvStatus()) }
        }
    }

    fun disconnect() {
        connection?.cancel()
    }

    fun pair(tv: DiscoveredTv) {
        connection?.cancel()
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
                val key = attempt.finish(code.trim())
                savedKeys.edit { putString(tv.name, key) }
                _state.update { it.copy(paired = it.paired + tv.name) }
                log("Paired with ${tv.name}")
                closePairing()
                connect(tv)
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
        if (session?.sendKey(keyCode) != true) log("Not connected, key dropped")
    }

    fun type(text: String) {
        if (text.isNotEmpty() && session?.sendText(text) != true) log("Not connected, text dropped")
    }

    fun open(link: String) {
        if (link.isBlank()) {
            log("Enter a link first")
            return
        }
        if (session?.openLink(link) != true) log("Not connected, link dropped")
    }

    /** Times volume key → volume report, the only command this TV protocol answers. Ends at the starting volume. */
    fun measureDelay() {
        val session = session ?: return
        viewModelScope.launch {
            val times = mutableListOf<Long>()
            repeat(20) { step ->
                val before = session.status.value.volume
                val start = SystemClock.elapsedRealtimeNanos()
                session.sendKey(if (step % 2 == 0) KeyEvent.KEYCODE_VOLUME_UP else KeyEvent.KEYCODE_VOLUME_DOWN)
                withTimeoutOrNull(2_000) { session.status.first { it.volume != before } }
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
        target?.takeIf { it.name in _state.value.paired }?.let(::connect)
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
        Log.i("TvRemotePoc", line)
        _state.update { it.copy(log = (listOf(line) + it.log).take(40)) }
    }

    private companion object {
        const val RETRY_DELAY_MS = 1_000L
    }
}
