package com.tvremote.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.TextBox
import com.tvremote.androidtv.Volume
import com.tvremote.app.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class LayoutTest {
    @get:Rule
    val rule = createComposeRule()

    private fun showRemote(
        fontScale: Float = 1f,
        phase: Phase = Phase.CONNECTED,
        textBox: TextBox? = null,
        voice: () -> Voice = { Voice.OFF },
        padMode: () -> PadMode = { PadMode.ARROWS },
    ) = rule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            RemoteTheme {
                RemoteScreen(
                    tvName = "Living Room",
                    connection = ConnectionState(phase, AtvStatus(ready = true, poweredOn = true, volume = Volume(39, 100, false), textBox = textBox, features = 623)),
                    padMode = padMode(),
                    isPairing = false,
                    actions = RemoteActions(),
                    voice = voice(),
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
        rule.onNodeWithContentDescription("Volume up").assertIsDisplayed()
        assertEquals(bounds("Volume down").width, bounds("Volume up").width, absoluteTolerance = 1f)
        assertTouchTargets()
    }

    private fun bounds(label: String) = rule.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot

    private fun assertTouchpad(width: Int, height: Int) {
        showRemote { PadMode.SWIPE }
        val touchpad = bounds("Touchpad. Swipe to navigate, hold to repeat, tap to select.")
        assertEquals(with(rule.density) { width.dp.toPx() }, touchpad.width, absoluteTolerance = 1f)
        assertEquals(with(rule.density) { height.dp.toPx() }, touchpad.height, absoluteTolerance = 1f)
        assertEquals(touchpad.left, bounds("Back").left)
        assertEquals(touchpad.right, bounds("Power").right)
        val scrolls = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        assertEquals(0f, rule.onNode(scrolls).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue())
        assertTouchTargets()
    }

    // The height a phone of 780 dp has left between its status bar and gesture bar.
    @Test
    @Config(qualifiers = "w360dp-h731dp-port-xxhdpi")
    fun `the touchpad has the size it was designed for and everything still fits`() = assertTouchpad(328, 525)

    @Test
    @Config(qualifiers = "w320dp-h533dp-port-xhdpi")
    fun `the touchpad leaves room for every key on a small phone`() = assertTouchpad(288, 341)

    @Test
    @Config(qualifiers = "w360dp-h731dp-port-xxhdpi")
    fun `the D-pad keeps its own size next to the larger touchpad`() {
        showRemote()
        val size = with(rule.density) { 296.dp.toPx() }
        assertEquals(size, bounds("Right").right - bounds("Left").left, absoluteTolerance = 1f)
        assertEquals(size, bounds("Down").bottom - bounds("Up").top, absoluteTolerance = 1f)
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port-xhdpi")
    fun `the touchpad does not become a strip on a tablet`() {
        showRemote { PadMode.SWIPE }
        val touchpad = bounds("Touchpad. Swipe to navigate, hold to repeat, tap to select.")
        assertEquals(1.6f, touchpad.height / touchpad.width, absoluteTolerance = 0.01f)
    }

    @Test
    @Config(qualifiers = "w360dp-h731dp-port-xxhdpi")
    fun `no two keys overlap`() {
        var padMode by mutableStateOf(PadMode.SWIPE)
        showRemote { padMode }
        for (mode in PadMode.entries) {
            padMode = mode
            rule.waitForIdle()
            // The quarters of the D-pad and its OK are cut to shape, so only their rectangles overlap.
            val arrows = PadKey.entries.map { it.name.lowercase() }
            val keys = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
                .filter { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single()?.lowercase() !in arrows }
                .map { it.boundsInRoot }
            for ((i, key) in keys.withIndex()) for (other in keys.drop(i + 1)) assertFalse(key.overlaps(other), "$key and $other in $mode")
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    fun `everything still fits when the keyboard can be opened`() {
        showRemote(textBox = TextBox(counter = 1, label = "Search", text = "")) { PadMode.SWIPE }
        rule.onNodeWithText("Open keyboard").assertIsDisplayed()
        rule.onNodeWithContentDescription("Volume up").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    fun `the other keys stay in place when the pad changes`() {
        var padMode by mutableStateOf(PadMode.ARROWS)
        showRemote { padMode }
        fun places() = listOf("Back", "Voice search", "Mute", "Volume up")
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
        for (label in listOf("Up", "Down", "Left", "Right", "Back", "Voice search", "Volume up")) {
            rule.onNodeWithContentDescription(label).performScrollTo().assertIsDisplayed()
        }
        assertTouchTargets()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp-port-hdpi")
    fun `a small phone with the largest text reaches every key below the touchpad`() {
        showRemote(fontScale = 2f) { PadMode.SWIPE }
        for (label in listOf("Back", "Voice search", "Mute", "Volume down", "Volume up")) {
            rule.onNodeWithContentDescription(label).performScrollTo().assertIsDisplayed()
        }
        assertTouchTargets()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp-port-hdpi")
    fun `the menu fits a small phone with the largest text and keeps its width when the pad changes`() {
        // The menu is its own window, which only follows the setting of the phone.
        RuntimeEnvironment.setFontScale(2f)
        var padMode by mutableStateOf(PadMode.SWIPE)
        showRemote(fontScale = 2f) { padMode }
        rule.onNodeWithContentDescription("More options").performClick()
        for (label in listOf("Select device", "Disconnect", "Swipe control", "D-pad control")) {
            rule.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        }
        assertTouchTargets()
        fun width() = rule.onNodeWithText("Swipe control").fetchSemanticsNode().size.width
        val before = width()
        padMode = PadMode.ARROWS
        rule.waitForIdle()
        assertEquals(before, width())
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp-port-hdpi")
    fun `nothing moves or disappears while the microphone is on`() {
        var voice by mutableStateOf(Voice.OFF)
        showRemote(voice = { voice })
        fun places() = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }
        val before = places()
        for (next in Voice.entries) {
            voice = next
            rule.waitForIdle()
            assertEquals(before, places(), "$next")
        }
    }
}
