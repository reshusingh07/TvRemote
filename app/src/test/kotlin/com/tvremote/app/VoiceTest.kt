package com.tvremote.app

import android.app.Application
import android.media.AudioRecord
import android.os.Looper
import android.view.KeyEvent
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.tvremote.androidtv.AtvAddress
import com.tvremote.androidtv.AtvSession
import com.tvremote.androidtv.FakeTv
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
import com.tvremote.androidtv.TestIdentity
import com.tvremote.androidtv.greet
import com.tvremote.androidtv.proto.RemoteAppInfo
import com.tvremote.androidtv.proto.RemoteImeKeyInject
import com.tvremote.androidtv.proto.RemoteMessage
import com.tvremote.androidtv.proto.RemoteVoiceBegin
import com.tvremote.androidtv.proto.RemoteVoiceEnd
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAudioRecord

@RunWith(RobolectricTestRunner::class)
class VoiceTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val tv = SavedTv(TestIdentity.tv.fingerprint, "TV", "tv")
    private val heard = AtomicInteger()
    private val ends = AtomicInteger()
    private val reads = AtomicInteger()
    private var readResult = 0
    private var tvEndsAfter = Int.MAX_VALUE
    private var recorded = 0

    @Volatile
    private var dropTv = false
    private val pieces = CopyOnWriteArrayList<ByteArray>()
    private val fakeTv = FakeTv {
        greet()
        while (true) {
            val message = read(RemoteMessage.ADAPTER)
            if (message.remote_key_inject?.key_code == 84) showApp("com.google.android.katniss")
            if (message.remote_key_inject?.key_code == 3) showApp("com.example.tv")
            if (message.remote_key_inject?.key_code == 84) write(RemoteMessage.ADAPTER, RemoteMessage(remote_voice_begin = RemoteVoiceBegin(7)))
            message.remote_voice_payload?.let {
                pieces += it.toByteArray()
                if (heard.addAndGet(it.size) == tvEndsAfter) {
                    write(RemoteMessage.ADAPTER, RemoteMessage(remote_voice_payload = RemoteVoiceEnd(7).encodeByteString()))
                }
            }
            if (message.remote_voice_end != null) ends.incrementAndGet()
            if (dropTv) return@FakeTv
        }
    }
    private val app by lazy {
        RemoteViewModel(application) { tv, _ -> AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.key, fakeTv.port) }
    }

    @BeforeTest
    fun connect() {
        application.inStore {
            saved.first().tvs.forEach { forget(it.key) }
            save(tv)
        }
        ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
            override fun readInByteArray(audioData: ByteArray, offsetInBytes: Int, sizeInBytes: Int, isBlocking: Boolean): Int {
                reads.incrementAndGet()
                Thread.sleep(sizeInBytes / 160L)
                repeat(sizeInBytes) { audioData[offsetInBytes + it] = (recorded++ % 251).toByte() }
                return if (readResult < 0) readResult else sizeInBytes
            }
        })
        waitFor("the saved TVs") { app.state.value.saved != null }
        app.connect(tv)
        waitFor("the TV") { app.state.value.connection.phase == Phase.CONNECTED }
    }

    @AfterTest
    fun stop() {
        app.viewModelScope.cancel()
        application.finishSaving()
        ShadowAudioRecord.clearSource()
        fakeTv.close()
    }

    private fun FakeTv.Peer.showApp(name: String) =
        write(RemoteMessage.ADAPTER, RemoteMessage(remote_ime_key_inject = RemoteImeKeyInject(RemoteAppInfo(app_package = name))))

    private fun pass(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun waitForVoice(voice: Voice) = waitFor("$voice") { app.state.value.voice == voice }

    private fun assertMicrophoneIsOff() {
        val before = reads.get()
        Thread.sleep(200)
        assertEquals(before, reads.get())
    }

    @Test
    fun `the TV hears the user until the second tap, again and again`() {
        repeat(2) { round ->
            heard.set(0)
            app.speak()
            waitForVoice(Voice.LISTENING)
            waitFor("the sound") { heard.get() >= 9_600 }
            app.speak()
            waitForVoice(Voice.OFF)
            waitFor("the end") { ends.get() == round + 1 }
            assertMicrophoneIsOff()
        }
    }

    @Test
    fun `the TV gets every recorded byte in order, 100 ms at a time`() {
        app.speak()
        waitFor("the sound") { pieces.size >= 5 }
        app.speak()
        waitForVoice(Voice.OFF)
        assertEquals(setOf(3_200), pieces.map { it.size }.toSet())
        val sound = pieces.flatMap { it.toList() }
        assertEquals(List(sound.size) { (it % 251).toByte() }, sound)
    }

    @Test
    fun `it is processing until the TV leaves its voice search`() {
        tvEndsAfter = 9_600
        app.speak()
        waitForVoice(Voice.LISTENING)
        waitFor("the level") { app.voiceLevel.value > 0f }
        waitForVoice(Voice.PROCESSING)
        assertMicrophoneIsOff()
        assertEquals(0f, app.voiceLevel.value)
        pass(1_000)
        assertEquals(Voice.PROCESSING, app.state.value.voice)
        app.key(KeyEvent.KEYCODE_HOME)
        waitForVoice(Voice.DONE)
        pass(1_000)
        assertEquals(Voice.OFF, app.state.value.voice)
    }

    @Test
    fun `the next search can start right after the last one`() {
        tvEndsAfter = 3_200
        app.speak()
        waitForVoice(Voice.PROCESSING)
        app.key(KeyEvent.KEYCODE_HOME)
        pass(500)
        waitForVoice(Voice.DONE)
        app.speak()
        waitForVoice(Voice.LISTENING)
    }

    @Test
    fun `it does not wait forever for a TV that keeps showing its answer`() {
        tvEndsAfter = 3_200
        app.speak()
        waitForVoice(Voice.PROCESSING)
        pass(500)
        pass(1_600)
        assertEquals(Voice.DONE, app.state.value.voice)
    }

    @Test
    fun `losing the TV while speaking is a failure, not done`() {
        app.speak()
        waitFor("the sound") { heard.get() > 0 }
        dropTv = true
        waitForVoice(Voice.FAILED)
    }

    @Test
    fun `leaving the app turns the microphone off`() {
        app.speak()
        waitFor("the sound") { heard.get() > 0 }
        app.stop()
        waitForVoice(Voice.OFF)
        assertMicrophoneIsOff()
    }

    @Test
    fun `a microphone that does not work is reported`() {
        readResult = AudioRecord.ERROR_INVALID_OPERATION
        app.speak()
        waitForVoice(Voice.FAILED)
        app.forgetVoiceFailure()
        assertEquals(Voice.OFF, app.state.value.voice)
    }

    @Test
    fun `without a connection it fails and the microphone stays off`() {
        app.disconnect()
        app.speak()
        waitForVoice(Voice.FAILED)
        assertEquals(0, reads.get())
    }
}
