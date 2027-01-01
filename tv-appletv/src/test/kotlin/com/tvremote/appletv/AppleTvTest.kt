package com.tvremote.appletv

import android.view.KeyEvent
import com.tvremote.core.AtvAddress
import com.tvremote.core.AtvException
import com.tvremote.core.KeyAction
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class AppleTvTest {
    private val phone = AppleTvIdentity.create()
    private val tv = FakeAppleTv(codes = listOf("0427", "1111"))
    private val address = AtvAddress("127.0.0.1")

    @AfterTest
    fun stop() = tv.close()

    private fun session(tvKey: String = tv.key) =
        AppleTvSession(address, tv.port, phone, tvKey, "Phone", statusInterval = 100.milliseconds)

    private fun whileConnected(block: suspend CoroutineScope.(AppleTvSession) -> Unit) = runBlocking(Dispatchers.Default) {
        tv.remember(phone)
        val session = session()
        val running = async { runCatching { session.run() } }
        withTimeout(10.seconds) {
            session.status.first { it.ready && it.poweredOn != null }
            block(session)
        }
        running.cancelAndJoin()
    }

    private suspend fun waitFor(condition: () -> Boolean) = withTimeout(5.seconds) { while (!condition()) delay(5) }

    private fun failure(tvKey: String = tv.key) = runBlocking { withTimeout(10.seconds) { runCatching { session(tvKey).run() } } }.exceptionOrNull()

    @Test
    fun `pairs with the code, and connects with the key it got`() = runBlocking {
        AppleTvPairing(address, tv.port, phone).use {
            it.start("Phone")
            assertEquals(tv.key, it.finish("0427"))
        }
        val session = session()
        val running = async(Dispatchers.Default) { runCatching { session.run() } }
        withTimeout(10.seconds) { session.status.first { it.ready } }
        running.cancelAndJoin()
    }

    @Test
    fun `after a wrong code the TV shows a new one, which works`() = runBlocking {
        AppleTvPairing(address, tv.port, phone).use {
            it.start("Phone")
            assertFailsWith<AtvException.WrongCode> { it.finish("9999") }
            assertEquals(tv.key, it.finish("1111"))
        }
    }

    @Test
    fun `a code that cannot be right is not sent, so the shown one still works`() = runBlocking {
        AppleTvPairing(address, tv.port, phone).use { pairing ->
            pairing.start("Phone")
            for (code in listOf("", "042", "04271", "04a7", "٠٤٢٧")) assertFailsWith<AtvException.WrongCode> { pairing.finish(code) }
            assertEquals(tv.key, pairing.finish("0427"))
        }
    }

    @Test
    fun `a TV that wants a pause after too many tries rejects the pairing`() {
        tv.pairingError = 3
        runBlocking { AppleTvPairing(address, tv.port, phone).use { assertFailsWith<AtvException.PairingRejected> { it.start("Phone") } } }
    }

    @Test
    fun `closing ends a pairing, also before it started`() = runBlocking {
        val pairing = AppleTvPairing(address, tv.port, phone)
        pairing.start("Phone")
        pairing.close()
        assertFailsWith<IOException> { pairing.finish("0427") }
        assertFailsWith<IOException> { pairing.start("Phone") }
        Unit
    }

    @Test
    fun `every key presses and releases the right button`() = whileConnected { session ->
        val buttons = mapOf(
            KeyEvent.KEYCODE_DPAD_UP to 1, KeyEvent.KEYCODE_DPAD_DOWN to 2, KeyEvent.KEYCODE_DPAD_LEFT to 3, KeyEvent.KEYCODE_DPAD_RIGHT to 4,
            KeyEvent.KEYCODE_BACK to 5, KeyEvent.KEYCODE_DPAD_CENTER to 6, KeyEvent.KEYCODE_HOME to 7,
            KeyEvent.KEYCODE_VOLUME_UP to 8, KeyEvent.KEYCODE_VOLUME_DOWN to 9, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to 14,
        )
        buttons.keys.forEach { assertTrue(session.sendKey(it)) }
        waitFor { tv.buttons.size == 2 * buttons.size }
        assertEquals(buttons.values.flatMap { listOf("$it down", "$it up") }, tv.buttons.toList())
        assertFalse(session.sendKey(KeyEvent.KEYCODE_VOLUME_MUTE))
    }

    @Test
    fun `a held key stays down until it is let go`() = whileConnected { session ->
        session.sendKey(KeyEvent.KEYCODE_DPAD_CENTER, KeyAction.HOLD_START)
        waitFor { tv.buttons.toList() == listOf("6 down") }
        session.sendKey(KeyEvent.KEYCODE_DPAD_CENTER, KeyAction.HOLD_END)
        waitFor { tv.buttons.toList() == listOf("6 down", "6 up") }
    }

    @Test
    fun `power puts the TV to sleep and wakes it again`() = whileConnected { session ->
        session.sendKey(KeyEvent.KEYCODE_POWER)
        session.status.first { it.poweredOn == false }
        session.sendKey(KeyEvent.KEYCODE_POWER)
        session.status.first { it.poweredOn == true }
        assertEquals(listOf("12 up", "13 up"), tv.buttons.toList())
    }

    @Test
    fun `a TV version that refuses questions still takes keys, and can be woken`() = runBlocking(Dispatchers.Default) {
        tv.refused = setOf("FetchAttentionState", "TVRCSessionStart", "_touchStart", "_tiStart")
        tv.remember(phone)
        val session = session()
        val running = async { runCatching { session.run() } }
        withTimeout(10.seconds) {
            session.status.first { it.ready }
            session.sendKey(KeyEvent.KEYCODE_DPAD_UP)
            waitFor { tv.buttons.size == 2 }
            assertNull(session.status.value.poweredOn)
        }
        running.cancelAndJoin()
    }

    @Test
    fun `typing replaces the text in the box, and only while there is one`() = whileConnected { session ->
        assertFalse(session.sendText("nobody listens"))
        tv.text = "old"
        session.status.first { it.textBox?.text == "old" }
        for (text in listOf("l", "lo", "lof", "lofi", "lofi 📺")) assertTrue(session.sendText(text))
        session.status.first { it.textBox?.text == "lofi 📺" }
        waitFor { tv.text == "lofi 📺" }
        session.sendText("")
        session.status.first { it.textBox?.text == "" }
        waitFor { tv.text == "" }
        tv.text = null
        session.status.first { it.textBox == null }
    }

    @Test
    fun `a text box that was open before connecting is found`() {
        tv.text = "before"
        whileConnected { session -> assertEquals("before", session.status.first { it.textBox != null }.textBox?.text) }
    }

    @Test
    fun `a phone the TV forgot has to pair again`() {
        assertTrue(failure() is AtvException.NotPaired)
    }

    @Test
    fun `another Apple TV at the same address is noticed before it gets any key`() {
        tv.remember(phone)
        assertTrue(failure(FakeAppleTv(seed = 9).use { it.key }) is AtvException.IdentityChanged)
        assertEquals(0, tv.requests.size)
    }

    @Test
    fun `a lost connection ends the session, and keys are refused`() = runBlocking(Dispatchers.Default) {
        tv.remember(phone)
        val session = session()
        val running = async { runCatching { session.run() } }
        withTimeout(10.seconds) {
            session.status.first { it.ready }
            tv.hangUp()
            assertTrue(running.await().exceptionOrNull() is IOException)
        }
        assertFalse(session.status.value.ready)
        assertFalse(session.sendKey(KeyEvent.KEYCODE_HOME))
    }
}
