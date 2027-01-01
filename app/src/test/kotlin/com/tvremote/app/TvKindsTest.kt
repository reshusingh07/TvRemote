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
import com.tvremote.firetv.FakeFireTv
import com.tvremote.firetv.FireTvPairing
import com.tvremote.firetv.FireTvSession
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

/** One TV of each kind, all with the same name, at the same address but for the port. */
@RunWith(RobolectricTestRunner::class)
class TvKindsTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val androidKeys = CopyOnWriteArrayList<Int>()
    private val androidTv = FakeTv(TestIdentity.tv) {
        greet()
        while (true) read(RemoteMessage.ADAPTER).remote_key_inject?.let { androidKeys += it.key_code }
    }
    private val appleTv = FakeAppleTv(codes = listOf("0427", "1111"))
    private val android = SavedTv(TestIdentity.tv.fingerprint, "Living Room", "127.0.0.1")
    private val nearbyApple = DiscoveredTv("Living Room", "127.0.0.1", network = null, TvType.APPLE_TV, appleTv.port)
    private val fireTv = FakeFireTv(pin = "0427")
    private val nearbyFire = DiscoveredTv("Living Room", "127.0.0.1", network = null, TvType.FIRE_TV)
    private val fire = SavedTv(fireTv.key, "Living Room", "127.0.0.1", type = TvType.FIRE_TV, token = fireTv.token)
    private val here = AtvAddress("127.0.0.1")
    private val phone = testIdentity()
    private var loadAppleIdentity = { phone }

    private val app by lazy {
        RemoteViewModel(
            application,
            loadAppleIdentity = { loadAppleIdentity() },
            openPairing = { if (it.type == TvType.FIRE_TV) FireTvPairing(here, fireTv.launcherPort, fireTv.remotePort) else null },
        ) { tv, _ ->
            when (tv.type) {
                TvType.ANDROID_TV -> AtvSession(here, TestIdentity.phone.client, tv.key, androidTv.port)
                TvType.APPLE_TV -> null
                TvType.FIRE_TV -> FireTvSession(here, tv.token, tv.key, fireTv.launcherPort, fireTv.remotePort)
            }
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

    private fun pairFire() {
        app.choose(nearbyFire)
        waitFor("the code") { app.state.value.awaitingCode }
        app.submitCode("0427")
        waitUntilConnected(fireTv.key)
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
        fireTv.close()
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
    fun `a Fire TV is paired after a wrong code, saved with its token, and gets the keys`() {
        app.choose(nearbyFire)
        waitFor("the code") { app.state.value.awaitingCode }
        app.submitCode("9999")
        waitFor("the answer") { app.state.value.wrongCodes == 1 }
        app.submitCode("0427")
        waitUntilConnected(fireTv.key)
        assertEquals(listOf(android, fire), app.state.value.saved?.tvs)

        assertTrue(app.key(KeyEvent.KEYCODE_MENU))
        waitFor("the Fire TV") { fireTv.keys.toList() == listOf("menu") }
        app.connect(android)
        waitUntilConnected(android.key)
        assertTrue(app.key(KeyEvent.KEYCODE_DPAD_DOWN))
        waitFor("the Android TV") { androidKeys.size == 1 }
        app.choose(nearbyFire)
        waitUntilConnected(fireTv.key)
        assertEquals(listOf("menu"), fireTv.keys.toList())
    }

    @Test
    fun `a phone the Fire TV forgot pairs again without a second entry`() {
        pairFire()
        fireTv.acceptsPhone = false
        app.key(KeyEvent.KEYCODE_HOME)
        waitFor("the refusal") { app.state.value.connection.phase == Phase.PAIR_AGAIN }
        fireTv.acceptsPhone = true
        app.pairAgain()
        waitFor("the code") { app.state.value.awaitingCode }
        app.submitCode("0427")
        waitUntilConnected(fireTv.key)
        assertEquals(listOf(android, fire), app.state.value.saved?.tvs)
    }

    @Test
    fun `a Fire TV that does not answer is reported as one`() {
        fireTv.close()
        app.choose(nearbyFire)
        waitFor("the failure") { app.state.value.failedPairing == TvType.FIRE_TV }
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
