package com.tvremote.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.Volume
import com.tvremote.app.readyShortcuts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class LayoutTest {
    @get:Rule
    val rule = createComposeRule()

    private fun showRemote(fontScale: Float = 1f, phase: Phase = Phase.CONNECTED, padMode: () -> PadMode = { PadMode.ARROWS }) = rule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            RemoteTheme {
                RemoteScreen(
                    tvName = "Living Room",
                    connection = ConnectionState(phase, AtvStatus(ready = true, poweredOn = true, volume = Volume(39, 100, false))),
                    padMode = padMode(),
                    shortcuts = readyShortcuts,
                    isPairing = false,
                    actions = RemoteActions(),
                )
            }
        }
    }

    private fun assertTouchTargets() {
        val smallest = with(rule.density) { 47.9.dp.toPx() }
        rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach {
            assertTrue(it.size.width >= smallest && it.size.height >= smallest, "${it.config} is only ${it.size}")
        }
    }

    @Test
    fun `everything fits on the phone without scrolling`() {
        showRemote()
        rule.onNodeWithContentDescription("Power").assertIsDisplayed()
        rule.onNodeWithContentDescription("Edit shortcuts").assertIsDisplayed()
        assertTouchTargets()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    fun `the touchpad has the size it was designed for and everything still fits`() {
        showRemote { PadMode.SWIPE }
        val touchpad = rule.onNodeWithContentDescription("Touchpad. Swipe to navigate, hold to repeat, tap to select.").fetchSemanticsNode().boundsInRoot.size
        assertEquals(with(rule.density) { Size(296.dp.toPx(), 363.dp.toPx()) }, touchpad)
        rule.onNodeWithContentDescription("Power").assertIsDisplayed()
        rule.onNodeWithContentDescription("Edit shortcuts").assertIsDisplayed()
        assertTouchTargets()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    fun `the other keys stay in place when the pad changes`() {
        var padMode by mutableStateOf(PadMode.ARROWS)
        showRemote { padMode }
        fun places() = listOf("Back", "Mute", "Volume up", "Play or pause", "Edit shortcuts")
            .map { rule.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot }
        val before = places()
        padMode = PadMode.SWIPE
        rule.waitForIdle()
        assertEquals(before, places())
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp-port-hdpi")
    fun `a small phone with the largest text reaches every key by scrolling`() {
        showRemote(fontScale = 2f, phase = Phase.UNREACHABLE)
        for (label in listOf("Up", "Down", "Left", "Right", "Back", "Volume up", "Fast forward", "Edit shortcuts")) {
            rule.onNodeWithContentDescription(label).performScrollTo().assertIsDisplayed()
        }
        assertTouchTargets()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp-port-hdpi")
    fun `a small phone with the largest text reaches every key below the touchpad`() {
        showRemote(fontScale = 2f) { PadMode.SWIPE }
        for (label in listOf("Back", "Mute", "Volume down", "Volume up", "Rewind", "Play or pause", "Fast forward", "Edit shortcuts")) {
            rule.onNodeWithContentDescription(label).performScrollTo().assertIsDisplayed()
        }
        assertTouchTargets()
    }
}
