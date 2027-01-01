package com.tvremote.app

import android.app.Application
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
import com.tvremote.androidtv.proto.RemoteMessage
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class TwoTvsTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val leftKeys = CopyOnWriteArrayList<Int>()
    private val rightKeys = CopyOnWriteArrayList<Int>()
    private val leftTv = FakeTv(TestIdentity.tv) { listen(leftKeys) }
    private val rightTv = FakeTv(TestIdentity.phone) { listen(rightKeys) }
    private val left = SavedTv(TestIdentity.tv.fingerprint, "Left", "left")
    private val right = SavedTv(TestIdentity.phone.fingerprint, "Right", "right")
    private val ports = mutableMapOf(left.host to leftTv.port, right.host to rightTv.port)
    private val viewModels = mutableListOf<RemoteViewModel>()

    private fun FakeTv.Peer.listen(keys: MutableList<Int>) {
        greet()
        while (true) read(RemoteMessage.ADAPTER).remote_key_inject?.let { keys += it.key_code }
    }

    private fun startApp() = RemoteViewModel(application) { tv, location ->
        AtvSession(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.key, ports.getValue(location.host))
    }.also { viewModel ->
        viewModels += viewModel
        waitFor("the saved TVs") { viewModel.state.value.saved != null }
    }

    private fun RemoteViewModel.waitUntilConnected(tv: SavedTv) =
        waitFor(tv.name) { state.value.current?.key == tv.key && state.value.connection.phase == Phase.CONNECTED }

    @BeforeTest
    fun pairBoth() = application.inStore {
        // The file is shared by all tests of this process.
        saved.first().tvs.forEach { forget(it.key) }
        save(left)
        save(right)
    }

    @AfterTest
    fun stop() {
        viewModels.forEach { it.viewModelScope.cancel() }
        application.finishSaving()
        leftTv.close()
        rightTv.close()
    }

    @Test
    fun `each key reaches only the chosen TV`() {
        val app = startApp()
        app.connect(left)
        app.waitUntilConnected(left)
        repeat(3) { assertTrue(app.key(KeyEvent.KEYCODE_DPAD_UP)) }
        waitFor("the keys") { leftKeys.size == 3 }

        app.connect(right)
        app.waitUntilConnected(right)
        repeat(2) { assertTrue(app.key(KeyEvent.KEYCODE_DPAD_DOWN)) }
        waitFor("the keys") { rightKeys.size == 2 }
        assertEquals(List(3) { KeyEvent.KEYCODE_DPAD_UP }, leftKeys.toList())
        assertEquals(List(2) { KeyEvent.KEYCODE_DPAD_DOWN }, rightKeys.toList())
    }

    @Test
    fun `the keys still work after choosing twice at the same moment`() {
        val app = startApp()
        repeat(3) {
            app.connect(left)
            app.waitUntilConnected(left)
            app.connect(right)
            app.connect(right)
            app.waitUntilConnected(right)
            // Long enough for whatever the older connections still do.
            repeat(10) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            assertTrue(app.key(KeyEvent.KEYCODE_HOME), "round $it")
        }
    }

    @Test
    fun `a key pressed while switching is reported as not sent`() {
        val app = startApp()
        app.connect(left)
        app.waitUntilConnected(left)
        app.connect(right)
        assertEquals(right.key, app.state.value.current?.key)
        assertFalse(app.key(KeyEvent.KEYCODE_HOME))
        app.waitUntilConnected(right)
        app.disconnect()
        assertFalse(app.key(KeyEvent.KEYCODE_HOME))
    }

    @Test
    fun `a chosen TV that is off is still the chosen one after a restart, and the list keeps its order`() {
        val app = startApp()
        app.connect(right)
        app.waitUntilConnected(right)
        app.connect(left)
        app.waitUntilConnected(left)
        rightTv.close()
        app.connect(right)
        waitFor("the choice") { app.state.value.current?.key == right.key && app.state.value.saved?.lastUsed == right.key }

        val restarted = startApp()
        assertEquals(right.key, restarted.state.value.current?.key)
        assertEquals(listOf("Left", "Right"), restarted.state.value.saved?.tvs?.map { it.name })
    }

    @Test
    fun `forgetting the TV in use does not connect to the other one`() {
        val app = startApp()
        app.connect(left)
        app.waitUntilConnected(left)
        app.forget(left)
        waitFor("forgetting") { app.state.value.saved?.tvs?.size == 1 }
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertEquals(right.key, app.state.value.current?.key)
        assertEquals(Phase.IDLE, app.state.value.connection.phase)
    }

    @Test
    fun `a problem of a forgotten TV is not blamed on the other one`() {
        val refusing = FakeTv(TestIdentity.phone, acceptClient = false) { greet() }
        ports[right.host] = refusing.port
        val app = startApp()
        app.connect(right)
        waitFor("the refusal") { app.state.value.connection.phase == Phase.PAIR_AGAIN }
        app.forget(right)
        waitFor("forgetting") { app.state.value.saved?.tvs?.size == 1 }
        assertEquals(Phase.IDLE, app.state.value.connection.phase)
        refusing.close()
    }
}
