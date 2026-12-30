package com.tvremote.app.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
import com.tvremote.app.RemoteState
import com.tvremote.app.RemoteViewModel
import com.tvremote.app.Saved
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteAppTest {
    @get:Rule
    val rule = createComposeRule()

    private val tv = SavedTv("a", "Living Room", "10.0.0.1")
    private val nearby = DiscoveredTv("Bedroom", "10.0.0.2", network = null)
    private val noTvs = RemoteState(saved = Saved())
    private val paired = RemoteState(
        saved = Saved(listOf(tv)),
        currentKey = tv.key,
        connection = ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, poweredOn = true)),
    )

    private var state by mutableStateOf(noTvs)
    private var asked = 0
    private val viewModel by lazy { RemoteViewModel(ApplicationProvider.getApplicationContext<Application>()) }

    private fun showApp(first: RemoteState, isAllowed: Boolean = true, isDenied: Boolean = false) {
        state = first
        rule.setContent {
            RemoteApp(state, viewModel, isAllowed, isDenied, onAskPermission = { asked++ }, onOpenSettings = {})
        }
    }

    private fun assertShows(text: String) = rule.onNodeWithText(text).assertExists()

    private fun tapIcon(label: String) {
        rule.onNodeWithContentDescription(label).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun `each state shows its screen`() {
        showApp(noTvs)
        assertShows("Find my TV")
        state = noTvs.copy(isChoosingTv = true, nearby = listOf(nearby))
        assertShows("Choose your TV")
        assertShows("Bedroom")
        state = state.copy(pairingWith = nearby)
        assertShows("Asking it to show a code…")
        state = state.copy(awaitingCode = true)
        assertShows("Enter the code on Bedroom")
        state = paired
        assertShows("Living Room")
        assertShows("Connected")
    }

    @Test
    fun `the remote says what is wrong and what to do`() {
        showApp(paired)
        for ((connection, text) in listOf(
            ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, poweredOn = false)) to "Asleep. Press power to wake it.",
            ConnectionState(Phase.CONNECTING) to "Connecting…",
            ConnectionState(Phase.RECONNECTING) to "Connection lost. Reconnecting…",
            ConnectionState(Phase.UNREACHABLE) to "No answer",
            ConnectionState(Phase.PAIR_AGAIN) to "Pair with Living Room again",
            ConnectionState(Phase.IDENTITY_CHANGED) to "Is this still your TV?",
        )) {
            state = paired.copy(connection = connection)
            assertShows(text)
        }
        assertShows("Pair again")
        rule.onNodeWithContentDescription("Up").assertDoesNotExist()
    }

    @Test
    fun `welcome asks for the permission and goes on to the search`() {
        showApp(noTvs, isAllowed = false)
        rule.onNodeWithText("Find my TV").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, asked)
        assertEquals(true, viewModel.state.value.isChoosingTv)
    }

    @Test
    fun `after a refusal only Settings can help`() {
        showApp(noTvs, isAllowed = false, isDenied = true)
        assertShows("Open Settings")
        rule.onNodeWithText("Find my TV").assertDoesNotExist()
    }

    @Test
    fun `the address can be typed after a long search without results`() {
        showApp(noTvs.copy(isChoosingTv = true))
        assertShows("Searching on this Wi-Fi…")
        rule.onNodeWithText("IP address").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(9_000)
        rule.waitForIdle()
        assertShows("IP address")
        assertShows("No TV found yet")
    }

    @Test
    fun `the address can also be typed when only another TV is found`() {
        showApp(noTvs.copy(isChoosingTv = true, nearby = listOf(nearby)))
        rule.onNodeWithText("IP address").assertDoesNotExist()
        rule.onNodeWithText("Enter an IP address").performClick()
        assertShows("IP address")
        assertShows("Bedroom")
    }

    @Test
    fun `the identity warning leads to the other TVs`() {
        showApp(paired.copy(connection = ConnectionState(Phase.IDENTITY_CHANGED)))
        rule.onNodeWithText("Choose another TV").performClick()
        assertShows("Your TVs")
    }

    @Test
    fun `each button opens its panel, and leaving the remote closes it`() {
        showApp(paired)
        for ((open, title) in listOf("Keyboard" to "Type on the TV", "Edit shortcuts" to "Shortcuts")) {
            tapIcon(open)
            assertShows(title)
            state = noTvs
            rule.waitForIdle()
            state = paired
            rule.onNodeWithText(title).assertDoesNotExist()
        }
        rule.onNodeWithText("Living Room").performClick()
        assertShows("Your TVs")
        assertShows("Add a TV")
    }
}
