package com.tvremote.app

import android.app.Application
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.SavedTv
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class RemoteViewModelTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val saved = SavedTv("a", "Living Room", "127.0.0.1")
    private val unknown = DiscoveredTv("Bedroom", "127.0.0.2", network = null)

    private val viewModel by lazy { RemoteViewModel(application) }

    @BeforeTest
    fun saveOneTv() {
        runBlocking { SavedTvStore(application.savedTvFile).save(saved) }
        while (viewModel.state.value.saved == null) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    /** The Android Keystore does not exist here, so a pairing must not get as far as using it. */
    @AfterTest
    fun stop() = viewModel.viewModelScope.cancel()

    @Test
    fun `choosing a saved TV ends an unfinished pairing with another one`() {
        viewModel.chooseTv()
        viewModel.choose(unknown)
        assertEquals(unknown, viewModel.state.value.pairingWith)

        viewModel.choose(DiscoveredTv(saved.name, saved.host, network = null))
        assertEquals(null, viewModel.state.value.pairingWith)
        assertEquals(Screen.REMOTE, screenFor(viewModel.state.value, isAllowed = true))
    }
}
