package com.tvremote.app

import android.app.Application
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.tvremote.androidtv.AtvAddress
import com.tvremote.androidtv.AtvSession
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
import com.tvremote.androidtv.TestIdentity
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class LeftAppTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val tv = SavedTv("a", "Living Room", "127.0.0.1")
    private val opened = AtomicInteger()
    private val viewModel = RemoteViewModel(
        application,
        loadIdentity = { TestIdentity.phone.client },
        openSession = { tv, _ ->
            opened.incrementAndGet()
            AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.key, port = 1)
        },
    )
    private val state get() = viewModel.state.value

    @AfterTest
    fun stop() {
        viewModel.viewModelScope.cancel()
        application.finishSaving()
    }

    @Test
    fun `a TV chosen after the user left is only connected when they are back`() {
        application.inStore {
            saved.first().tvs.forEach { forget(it.key) }
            save(tv)
        }
        waitFor("the saved TV") { state.saved?.tvs == listOf(tv) }
        viewModel.start()
        waitFor("the first try") { opened.get() > 0 }

        viewModel.stop()
        opened.set(0)
        viewModel.connect(tv)
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            Thread.sleep(10)
        }
        assertEquals(0, opened.get())
        assertEquals(Phase.IDLE, state.connection.phase)
        assertEquals(tv.key, state.currentKey)

        viewModel.start()
        waitFor("a try after coming back") { opened.get() > 0 }
    }
}
