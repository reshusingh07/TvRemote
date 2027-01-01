package com.tvremote.firetv

import android.view.KeyEvent
import com.tvremote.androidtv.TestIdentity
import com.tvremote.core.AtvAddress
import com.tvremote.core.AtvException
import com.tvremote.core.KeyAction
import java.io.IOException
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FireTvTest {
    private val tv = FakeFireTv()
    private val here = AtvAddress("127.0.0.1")

    @AfterTest
    fun stop() = tv.close()

    private fun pairing() = FireTvPairing(here, tv.launcherPort, tv.remotePort)

    private fun session(token: String = tv.token, key: String = tv.key) =
        FireTvSession(here, token, key, tv.launcherPort, tv.remotePort, checkInterval = 100.milliseconds, textInterval = 30.milliseconds)

    private suspend fun waitFor(condition: () -> Boolean) = withTimeout(10.seconds) { while (!condition()) delay(5) }

    private fun connected(session: FireTvSession = session(), test: suspend CoroutineScope.(FireTvSession) -> Unit) = runBlocking {
        val running = launch(Dispatchers.IO) { session.run() }
        withTimeout(10.seconds) { session.status.first { it.ready } }
        test(session)
        running.cancelAndJoin()
    }

    private fun failure(session: FireTvSession): Throwable = runBlocking {
        withTimeout(10.seconds) { async(Dispatchers.IO) { runCatching { session.run() } }.await() }.exceptionOrNull()!!
    }

    @Test
    fun `pairs with the code on the TV, after a wrong one`() = runBlocking {
        pairing().use {
            it.start("Phone")
            assertFailsWith<AtvException.WrongCode> { it.finish("9999") }
            assertEquals("", it.token)
            assertEquals(tv.key, it.finish("0427"))
            assertEquals(tv.token, it.token)
        }
    }

    @Test
    fun `a malformed code is wrong without asking the TV`() = runBlocking {
        pairing().use {
            it.start("Phone")
            for (code in listOf("", "042", "04271", "04a7", "٠٤٢٧")) assertFailsWith<AtvException.WrongCode> { it.finish(code) }
        }
        assertFalse("POST /v1/FireTV/pin/verify" in tv.requests)
    }

    @Test
    fun `asks again while the TV is not ready with the token`() = runBlocking {
        tv.unreadyAnswers = 1
        pairing().use {
            it.start("Phone")
            it.finish("0427")
            assertEquals(tv.token, it.token)
        }
    }

    @Test
    fun `closing ends a pairing that is waiting for the TV`() = runBlocking {
        ServerSocket(0).use { silent ->
            val pairing = FireTvPairing(here, silent.localPort, tv.remotePort)
            val start = async(Dispatchers.IO) { runCatching { pairing.start("Phone") } }
            delay(200)
            val time = measureTime {
                pairing.close()
                assertTrue(start.await().exceptionOrNull() is IOException)
            }
            assertTrue(time < 2.seconds, "$time")
        }
    }

    @Test
    fun `connecting does not wake the TV, but the first key does and arrives`() = connected {
        delay(300)
        assertFalse(tv.isStarted || tv.isAwake)
        assertTrue(it.sendKey(KeyEvent.KEYCODE_DPAD_UP))
        waitFor { tv.keys.isNotEmpty() }
        assertEquals(listOf("dpad_up"), tv.keys.toList())
        assertTrue(tv.isAwake)
    }

    @Test
    fun `sends every key in order`() {
        tv.start()
        connected {
            val keys = listOf(
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
            )
            keys.forEach { key -> assertTrue(it.sendKey(key)) }
            waitFor { tv.keys.size == keys.size }
            assertEquals(
                listOf("dpad_up", "dpad_down", "dpad_left", "dpad_right", "select", "back", "home", "menu", "play", "volume_up", "volume_down"),
                tv.keys.toList(),
            )
            assertFalse(it.sendKey(KeyEvent.KEYCODE_VOLUME_MUTE))
        }
    }

    @Test
    fun `a held key goes down and up once`() {
        tv.start()
        connected {
            it.sendKey(KeyEvent.KEYCODE_DPAD_CENTER, KeyAction.HOLD_START)
            it.sendKey(KeyEvent.KEYCODE_DPAD_CENTER, KeyAction.HOLD_END)
            waitFor { tv.keys.size == 2 }
            assertEquals(listOf("select keyDown", "select keyUp"), tv.keys.toList())
        }
    }

    @Test
    fun `a key answered with a server error was pressed, and is not repeated`() {
        tv.start()
        tv.keyStatus = 500
        connected {
            it.sendKey(KeyEvent.KEYCODE_HOME)
            it.sendKey(KeyEvent.KEYCODE_BACK)
            waitFor { tv.keys.size == 2 }
            delay(100)
            assertEquals(listOf("home", "back"), tv.keys.toList())
        }
    }

    @Test
    fun `a server that hangs up after every answer loses no key`() {
        tv.start()
        tv.hangsUp = true
        connected {
            repeat(5) { _ ->
                it.sendKey(KeyEvent.KEYCODE_DPAD_DOWN)
                delay(50)
            }
            waitFor { tv.keys.size == 5 }
        }
    }

    @Test
    fun `power sends the TV to sleep and wakes it`() {
        tv.start()
        connected {
            it.sendKey(KeyEvent.KEYCODE_POWER)
            waitFor { it.status.value.poweredOn == false }
            assertFalse(tv.isAwake)
            it.sendKey(KeyEvent.KEYCODE_POWER)
            waitFor { it.status.value.poweredOn == null }
            assertTrue(tv.isAwake)
            assertEquals(listOf("sleep"), tv.keys.toList())
        }
    }

    @Test
    fun `power wakes a TV whose service is not running, and does not send it back to sleep`() = connected {
        it.sendKey(KeyEvent.KEYCODE_POWER)
        waitFor { tv.isAwake }
        delay(300)
        assertEquals(emptyList(), tv.keys.toList())
    }

    @Test
    fun `follows the text box and replaces its text`() {
        tv.start()
        connected {
            assertNull(it.status.value.textBox)
            assertFalse(it.sendText("x"))
            tv.text = "lo"
            waitFor { it.status.value.textBox?.text == "lo" }
            assertTrue(it.sendText("lofi 📺"))
            waitFor { tv.text == "lofi 📺" && it.status.value.textBox?.text == "lofi 📺" }
            it.sendKey(KeyEvent.KEYCODE_ENTER)
            waitFor { tv.keys.toList() == listOf("play") }
            tv.text = null
            waitFor { it.status.value.textBox == null }
        }
    }

    @Test
    fun `looking for a text box does not start the service again`() {
        tv.start()
        connected {
            waitFor { "GET /v1/FireTV/keyboard" in tv.requests }
            tv.stop()
            delay(300)
            assertFalse(tv.isStarted)
            assertTrue(it.status.value.ready)
            it.sendKey(KeyEvent.KEYCODE_HOME)
            waitFor { tv.keys.toList() == listOf("home") }
        }
    }

    @Test
    fun `tells when the TV cannot change the volume`() {
        tv.start()
        tv.hasVolume = false
        connected { assertFalse(it.status.value.hasVolume) }
        tv.hasVolume = true
        connected { assertTrue(it.status.value.hasVolume) }
    }

    @Test
    fun `a forgotten phone has to pair again`() {
        tv.start()
        tv.acceptsPhone = false
        assertTrue(failure(session()) is AtvException.NotPaired)
    }

    @Test
    fun `another TV at this address never sees the token`() {
        tv.start()
        assertTrue(failure(session(key = TestIdentity.tv.fingerprint)) is AtvException.IdentityChanged)
        assertEquals(emptyList(), tv.requests.filter { "/v1/" in it })
    }

    @Test
    fun `a TV that disappears ends the connection`() = runBlocking {
        val session = session()
        val ended = CompletableDeferred<Throwable?>()
        val running = launch(Dispatchers.IO) { ended.complete(runCatching { session.run() }.exceptionOrNull()) }
        withTimeout(10.seconds) { session.status.first { it.ready } }
        tv.close()
        assertTrue(withTimeout(10.seconds) { ended.await() } is IOException)
        running.join()
        assertFalse(session.status.value.ready || session.sendKey(KeyEvent.KEYCODE_HOME))
    }

    @Test
    fun `only what runs Amazon's remote app is a Fire TV`() = runBlocking {
        assertTrue(isFireTv(here, tv.launcherPort))
        assertFalse(tv.isStarted)
        assertFalse(isFireTv(here, tv.remotePort))
        answering("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n") { assertFalse(isFireTv(here, it)) }
    }

    @Test
    fun `is called what its owner called it`() {
        assertEquals("Living Room", fireTvName(mapOf("n" to "Living Room".toByteArray())))
        assertEquals("Fire TV", fireTvName(mapOf("n" to null)))
        assertEquals("Fire TV", fireTvName(emptyMap()))
    }

    @Test
    fun `malformed answers are an IOException`() {
        val ok = "HTTP/1.1 200 OK\r\n"
        val answers = listOf(
            "", "\r\n\r\n", "HTTP/1.1\r\n\r\n", "SSH-2.0-x\r\n", ok, "${ok}Content-Length: 5\r\n\r\nabc", "${ok}Content-Length: -1\r\n\r\n",
            "${ok}Content-Length: 99999999999\r\n\r\n", "${ok}Content-Length: 2000000000\r\n\r\n",
            "${ok}Transfer-Encoding: chunked\r\n\r\nzz\r\n", "${ok}Transfer-Encoding: chunked\r\n\r\n-5\r\n", "${ok}Transfer-Encoding: chunked\r\n\r\n7fffffff\r\n",
            "x".repeat(10_000), ok + "a: b\r\n".repeat(200) + "\r\n",
        )
        for (answer in answers) answering(answer) { port ->
            HttpClient(here, port).use { client -> assertFailsWith<IOException>(answer.take(60)) { client.request("GET", "/") } }
        }
        answering("HTTP/1.0 200 OK\r\n\r\nuntil the end") { port ->
            assertEquals("until the end", HttpClient(here, port).use { it.request("GET", "/").body })
        }
    }

    private fun answering(answer: String, test: suspend (port: Int) -> Unit) = ServerSocket(0).use { server ->
        thread(isDaemon = true) {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use {
                        it.getInputStream().read(ByteArray(4096))
                        it.getOutputStream().write(answer.toByteArray())
                    }
                }
            }
        }
        runBlocking { test(server.localPort) }
    }
}
