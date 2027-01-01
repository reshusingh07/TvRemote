package com.tvremote.app

import android.app.Application
import android.view.KeyEvent
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.tvremote.androidtv.AtvSession
import com.tvremote.androidtv.FakeTv
import com.tvremote.androidtv.TestIdentity
import com.tvremote.androidtv.greet
import com.tvremote.androidtv.proto.RemoteMessage
import com.tvremote.appletv.FakeAppleTv
import com.tvremote.appletv.testIdentity
import com.tvremote.core.AtvAddress
import com.tvremote.core.DiscoveredTv
import com.tvremote.core.Phase
import com.tvremote.core.SavedTv
import com.tvremote.core.TvType
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** An Android TV and an Apple TV with the same name, at the same address but for the port. */
@RunWith(RobolectricTestRunner::class)
class BothKindsTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val androidKeys = CopyOnWriteArrayList<Int>()
    private val androidTv = FakeTv(TestIdentity.tv) {
        greet()
        while (true) read(RemoteMessage.ADAPTER).remote_key_inject?.let { androidKeys += it.key_code }
    }
    private val appleTv = FakeAppleTv(codes = listOf("0427", "1111"))
    private val android = SavedTv(TestIdentity.tv.fingerprint, "Living Room", "127.0.0.1")
    private val nearbyApple = DiscoveredTv("Living Room", "127.0.0.1", network = null, TvType.APPLE_TV, appleTv.port)
    private val phone = testIdentity()
    private var loadAppleIdentity = { phone }

    private val app by lazy {
        RemoteViewModel(application, loadAppleIdentity = { loadAppleIdentity() }) { tv, _ ->
            if (tv.type == TvType.ANDROID_TV) AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.key, androidTv.port) else null
        }
    }

    private fun waitUntilConnected(key: String) =
        waitFor("the connection") { app.state.value.current?.key == key && app.state.value.connection.phase == Phase.CONNECTED }

    private fun pairApple() {
        app.choose(nearbyApple)
        waitFor("the code") { app.state.value.awaitingCode }
        app.submitCode("0427")
        waitUntilConnected(appleTv.key)
    }

    @BeforeTest
    fun saveAndroidTv() {
        application.inStore {
            // The file is shared by all tests of this process.
            saved.first().tvs.forEach { forget(it.key) }
            save(android)
        }
        waitFor("the saved TVs") { app.state.value.saved != null }
    }

    @AfterTest
    fun stop() {
        app.viewModelScope.cancel()
        application.finishSaving()
        androidTv.close()
        appleTv.close()
    }

    @Test
    fun `an Apple TV is paired as a new TV next to the Android TV of the same name`() {
        pairApple()
        val apple = SavedTv(appleTv.key, "Living Room", "127.0.0.1", type = TvType.APPLE_TV, port = appleTv.port)
        assertEquals(listOf(android, apple), app.state.value.saved?.tvs)
        assertEquals(apple.key, app.state.value.needsName)
    }

    @Test
    fun `a wrong code is reported, and the next one pairs`() {
        app.choose(nearbyApple)
        waitFor("the code") { app.state.value.awaitingCode }
        app.submitCode("9999")
        waitFor("the answer") { app.state.value.wrongCodes == 1 }
        assertEquals(Screen.ENTER_CODE, screenFor(app.state.value, isAllowed = true))
        app.submitCode("1111")
        waitUntilConnected(appleTv.key)
    }

    @Test
    fun `keys reach only the chosen TV, whichever kind it is`() {
        pairApple()
        repeat(2) {
            assertTrue(app.key(KeyEvent.KEYCODE_DPAD_UP))
            waitFor("the Apple TV") { appleTv.buttons.size == 2 * (it + 1) }
            app.connect(android)
            waitUntilConnected(android.key)
            assertTrue(app.key(KeyEvent.KEYCODE_DPAD_DOWN))
            waitFor("the Android TV") { androidKeys.size == it + 1 }
            app.choose(nearbyApple)
            waitUntilConnected(appleTv.key)
        }
        assertEquals(List(2) { KeyEvent.KEYCODE_DPAD_DOWN }, androidKeys.toList())
        assertEquals(List(2) { listOf("1 down", "1 up") }.flatten(), appleTv.buttons.toList())
    }

    @Test
    fun `a phone the Apple TV forgot pairs again, and keeps the name the user gave`() {
        pairApple()
        val apple = checkNotNull(app.state.value.current)
        app.rename(apple, "Kitchen")
        appleTv.forgetPhones()
        app.connect(apple)
        waitFor("the refusal") { app.state.value.connection.phase == Phase.PAIR_AGAIN }
        app.pairAgain()
        waitFor("the code") { app.state.value.awaitingCode }
        app.submitCode("1111")
        waitUntilConnected(appleTv.key)
        assertEquals(listOf("Living Room", "Kitchen"), app.state.value.saved?.tvs?.map { it.title })
    }

    @Test
    fun `a failing phone storage does not crash, and the next try works`() {
        loadAppleIdentity = { throw IOException("Keystore") }
        app.choose(nearbyApple)
        waitFor("the failure") { app.state.value.failedPairing == TvType.APPLE_TV }
        loadAppleIdentity = { phone }
        pairApple()
    }
}
