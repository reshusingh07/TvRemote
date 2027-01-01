package com.tvremote.androidtv

import com.tvremote.androidtv.proto.RemoteMessage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A TV that accepts the phone and hangs up soon after, again and again. */
class HangingUpTest {
    private val connections = AtomicInteger()
    private val waits = CopyOnWriteArrayList<Int>()

    private fun hangingUp(stableAfter: Duration, pause: Duration, test: suspend (TvConnection) -> Unit) = runBlocking {
        FakeTv {
            connections.incrementAndGet()
            greet()
            // Long enough to be ready.
            Thread.sleep(300)
        }.use { tv ->
            val key = TestIdentity.tv.fingerprint
            val connection = TvConnection(
                tv = SavedTv(key, "Living", "saved"),
                nearby = { emptyList() },
                open = { AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, key, tv.port) },
                retryDelay = {
                    waits += it
                    pause
                },
                stableAfter = stableAfter,
            )
            val job = launch(Dispatchers.Default) { connection.run() }
            try {
                test(connection)
            } finally {
                withTimeout(5.seconds) { job.cancelAndJoin() }
            }
        }
    }

    private suspend fun waitForWaits(count: Int) = withTimeout(10.seconds) { while (waits.size < count) delay(5) }

    @Test
    fun `the waits grow while it keeps hanging up`() = hangingUp(stableAfter = 10.seconds, pause = 10.milliseconds) {
        waitForWaits(4)
        assertEquals(listOf(0, 1, 2, 3), waits.take(4))
    }

    @Test
    fun `the waits start over after a connection that lasted`() = hangingUp(stableAfter = 50.milliseconds, pause = 10.milliseconds) {
        waitForWaits(3)
        assertEquals(listOf(0, 0, 0), waits.take(3))
    }

    @Test
    fun `finding it on the network does not end the wait, but a key press does`() = hangingUp(stableAfter = 10.seconds, pause = 1.hours) { connection ->
        waitForWaits(1)
        repeat(5) {
            connection.seen()
            delay(50)
        }
        assertEquals(1, connections.get())
        connection.send { true }
        waitForWaits(2)
        assertEquals(listOf(0, 1), waits.toList())
    }
}
