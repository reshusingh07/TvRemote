package com.tvremote.app.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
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
        assertShows("Connect your TV")
        state = noTvs.copy(nearby = listOf(nearby))
        assertShows("Bedroom")
        state = state.copy(pairingWith = nearby)
        assertShows("Asking it to show a code…")
        state = state.copy(awaitingCode = true)
        assertShows("Type the 6 characters shown on Bedroom.")
        state = paired
        assertShows("Living Room")
        rule.onNode(hasStateDescription("Connected")).assertExists()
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
    fun `welcome asks for the permission`() {
        showApp(noTvs, isAllowed = false)
        rule.onNodeWithText("Find my TV").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, asked)
    }

    @Test
    fun `there is only a way back when there is a remote to go back to`() {
        showApp(noTvs)
        rule.onNodeWithContentDescription("Go back").assertDoesNotExist()
        state = paired.copy(isChoosingTv = true)
        rule.onNodeWithContentDescription("Go back").assertExists()
    }

    @Test
    fun `TVs with the same name are told apart by their address`() {
        showApp(noTvs.copy(isChoosingTv = true, nearby = listOf(nearby, nearby.copy(name = "R3G", host = "10.0.0.3"))))
        rule.onNodeWithText("10.0.0.2").assertDoesNotExist()
        state = state.copy(nearby = listOf(nearby, nearby.copy(host = "10.0.0.3")))
        assertShows("10.0.0.2")
        assertShows("10.0.0.3")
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
        assertShows("Connect your TV")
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
        rule.onNodeWithText("My TV isn’t here").performScrollTo().performClick()
        assertShows("IP address")
        assertShows("Bedroom")
    }

    @Test
    fun `the identity warning leads to the other TVs`() {
        showApp(paired.copy(connection = ConnectionState(Phase.IDENTITY_CHANGED)))
        rule.onNodeWithText("Choose another TV").performClick()
        assertShows("Select a device")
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
        assertShows("Select a device")
        assertShows("Add a TV")
    }

    @Test
    fun `the menu also leads to the other TVs`() {
        showApp(paired)
        tapIcon("More options")
        rule.onNodeWithText("Select device").performClick()
        assertShows("Select a device")
        assertShows("Add a TV")
    }

    @Test
    fun `choosing the TV in use only closes its panel`() {
        showApp(paired)
        rule.onNodeWithText("Living Room").performClick()
        assertShows("Select a device")
        rule.onAllNodesWithText("Living Room").onLast().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Select a device").assertDoesNotExist()
        rule.onNode(hasStateDescription("Connected")).assertExists()
    }
}
