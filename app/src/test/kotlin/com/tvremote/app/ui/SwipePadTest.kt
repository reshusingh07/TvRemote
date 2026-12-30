package com.tvremote.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.app.readyShortcuts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class SwipePadTest {
    @get:Rule
    val rule = createComposeRule()

    private val presses = mutableListOf<Pair<Int, Boolean>>()
    private val pad get() = rule.onNodeWithText("Swipe to move. Tap for OK.")

    private fun showPad() = rule.setContent {
        RemoteTheme {
            RemoteScreen(
                tvName = "TV",
                connection = ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, poweredOn = true)),
                padMode = PadMode.SWIPE,
                shortcuts = readyShortcuts.take(3),
                isPairing = false,
                actions = RemoteActions(onKey = { code, isRepeat -> presses.add(code to isRepeat) }),
            )
        }
    }

    private fun swipe(x: Float, y: Float): List<Pair<Int, Boolean>> {
        presses.clear()
        pad.performTouchInput { swipe(center, center + Offset(x, y), durationMillis = 200) }
        rule.waitForIdle()
        return presses.toList()
    }

    @Test
    fun `a tap is OK`() {
        showPad()
        pad.performClick()
        rule.waitForIdle()
        assertEquals(listOf(PadKey.OK.code to false), presses)
    }

    @Test
    fun `a swipe moves in its own direction, starts with a normal press and is never OK`() {
        showPad()
        for ((key, path) in mapOf(
            PadKey.RIGHT to (450f to 20f),
            PadKey.LEFT to (-450f to -20f),
            PadKey.DOWN to (20f to 450f),
            PadKey.UP to (-20f to -450f),
        )) {
            val sent = swipe(path.first, path.second)
            assertEquals(listOf(key.code to false, key.code to true), sent, "$key")
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp-port-480dpi")
    fun `swiping up on a short phone does not scroll the page`() {
        showPad()
        val scrolls = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        val range = rule.onNode(scrolls).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(range.maxValue() > 0f, "the page has to be scrollable for this test")
        swipe(0f, -200f)
        assertEquals(0f, range.value())
    }

    @Test
    fun `a screen reader gets the arrows as actions`() {
        showPad()
        val actions = pad.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Up", "Down", "Left", "Right"), actions.map { it.label })
        rule.runOnUiThread { actions.forEach { it.action() } }
        assertEquals(listOf(PadKey.UP, PadKey.DOWN, PadKey.LEFT, PadKey.RIGHT).map { it.code }, presses.map { it.first })
    }
}
