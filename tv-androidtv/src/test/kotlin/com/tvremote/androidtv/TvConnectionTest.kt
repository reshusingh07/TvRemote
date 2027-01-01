package com.tvremote.androidtv

import android.net.Network
import com.tvremote.androidtv.proto.RemoteMessage
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import sun.misc.Unsafe

class TvConnectionTest {
    private val livingKey = TestIdentity.tv.fingerprint
    private val closedPort = ServerSocket(0).use { it.localPort }

    /** Hosts are labels here; every fake TV listens on localhost. */
    private val ports = mutableMapOf<String, Int>()
    private val tried = CopyOnWriteArrayList<String>()
    private val triedNetworks = CopyOnWriteArrayList<Network?>()

    @Volatile
    private var nearby = emptyList<DiscoveredTv>()

    private fun found(name: String, host: String) = DiscoveredTv(name, host, null)

    private fun connection(
        host: String = "saved",
        onConnected: (DiscoveredTv) -> Unit = {},
        retryDelay: (Int) -> Duration = { 20.milliseconds },
        readyLimit: Duration = 8.seconds,
    ) = TvConnection(
        tv = SavedTv(livingKey, "Living", host),
        nearby = { nearby },
        open = {
            tried += it.host
            triedNetworks += it.network
            AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, livingKey, ports[it.host] ?: closedPort, readyLimit = readyLimit)
        },
        onConnected = onConnected,
        retryDelay = retryDelay,
    )

    private fun FakeTv.Peer.stayConnected() {
        greet()
        while (true) read(RemoteMessage.ADAPTER)
    }

    private suspend fun TvConnection.reaches(phase: Phase) = withTimeout(10.seconds) { state.first { it.phase == phase } }

    private fun running(connection: TvConnection, block: suspend CoroutineScope.() -> Unit) = runBlocking {
        val job = launch(Dispatchers.Default) { connection.run() }
        try {
            block()
        } finally {
            withTimeout(5.seconds) { job.cancelAndJoin() }
        }
    }

    @Test
    fun `waits longer after every failure, up to 15 seconds`() {
        assertEquals(listOf(1, 2, 4, 8, 15, 15).map { it.seconds }, (0..5).map(::backoff))
        assertEquals(15.seconds, backoff(1_000))
    }

    @Test
    fun `reconnects by itself when the TV restarts, and is idle after stopping`() {
        val connections = AtomicInteger()
        val restart = CountDownLatch(1)
        FakeTv {
            if (connections.incrementAndGet() == 1) {
                greet()
                restart.await()
            } else {
                stayConnected()
            }
        }.use { tv ->
            ports["saved"] = tv.port
            val connection = connection()
            running(connection) {
                connection.reaches(Phase.CONNECTED)
                val reconnecting = launch(Dispatchers.Default) { connection.reaches(Phase.RECONNECTING) }
                restart.countDown()
                reconnecting.join()
                connection.reaches(Phase.CONNECTED)
                assertEquals(2, connections.get())
            }
            assertEquals(Phase.IDLE, connection.state.value.phase)
            assertFalse(connection.send { true })
        }
    }

    @Test
    fun `reports an unreachable TV but keeps trying`() {
        val connection = connection()
        running(connection) {
            connection.reaches(Phase.UNREACHABLE)
            FakeTv { stayConnected() }.use {
                ports["saved"] = it.port
                connection.reaches(Phase.CONNECTED)
            }
        }
    }

    @Test
    fun `a dropped key press or a network change ends the wait`() {
        val connection = connection(retryDelay = { 1.hours })
        running(connection) {
            for ((tries, trigger) in listOf<() -> Unit>({}, { assertFalse(connection.send { true }) }, connection::retryNow).withIndex()) {
                trigger()
                withTimeout(5.seconds) { while (tried.size <= tries) delay(5) }
                delay(200)
                assertEquals(tries + 1, tried.size, "one try per trigger")
            }
        }
    }

    @Test
    fun `every other try goes without the network handle`() {
        // Android's Network has no public constructor.
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
        nearby = listOf(DiscoveredTv("Living", "saved", unsafe.allocateInstance(Network::class.java) as Network))
        running(connection()) {
            withTimeout(5.seconds) { while (triedNetworks.size < 4) delay(5) }
            assertEquals(listOf(true, false, true, false), triedNetworks.take(4).map { it != null })
        }
    }

    @Test
    fun `follows a TV to its new address and reports it`() {
        FakeTv { stayConnected() }.use { tv ->
            ports["new"] = tv.port
            nearby = listOf(found("Living", "new"))
            val reported = CopyOnWriteArrayList<String>()
            val connection = connection(onConnected = { reported += it.host })
            running(connection) {
                connection.reaches(Phase.CONNECTED)
                withTimeout(5.seconds) { while (reported.isEmpty()) delay(5) }
                assertEquals(listOf("new"), reported.toList())
            }
        }
    }

    @Test
    fun `another TV at the saved address does not end the search for the right one`() {
        FakeTv(TestIdentity.phone) { stayConnected() }.use { other ->
            FakeTv { stayConnected() }.use { living ->
                ports += mapOf("saved" to other.port, "new" to living.port)
                val connection = connection()
                running(connection) {
                    connection.reaches(Phase.UNREACHABLE)
                    nearby = listOf(found("Living", "new"))
                    connection.reaches(Phase.CONNECTED)
                }
            }
        }
    }

    @Test
    fun `finds a TV that got a new name and a new address, and again after losing it`() {
        val hangUp = CountDownLatch(1)
        FakeTv(TestIdentity.phone) { stayConnected() }.use { other ->
            FakeTv {
                if (hangUp.count == 0L) stayConnected()
                greet()
                hangUp.await()
            }.use { living ->
                ports += mapOf("other" to other.port, "new" to living.port)
                nearby = listOf(found("Bedroom", "other"), found("Den", "new"))
                val reported = CopyOnWriteArrayList<String>()
                val connection = connection(onConnected = { reported += it.name })
                running(connection) {
                    connection.reaches(Phase.CONNECTED)
                    assertEquals(listOf("saved", "saved", "saved"), tried.take(3))
                    assertEquals(1, tried.count { it == "other" })
                    tried.clear()
                    hangUp.countDown()
                    withTimeout(5.seconds) { while (reported.size < 2) delay(5) }
                    assertEquals("new", tried.first())
                    assertEquals("Den", reported.last())
                }
            }
        }
    }

    @Test
    fun `other TVs are left alone while the right one is in sight`() {
        nearby = listOf(found("Living", "saved"), found("Bedroom", "other"))
        running(connection()) {
            withTimeout(5.seconds) { while (tried.size < 8) delay(5) }
            assertEquals(setOf("saved"), tried.toSet())
        }
    }

    @Test
    fun `of two TVs with the same name, the paired one is used`() {
        FakeTv(TestIdentity.phone) { stayConnected() }.use { other ->
            FakeTv { stayConnected() }.use { living ->
                ports += mapOf("a" to other.port, "b" to living.port)
                nearby = listOf(found("Living", "a"), found("Living", "b"))
                val connection = connection(host = "a")
                running(connection) {
                    connection.reaches(Phase.CONNECTED)
                    assertEquals(listOf("a", "b"), tried.toList())
                }
            }
        }
    }

    @Test
    fun `a TV that never gets ready is reported after one try, and still connects later`() {
        val connections = AtomicInteger()
        FakeTv {
            if (connections.incrementAndGet() == 1) read(RemoteMessage.ADAPTER) else stayConnected()
        }.use { tv ->
            ports["saved"] = tv.port
            val connection = connection(readyLimit = 500.milliseconds, retryDelay = { 1.hours })
            running(connection) {
                connection.reaches(Phase.UNREACHABLE)
                assertEquals(1, tried.size)
                connection.retryNow()
                connection.reaches(Phase.CONNECTED)
            }
        }
    }

    @Test
    fun `of two TVs with the same name, one that does not answer does not block the paired one`() {
        FakeTv { stayConnected() }.use { living ->
            ports["b"] = living.port
            nearby = listOf(found("Living", "a"), found("Living", "b"), found("Bedroom", "other"))
            val connection = connection(host = "a")
            running(connection) {
                connection.reaches(Phase.CONNECTED)
                assertEquals(listOf("a", "b"), tried.toList())
            }
        }
    }

    @Test
    fun `the last address is tried first, and a name twin never gets a command`() {
        val twinMessages = AtomicInteger()
        FakeTv(TestIdentity.phone) {
            greet()
            while (true) {
                read(RemoteMessage.ADAPTER)
                twinMessages.incrementAndGet()
            }
        }.use { twin ->
            ports += mapOf("a" to twin.port, "b" to closedPort)
            nearby = listOf(found("Living", "a"), found("Living", "b"))
            val connection = connection(host = "b")
            running(connection) {
                withTimeout(5.seconds) { while (tried.size < 5) delay(5) }
                repeat(20) {
                    assertFalse(connection.send { sendKey(3) })
                    delay(5)
                }
                assertEquals("b", tried.first())
                assertTrue("a" in tried)
                assertEquals(0, twinMessages.get())
            }
        }
    }

    @Test
    fun `a name twin that answers the search first does not end the search for the paired one`() {
        FakeTv(TestIdentity.phone) { stayConnected() }.use { twin ->
            FakeTv { stayConnected() }.use { living ->
                ports += mapOf("a" to twin.port, "b" to living.port)
                nearby = listOf(found("Living", "a"))
                val connection = connection(host = "a", retryDelay = { 500.milliseconds })
                running(connection) {
                    withTimeout(5.seconds) { while (tried.isEmpty()) delay(5) }
                    delay(200)
                    nearby = listOf(found("Living", "a"), found("Living", "b"))
                    connection.retryNow()
                    connection.reaches(Phase.CONNECTED)
                }
            }
        }
    }

    private fun endOf(connection: TvConnection): Phase = runBlocking {
        withTimeout(10.seconds) { launch(Dispatchers.Default) { connection.run() }.join() }
        connection.state.value.phase
    }

    @Test
    fun `stops when the TV was reset`() {
        FakeTv(TestIdentity.phone) { stayConnected() }.use { reset ->
            ports["saved"] = reset.port
            nearby = listOf(found("Living", "saved"))
            assertEquals(Phase.IDENTITY_CHANGED, endOf(connection()))
        }
    }

    @Test
    fun `stops when the TV refuses this phone`() {
        FakeTv(acceptClient = false) { greet() }.use { tv ->
            ports["saved"] = tv.port
            assertEquals(Phase.PAIR_AGAIN, endOf(connection()))
            assertTrue(tried.size == 1, "$tried")
        }
    }
}
