package com.tvremote.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HeaderTest {
    @get:Rule
    val rule = createComposeRule()

    private val events = mutableListOf<String>()
    private var phase by mutableStateOf(Phase.CONNECTED)
    private var padMode by mutableStateOf<PadMode?>(PadMode.SWIPE)

    private fun showHeader() = rule.setContent {
        RemoteTheme {
            val actions = RemoteActions(
                onPadMode = { padMode = it },
                onSwitchTv = { events += "switch" },
                onRetry = { events += "connect" },
                onDisconnect = {
                    events += "disconnect"
                    phase = Phase.IDLE
                },
            )
            Header("Living Room", ConnectionState(phase, AtvStatus(ready = true, poweredOn = true)), padMode, actions)
        }
    }

    private fun openMenu() = rule.onNodeWithContentDescription("More options").performClick()

    private fun choose(text: String) {
        openMenu()
        rule.onNodeWithText(text).performClick()
        rule.onNodeWithText(text).assertDoesNotExist()
    }

    @Test
    fun `the menu changes the pad and marks the current one`() {
        showHeader()
        openMenu()
        rule.onNodeWithText("Swipe control").assertIsSelected()
        rule.onNodeWithText("D-pad control").assertIsNotSelected().performClick()
        assertEquals(PadMode.ARROWS, padMode)
        openMenu()
        rule.onNodeWithText("D-pad control").assertIsSelected()
        rule.onNodeWithText("Swipe control").performClick()
        assertEquals(PadMode.SWIPE, padMode)
    }

    @Test
    fun `the menu disconnects, and connects again`() {
        showHeader()
        choose("Select device")
        choose("Disconnect")
        choose("Connect")
        assertEquals(listOf("switch", "disconnect", "connect"), events)
    }

    @Test
    fun `a second tap while the menu closes does nothing`() {
        showHeader()
        openMenu()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val row = rule.onNode(hasText("Disconnect") or hasText("Connect"))
        row.performClick()
        rule.mainClock.advanceTimeBy(50)
        row.assertTextEquals("Disconnect").performClick()
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Disconnect").assertDoesNotExist()
        assertEquals(listOf("disconnect"), events)
    }

    @Test
    fun `the menu can be opened again while it closes`() {
        showHeader()
        openMenu()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("D-pad control").performClick()
        rule.mainClock.advanceTimeBy(50)
        openMenu()
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("D-pad control").assertIsSelected()
        rule.onNodeWithText("Swipe control").performClick().assertDoesNotExist()
        assertEquals(PadMode.SWIPE, padMode)
    }

    @Test
    fun `the name leads to the other TVs, also without a menu`() {
        showHeader()
        rule.onNodeWithText("Living Room").performClick()
        padMode = null
        rule.onNodeWithContentDescription("More options").assertDoesNotExist()
        rule.onNodeWithText("Living Room").performClick()
        assertEquals(listOf("switch", "switch"), events)
    }

    @Test
    fun `the connection is always spoken but only shown when something is wrong`() {
        showHeader()
        rule.onNode(hasStateDescription("Connected")).assertExists()
        rule.onNodeWithText("Connected").assertDoesNotExist()
        phase = Phase.RECONNECTING
        rule.onNode(hasStateDescription("Reconnecting…")).assertExists()
        rule.onNodeWithText("Reconnecting…").assertExists()
    }
}
