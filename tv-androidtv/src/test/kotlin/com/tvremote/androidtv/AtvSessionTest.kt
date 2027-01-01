package com.tvremote.androidtv

import com.tvremote.androidtv.proto.RemoteAppInfo
import com.tvremote.androidtv.proto.RemoteConfigure
import com.tvremote.androidtv.proto.RemoteDirection
import com.tvremote.androidtv.proto.RemoteImeBatchEdit
import com.tvremote.androidtv.proto.RemoteImeKeyInject
import com.tvremote.androidtv.proto.RemoteImeShowRequest
import com.tvremote.androidtv.proto.RemoteKeyInject
import com.tvremote.androidtv.proto.RemoteMessage
import com.tvremote.androidtv.proto.RemotePingRequest
import com.tvremote.androidtv.proto.RemoteSetActive
import com.tvremote.androidtv.proto.RemoteSetVolumeLevel
import com.tvremote.androidtv.proto.RemoteStart
import com.tvremote.androidtv.proto.RemoteTextFieldStatus
import com.tvremote.androidtv.proto.RemoteVoiceBegin
import com.tvremote.androidtv.proto.RemoteVoiceEnd
import java.io.IOException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLProtocolException
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.toByteString

class AtvSessionTest {
    private val received = LinkedBlockingQueue<RemoteMessage>()
    private fun nextReceived() = assertNotNull(received.poll(5, TimeUnit.SECONDS), "TV received nothing")

    private fun FakeTv.Peer.send(message: RemoteMessage) = write(RemoteMessage.ADAPTER, message)

    private fun FakeTv.Peer.greet() {
        send(RemoteMessage(remote_configure = RemoteConfigure(features = 639)))
        received += read(RemoteMessage.ADAPTER)
        send(RemoteMessage(remote_set_active = RemoteSetActive()))
        received += read(RemoteMessage.ADAPTER)
        send(RemoteMessage(remote_start = RemoteStart(started = true)))
    }

    private fun FakeTv.Peer.recordForever() {
        while (true) received += read(RemoteMessage.ADAPTER)
    }

