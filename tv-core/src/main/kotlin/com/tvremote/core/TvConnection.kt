package com.tvremote.core

import android.net.Network
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class TvType { ANDROID_TV, APPLE_TV, FIRE_TV }

/**
 * A paired TV. [key] is its fingerprint and the only reliable identity: names repeat and addresses change.
 * [name] is how the TV announces itself, which the search relies on. [label] is the user's own name for it.
 * [port] is only for an Apple TV, the others always use the same ones. [token] is only for a Fire TV, which wants to see it with every command.
 */
data class SavedTv(
    val key: String,
    val name: String,
    val host: String,
    val label: String = "",
    val type: TvType = TvType.ANDROID_TV,
    val port: Int = 0,
    val token: String = "",
) {
    val title: String get() = label.ifEmpty { name }
}

data class DiscoveredTv(
    val name: String,
    val host: String,
    val network: Network?,
    val type: TvType = TvType.ANDROID_TV,
    val port: Int = 0,
)

enum class Phase {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,

    /** Still trying, but it has failed often enough to tell the user. */
    UNREACHABLE,

    /** Ended: the TV no longer accepts this phone. */
    PAIR_AGAIN,

    /** Ended: another TV answers under this name, or this one was reset. */
    IDENTITY_CHANGED,
}

data class ConnectionState(val phase: Phase = Phase.IDLE, val status: AtvStatus = AtvStatus())

/**
 * Keeps one saved TV connected for as long as [run] is running.
 * [nearby] is the latest search result, [open] creates a session for a location.
 */
class TvConnection(
    val tv: SavedTv,
    private val nearby: () -> List<DiscoveredTv>,
    private val open: suspend (DiscoveredTv) -> TvSession,
    private val onConnected: suspend (DiscoveredTv) -> Unit = {},
    private val onLost: (TvSession, IOException) -> Unit = { _, _ -> },
    private val retryDelay: (failures: Int) -> Duration = ::backoff,
) {
    private val _state = MutableStateFlow(ConnectionState())
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val retry = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var session: TvSession? = null

    /** Where the TV was last, which may be newer than [tv]. */
    private var expected = DiscoveredTv(tv.name, tv.host, network = null, tv.type, tv.port)

    /** Ends the current wait between two tries, for when something suggests the TV is reachable again. */
    fun retryNow() {
        if (_state.value.phase != Phase.CONNECTED) retry.trySend(Unit)
    }

    /** False when not connected. The command is dropped, but it does trigger a new try. */
    fun send(command: TvSession.() -> Boolean): Boolean = readySession()?.command() == true

    /** See [TvSession.speak]. */
    suspend fun speak(sound: Flow<ByteArray>): Boolean = readySession()?.speak(sound) == true

    private fun readySession(): TvSession? = session?.takeIf { it.status.value.ready }.also { if (it == null) retryNow() }

    /** Returns only when trying again cannot help; [state] then says why. */
    suspend fun run() {
        var failures = 0
        var waits = 0
        val wrongTvs = mutableSetOf<String>()
        enter(Phase.CONNECTING)
        try {
            while (true) {
                val isLost = failures >= FAILURES_TO_REPORT && nearby().none { it.name == expected.name }
                val places = locations(wrongTvs, isLost)
                // Two tries each, one of them without the network handle.
                val location = if (isLost && places.isNotEmpty()) places[failures / 2 % places.size] else places.firstOrNull()
                if (location != null) {
                    // A network handle dies with its network (hotspot or Wi-Fi restarted), so every other try goes without it.
                    val (wasConnected, cause) = serve(if (failures % 2 == 0) location else location.copy(network = null))
                    when {
                        cause is AtvException.NotPaired -> return enter(Phase.PAIR_AGAIN)
                        cause is AtvException.IdentityChanged -> {
                            wrongTvs += location.host
                            if (locations(wrongTvs, isLost).isNotEmpty()) continue
                        }
                        wasConnected -> {
                            failures = 0
                            waits = 0
                            enter(Phase.RECONNECTING)
                        }
                    }
                    if (!wasConnected) failures++
                } else {
                    // Only the search can tell a reset TV from another TV that took over the saved address.
                    if (nearby().any { it.name == expected.name && it.host in wrongTvs }) return enter(Phase.IDENTITY_CHANGED)
                    wrongTvs.clear()
                    failures++
                }
                if (failures >= FAILURES_TO_REPORT) enter(Phase.UNREACHABLE)
                val wasAsked = withTimeoutOrNull(retryDelay(waits)) { retry.receive() } != null
                waits = if (wasAsked) 0 else waits + 1
            }
        } finally {
            if (_state.value.phase !in ENDED) enter(Phase.IDLE)
        }
    }

    /** Strangers are only tried once the expected places turned out to be another TV, or when the TV [isLost]. */
    private fun locations(wrongTvs: Set<String>, isLost: Boolean): List<DiscoveredTv> {
        val (named, others) = nearby().partition { it.name == expected.name }
        return (named + expected + if (wrongTvs.isEmpty() && !isLost) emptyList() else others)
            .filter { it.host.isNotEmpty() && it.host !in wrongTvs }
    }

    private suspend fun serve(location: DiscoveredTv): Pair<Boolean, IOException> = coroutineScope {
        val current = try {
            open(location)
        } catch (e: IOException) {
            return@coroutineScope false to e
        }
        session = current
        var wasConnected = false
        val watcher = launch {
            current.status.collect { status ->
                if (status.ready) {
                    _state.value = ConnectionState(Phase.CONNECTED, status)
                    if (!wasConnected) {
                        wasConnected = true
                        expected = location.copy(network = null)
                        retry.tryReceive()
                        onConnected(location)
                    }
                }
            }
        }
        try {
            current.run()
        } catch (e: IOException) {
            onLost(current, e)
            wasConnected to e
        } finally {
            session = null
            watcher.cancel()
        }
    }

    private fun enter(phase: Phase) = _state.update { ConnectionState(phase, AtvStatus(model = it.status.model, hasVolume = it.status.hasVolume)) }

    private companion object {
        const val FAILURES_TO_REPORT = 3
        val ENDED = setOf(Phase.PAIR_AGAIN, Phase.IDENTITY_CHANGED)
    }
}

/** 1, 2, 4, 8, then every 15 seconds. */
fun backoff(failures: Int): Duration = minOf(1.seconds * (1 shl failures.coerceAtMost(4)), 15.seconds)
