package com.tvremote.app

import android.app.Application
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.tvremote.androidtv.AtvException
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
import com.tvremote.androidtv.TestIdentity
import java.security.ProviderException
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class PhoneKeyTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val tv = SavedTv("a", "Living Room", "127.0.0.1")

    @Volatile
    private var isBroken = true
    private val loads = mutableListOf<Boolean>()
    private var replaced = 0
    private val viewModel by lazy {
        RemoteViewModel(
            application,
            loadIdentity = { mayCreate ->
                loads += mayCreate
                if (isBroken) throw AtvException.NoPhoneKey(ProviderException("Keystore is broken"))
                TestIdentity.phone.client
            },
            replaceIdentity = {
                replaced++
                TestIdentity.phone.client
            },
        )
    }
    private val state get() = viewModel.state.value
    private val screen get() = screenFor(state, isAllowed = true)

    private fun open(vararg saved: SavedTv) {
        application.inStore {
            this.saved.first().tvs.forEach { forget(it.key) }
            saved.forEach { save(it) }
        }
        viewModel
        waitFor("the failure") { state.hasPhoneKeyFailed }
        assertEquals(Screen.PHONE_KEY, screen)
    }

    /** Says so after a few tries, with pauses that only pass when the clock is moved. */
    private fun waitForTries() = waitFor("a try to reach the TV") {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        state.connection.phase == Phase.UNREACHABLE
    }

    /** Otherwise a crash of the app would only be a line in the log of the test. */
    private val crashes = mutableListOf<Throwable>()
    private val handlerBefore = Thread.getDefaultUncaughtExceptionHandler()

    @BeforeTest
    fun watchForCrashes() = Thread.setDefaultUncaughtExceptionHandler { _, crash -> crashes += crash }

    @AfterTest
    fun stop() {
        Thread.setDefaultUncaughtExceptionHandler(handlerBefore)
        viewModel.viewModelScope.cancel()
        application.finishSaving()
        assertEquals(emptyList(), crashes)
    }

    @Test
    fun `connecting without a key does not crash and retrying connects`() {
        open(tv)
        viewModel.connect(tv)
        waitFor("the connection to give up") { state.connection.phase == Phase.IDLE }

        viewModel.retryPhoneKey()
        waitFor("the second failure") { state.hasPhoneKeyFailed && state.connection.phase == Phase.IDLE }

        isBroken = false
        viewModel.retryPhoneKey()
        waitForTries()
        assertEquals(Screen.REMOTE, screen)
        assertEquals(0, replaced)
    }

    @Test
    fun `a missing key is only created on its own while no TV knows it`() {
        open(tv)
        assertEquals(listOf(false), loads)
    }

    @Test
    fun `pairing without a key does not crash`() {
        open()
        assertEquals(listOf(true), loads)
        viewModel.choose(DiscoveredTv("Bedroom", "127.0.0.1", network = null))
        waitFor("the pairing to fail") { state.pairingFailed }
        assertEquals(Screen.PHONE_KEY, screen)
    }

    @Test
    fun `a new key keeps the TVs`() {
        open(tv)
        viewModel.replacePhoneKey()
        waitForTries()
        assertEquals(1, replaced)
        assertEquals(listOf(tv), state.saved?.tvs)
        assertEquals(Screen.REMOTE, screen)
    }
}
