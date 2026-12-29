package com.tvremote.androidtv

import com.tvremote.androidtv.proto.RemoteAppInfo
import com.tvremote.androidtv.proto.RemoteConfigure
import com.tvremote.androidtv.proto.RemoteDirection
import com.tvremote.androidtv.proto.RemoteImeBatchEdit
import com.tvremote.androidtv.proto.RemoteImeKeyInject
import com.tvremote.androidtv.proto.RemoteKeyInject
import com.tvremote.androidtv.proto.RemoteMessage
import com.tvremote.androidtv.proto.RemotePingRequest
import com.tvremote.androidtv.proto.RemoteSetActive
import com.tvremote.androidtv.proto.RemoteSetVolumeLevel
import com.tvremote.androidtv.proto.RemoteStart
import com.tvremote.androidtv.proto.RemoteTextFieldStatus
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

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
            withTimeout(5.seconds) { session.status.first { it.foregroundApp != null } }

            assertEquals(615, nextReceived().remote_configure?.features)
            assertEquals(615, nextReceived().remote_set_active?.active)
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
            assertTrue(session.openLink("https://example.com"))
            assertEquals("https://example.com", nextReceived().remote_app_link_launch_request?.app_link)

            // Well under the 16 s read timeout: cancelling must not wait for the blocked read.
            withTimeout(2.seconds) { job.cancelAndJoin() }
            assertFalse(session.status.value.ready)
            assertFalse(session.sendKey(19))
        }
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
    fun `a dropped connection is a plain connection error`() {
        FakeTv { greet() }.use {
            val failure = failureOf(session(it))
            assertIs<IOException>(failure)
            assertFalse(failure is AtvException, "$failure")
        }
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
