package com.tvremote.androidtv

import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A paired TV. [key] is its fingerprint and the only reliable identity: names repeat and addresses change.
 * [name] is how the TV announces itself, which the search relies on. [label] is the user's own name for it.
 */
data class SavedTv(val key: String, val name: String, val host: String, val label: String = "") {
    val title: String get() = label.ifEmpty { name }
}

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
    private val open: suspend (DiscoveredTv) -> AtvSession,
    private val onConnected: suspend (DiscoveredTv) -> Unit = {},
    private val onLost: (AtvSession, IOException) -> Unit = { _, _ -> },
    private val retryDelay: (failures: Int) -> Duration = ::backoff,
    /** A connection that ends sooner does not count as a recovery, so the waits keep growing. */
    private val stableAfter: Duration = 10.seconds,
) {
    private val _state = MutableStateFlow(ConnectionState())
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val retry = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var session: AtvSession? = null

    /** The last connection worked, but not for long. */
    @Volatile
    private var isHangingUp = false

    /** Where the TV was last, which may be newer than [tv]. */
    private var expected = DiscoveredTv(tv.name, tv.host, network = null)

    /** Ends the current wait between two tries, for when something suggests the TV is reachable again. */
    fun retryNow() {
        if (_state.value.phase != Phase.CONNECTED) retry.trySend(Unit)
    }

    /** For a search that found the TV. That is no news about a TV that answers but keeps hanging up. */
    fun seen() {
        if (!isHangingUp) retryNow()
    }

    /** False when not connected. The command is dropped, but it does trigger a new try. */
    fun send(command: AtvSession.() -> Boolean): Boolean = readySession()?.command() == true

    /** See [AtvSession.speak]. */
    suspend fun speak(sound: Flow<ByteArray>): Boolean = readySession()?.speak(sound) == true

    private fun readySession(): AtvSession? = session?.takeIf { it.status.value.ready }.also { if (it == null) retryNow() }

    /** Returns only when trying again cannot help; [state] then says why. */
    suspend fun run() {
        var failures = 0
        var waits = 0
        var hasSeenOnlyWrongTvs = false
        val wrongTvs = mutableSetOf<String>()
        enter(Phase.CONNECTING)
        try {
            while (true) {
                val isLost = failures >= FAILURES_TO_REPORT && nearby().none { it.name == expected.name }
                val places = locations(wrongTvs, isLost)
                if (places.isNotEmpty()) {
                    val location = places[failures % places.size]
                    // A network handle dies with its network (hotspot or Wi-Fi restarted), so every other round goes without it.
                    val (connectedFor, cause) = serve(if (failures / places.size % 2 == 0) location else location.copy(network = null))
                    val wasConnected = connectedFor != null
                    isHangingUp = connectedFor != null && connectedFor < stableAfter
                    when {
                        cause is AtvException.NotPaired -> return enter(Phase.PAIR_AGAIN)
                        cause is AtvException.IdentityChanged -> {
                            wrongTvs += location.host
                            if (locations(wrongTvs, isLost).isNotEmpty()) continue
                        }
                        // It has kept the user waiting long enough already.
                        cause is AtvException.NotReady -> enter(Phase.UNREACHABLE)
                        wasConnected -> {
                            failures = 0
                            if (!isHangingUp) waits = 0
                            hasSeenOnlyWrongTvs = false
                            wrongTvs.clear()
                            enter(Phase.RECONNECTING)
                        }
                    }
                    if (!wasConnected) failures++
                } else {
                    // Only the search can tell a reset TV from another TV that took over the saved address.
                    if (nearby().any { it.name == expected.name && it.host in wrongTvs }) {
                        // The right one of two TVs with the same name may just answer the search a little later.
                        if (hasSeenOnlyWrongTvs) return enter(Phase.IDENTITY_CHANGED)
                        hasSeenOnlyWrongTvs = true
                        delay(retryDelay(0))
                    }
                    wrongTvs.clear()
                    failures++
                }
                if (failures >= FAILURES_TO_REPORT) enter(Phase.UNREACHABLE)
                val wasAsked = withTimeoutOrNull(retryDelay(waits)) { retry.receive() } != null
                waits = if (wasAsked && !isHangingUp) 0 else waits + 1
            }
        } finally {
            if (_state.value.phase !in ENDED) enter(Phase.IDLE)
        }
    }

    /** Strangers are only tried once the expected places turned out to be another TV, or when the TV [isLost]. */
    private fun locations(wrongTvs: Set<String>, isLost: Boolean): List<DiscoveredTv> {
        val (named, others) = nearby().partition { it.name == expected.name }
        fun List<DiscoveredTv>.untried() = filter { it.host.isNotEmpty() && it.host !in wrongTvs }.distinctBy { it.host }
        val usual = (named.sortedByDescending { it.host == expected.host } + expected).untried()
        return if (isLost || usual.isEmpty() && wrongTvs.isNotEmpty()) (usual + others).untried() else usual
    }

    /** How long it was connected, or null when it never was, and why it ended. */
    private suspend fun serve(location: DiscoveredTv): Pair<Duration?, IOException> = coroutineScope {
        val current = open(location)
        session = current
        var connectedAt: TimeMark? = null
        val watcher = launch {
            current.status.collect { status ->
                if (status.ready) {
                    _state.value = ConnectionState(Phase.CONNECTED, status)
                    if (connectedAt == null) {
                        connectedAt = TimeSource.Monotonic.markNow()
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
            connectedAt?.elapsedNow() to e
        } finally {
            session = null
            watcher.cancel()
        }
    }

    private fun enter(phase: Phase) = _state.update { ConnectionState(phase, AtvStatus(model = it.status.model)) }

    private companion object {
        const val FAILURES_TO_REPORT = 3
        val ENDED = setOf(Phase.PAIR_AGAIN, Phase.IDENTITY_CHANGED)
    }
}

/** 1, 2, 4, 8, then every 15 seconds. */
internal fun backoff(failures: Int): Duration = minOf(1.seconds * (1 shl failures.coerceAtMost(4)), 15.seconds)