    private fun session(tv: FakeTv, tvKey: String = TestIdentity.tv.certificate.keyFingerprint()) =
        AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tvKey, tv.port)

    @Test
    fun `greets, answers pings, reports state and sends commands`() = runBlocking {
        FakeTv {
            greet()
            send(RemoteMessage(remote_ping_request = RemotePingRequest(val1 = 7)))
            send(RemoteMessage(remote_set_volume_level = RemoteSetVolumeLevel(volume_max = 100, volume_level = 13)))
            send(
                RemoteMessage(
                    remote_ime_key_inject = RemoteImeKeyInject(
                        RemoteAppInfo(counter = 5, app_package = "com.example.tv"),
                        RemoteTextFieldStatus(counter_field = 38),
                    ),
                ),
            )
            recordForever()
        }.use { tv ->
            val session = session(tv)
            assertFalse(session.sendKey(19), "keys must not be queued before connecting")
            val job = launch(Dispatchers.Default) { session.run() }
            withTimeout(5.seconds) { session.status.first { it.ready && it.foregroundApp != null } }

            assertEquals(623, nextReceived().remote_configure?.features)
            assertEquals(623, nextReceived().remote_set_active?.active)
            assertEquals(7, nextReceived().remote_ping_response?.val1)
            with(session.status.value) {
                assertEquals(true, poweredOn)
                assertEquals(Volume(13, 100, false), volume)
                assertEquals("com.example.tv", foregroundApp)
            }

            assertTrue(session.sendKey(19))
            assertEquals(RemoteKeyInject(19, RemoteDirection.SHORT), nextReceived().remote_key_inject)
            assertTrue(session.sendText("hi"))
            with(assertNotNull(nextReceived().remote_ime_batch_edit)) {
                assertEquals(5 to 38, ime_counter to field_counter)
                assertEquals("hi", edit_info.single().text_field_status?.value_)
            }
            assertFalse(session.openLink(" "), "the TV hangs up on an empty link")
            assertTrue(session.openLink("https://example.com"))
            assertEquals("https://example.com", nextReceived().remote_app_link_launch_request?.app_link)

            // Well under the 16 s read timeout: cancelling must not wait for the blocked read.
            withTimeout(2.seconds) { job.cancelAndJoin() }
            assertFalse(session.status.value.ready)
            assertFalse(session.sendKey(19))
        }
    }

    @Test
    fun `reports the text box from opening until closing`() = runBlocking {
        val steps = LinkedBlockingQueue<RemoteMessage>()
        FakeTv {
            greet()
            while (true) send(steps.take())
        }.use { tv ->
            val session = session(tv)
            val job = launch(Dispatchers.Default) { session.run() }
            suspend fun assertBox(expected: TextBox?, message: RemoteMessage) {
                steps += message
                withTimeout(5.seconds) { session.status.first { it.textBox == expected } }
            }
            val app = RemoteAppInfo(counter = 1, label = "Search", app_package = "com.android.vending")
            val opened = RemoteTextFieldStatus(counter_field = 72, value_ = "clock", label = "Search")
            assertBox(TextBox(72, "Search", "clock", field = 1), RemoteMessage(remote_ime_key_inject = RemoteImeKeyInject(app, opened)))
            val edited = RemoteTextFieldStatus(counter_field = 74, value_ = "clocks", start = 6, end = 6, label = "Search")
            assertBox(TextBox(74, "Search", "clocks", field = 1), RemoteMessage(remote_ime_show_request = RemoteImeShowRequest(edited)))
            val next = RemoteTextFieldStatus(counter_field = 75, label = "Search")
            assertBox(TextBox(75, "Search", "", field = 2), RemoteMessage(remote_ime_key_inject = RemoteImeKeyInject(app.copy(counter = 2), next)))
            val closed = RemoteAppInfo(app_package = "com.android.vending")
            assertBox(null, RemoteMessage(remote_ime_key_inject = RemoteImeKeyInject(closed)))
            assertEquals("com.android.vending", session.status.value.foregroundApp)
            job.cancelAndJoin()
        }
    }

    private fun withVoice(features: Int = 639, answersSearch: Boolean = true, onSound: FakeTv.Peer.() -> Unit = {}, test: suspend (AtvSession) -> Unit) = runBlocking {
        FakeTv {
            send(RemoteMessage(remote_configure = RemoteConfigure(features = features)))
            read(RemoteMessage.ADAPTER)
            // One of the TV's own apps records, which is not for this phone.
            send(RemoteMessage(remote_voice_begin = RemoteVoiceBegin(session_id = 3)))
            send(RemoteMessage(remote_start = RemoteStart(started = true)))
            while (true) {
                val message = read(RemoteMessage.ADAPTER)
                received += message
                if (answersSearch && message.remote_key_inject?.key_code == 84) send(RemoteMessage(remote_voice_begin = RemoteVoiceBegin(session_id = 7)))
                if (message.remote_voice_payload != null) onSound()
            }
        }.use { tv ->
            val session = session(tv)
            val job = launch(Dispatchers.Default) { session.run() }
            withTimeout(5.seconds) { session.status.first { it.ready } }
            withTimeout(9.seconds) { test(session) }
            job.cancelAndJoin()
        }
    }

    @Test
    fun `the TV hears the bare sound and is told when it ends`() = withVoice { session ->
        assertTrue(session.speak(flowOf(byteArrayOf(1, 2), byteArrayOf(3, 4))))
        assertEquals(84, nextReceived().remote_key_inject?.key_code)
        assertEquals(RemoteVoiceBegin(7, sample_rate = 16_000, channel_config = 16, audio_format = 2), nextReceived().remote_voice_begin)
        assertEquals(byteArrayOf(1, 2).toByteString(), nextReceived().remote_voice_payload)
        assertEquals(byteArrayOf(3, 4).toByteString(), nextReceived().remote_voice_payload)
        assertEquals(RemoteVoiceEnd(7), nextReceived().remote_voice_end)
    }

    @Test
    fun `the sound stops once the TV has heard enough`() = withVoice(
        onSound = { send(RemoteMessage(remote_voice_payload = RemoteVoiceEnd(7).encodeByteString())) },
    ) { session ->
        val endless = flow {
            while (true) {
                emit(byteArrayOf(1, 2))
                delay(20)
            }
        }
        assertTrue(withTimeout(2.seconds) { session.speak(endless) })
        assertTrue(session.sendKey(4))
        val rest = generateSequence { nextReceived() }.takeWhile { it.remote_key_inject?.key_code != 4 }.toList()
        assertTrue(rest.none { it.remote_voice_end != null }, "the TV has already ended it")
    }

    @Test
    fun `nothing is recorded when the TV does not listen`() {
        var isRecorded = false
        val sound = flowOf(byteArrayOf(1, 2)).onStart { isRecorded = true }
        withVoice(features = 615) { assertFalse(it.speak(sound)) }
        withVoice(answersSearch = false) { assertFalse(it.speak(sound)) }
        assertFalse(isRecorded)
    }

    private fun failureOf(session: AtvSession): Throwable? = runBlocking {
        runCatching { withTimeout(5.seconds) { withContext(Dispatchers.Default) { session.run() } } }.exceptionOrNull()
    }

    @Test
    fun `a different TV key is refused`() {
        FakeTv { greet() }.use { assertIs<AtvException.IdentityChanged>(failureOf(session(it, tvKey = "00"))) }
    }

    @Test
    fun `an unknown phone is reported as not paired`() {
        FakeTv(acceptClient = false) { greet() }.use { assertIs<AtvException.NotPaired>(failureOf(session(it))) }
    }

    @Test
    fun `a refusal from something that did not prove to be the TV is a plain connection error`() {
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                server.accept().use {
                    it.inputStream.read()
                    // An unencrypted TLS alert: certificate unknown. Anyone on the network can send this.
                    it.outputStream.write(byteArrayOf(0x15, 3, 3, 0, 2, 2, 46))
                    Thread.sleep(300)
                }
            }
            val failure = failureOf(AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, TestIdentity.tv.fingerprint, server.localPort))
            assertTrue(assertIs<IOException>(failure).isRefusalByTv(), "$failure")
            assertFalse(failure is AtvException, "$failure")
        }
    }

    @Test
    fun `keys are only accepted once the TV has settled`() = runBlocking {
        FakeTv {
            greet()
            recordForever()
        }.use { tv ->
            val session = session(tv)
            val job = launch(Dispatchers.Default) { session.run() }
            withTimeout(5.seconds) { session.status.first { it.poweredOn == true } }
            val started = System.nanoTime()
            assertFalse(session.sendKey(19), "the TV would ignore it")
            withTimeout(5.seconds) { session.status.first { it.ready } }
            assertTrue(System.nanoTime() - started > 100_000_000, "the TV got no time")
            assertTrue(session.sendKey(19))
            job.cancelAndJoin()
        }
    }

    @Test
    fun `a dropped connection is a plain connection error`() {
        FakeTv { greet() }.use {
            val failure = failureOf(session(it))
            assertIs<IOException>(failure)
            assertFalse(failure is AtvException, "$failure")
        }
    }

    @Test
    fun `a TV that goes silent counts as lost`() {
        FakeTv {
            greet()
            recordForever()
        }.use {
            val key = TestIdentity.tv.certificate.keyFingerprint()
            val limit = 300.milliseconds
            val session = AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, key, it.port, silenceLimit = limit)
            assertIs<SocketTimeoutException>(failureOf(session))
            assertTrue(assertNotNull(session.silence) >= limit)
        }
    }

    private fun assertNeverReady(tvPort: Int) {
        val key = TestIdentity.tv.fingerprint
        val session = AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, key, tvPort, readyLimit = 500.milliseconds)
        assertIs<AtvException.NotReady>(failureOf(session))
    }

    @Test
    fun `a TV that pings but never gets ready is given up on`() {
        FakeTv {
            while (true) {
                send(RemoteMessage(remote_ping_request = RemotePingRequest(val1 = 1)))
                read(RemoteMessage.ADAPTER)
                Thread.sleep(50)
            }
        }.use { assertNeverReady(it.port) }
    }

    @Test
    fun `a TV that never finishes the handshake is given up on`() {
        ServerSocket(0).use { assertNeverReady(it.localPort) }
    }

    @Test
    fun `a TV that got ready stays connected after the limit`() = runBlocking {
        FakeTv {
            greet()
            recordForever()
        }.use { tv ->
            val limit = 2.seconds
            val session = AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, TestIdentity.tv.fingerprint, tv.port, readyLimit = limit)
            val job = launch(Dispatchers.Default) { session.run() }
            withTimeout(5.seconds) { session.status.first { it.ready } }
            delay(limit + 500.milliseconds)
            assertTrue(session.status.value.ready)
            job.cancelAndJoin()
        }
    }

    /** Real TVs answer no key and only ping when idle, so steady scrolling is silent for as long as it lasts. */
    @Test
    fun `sending keys keeps a silent TV connected, and it counts as lost once they stop`(): Unit = runBlocking {
        FakeTv {
            greet()
            recordForever()
        }.use { tv ->
            val key = TestIdentity.tv.certificate.keyFingerprint()
            val limit = 500.milliseconds
            val session = AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, key, tv.port, silenceLimit = limit)
            val failure = async(Dispatchers.IO) { failureOf(session) }
            withTimeout(5.seconds) { session.status.first { it.ready } }
            repeat(20) {
                assertTrue(session.sendKey(22), "Lost after $it keys")
                delay(100.milliseconds)
            }
            assertTrue(assertNotNull(session.silence) >= limit * 3)
            assertIs<SocketTimeoutException>(withTimeout(5.seconds) { failure.await() })
        }
    }

    /** Treating this as "not paired" would stop the app from ever reconnecting to a restarting TV. */
    @Test
    fun `a TV hanging up during the handshake is a plain connection error`() {
        ServerSocket(0).use { server ->
            thread(isDaemon = true) { server.accept().use { it.getInputStream().read(ByteArray(4096)) } }
            val address = AtvAddress("127.0.0.1")
            val failure = failureOf(AtvSession(address, TestIdentity.phone.client, tvKey = "00", port = server.localPort))
            assertIs<IOException>(failure)
            assertFalse(failure is AtvException, "$failure")
        }
    }

    @Test
    fun `Android's wording of a refusal is recognised`() {
        val refused = "Read error: ssl=0x1: Failure in SSL library, usually a protocol error\n" +
            "error:10000416:SSL routines:OPENSSL_internal:SSLV3_ALERT_CERTIFICATE_UNKNOWN (tls_record.cc:491 0x1:0x3)"
        assertTrue(SSLProtocolException(refused).isRefusalByTv())
        assertFalse(SSLHandshakeException("connection closed").isRefusalByTv())
    }

    @Test
    fun `an unreachable TV fails instead of hanging`() {
        val tv = FakeTv { }
        tv.close()
        assertIs<IOException>(failureOf(session(tv)))
    }

    @Test
    fun `field counters win over batch edit counters`() {
        val counters = TextFieldCounters()
        counters.update(RemoteMessage(remote_ime_batch_edit = RemoteImeBatchEdit(1, 1)))
        assertEquals(1 to 1, counters.ime to counters.field)
        counters.update(
            RemoteMessage(remote_ime_key_inject = RemoteImeKeyInject(RemoteAppInfo(5), RemoteTextFieldStatus(38))),
        )
        counters.update(RemoteMessage(remote_ime_batch_edit = RemoteImeBatchEdit(1, 1)))
        assertEquals(5 to 38, counters.ime to counters.field)
    }
}
