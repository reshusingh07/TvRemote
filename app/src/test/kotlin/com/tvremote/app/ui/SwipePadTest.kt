package com.tvremote.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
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
    private val holds = mutableListOf<Pair<Int, Boolean>>()
    private var tvListens = true
    private var isShown by mutableStateOf(true)
    private var padMode by mutableStateOf(PadMode.SWIPE)
    private val pad get() = rule.onNodeWithContentDescription("Touchpad. Swipe to navigate, hold to repeat, tap to select.")

    private fun showPad() = rule.setContent {
        if (isShown) RemoteTheme {
            RemoteScreen(
                tvName = "TV",
                connection = ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, poweredOn = true)),
                padMode = padMode,
                shortcuts = readyShortcuts.take(3),
                isPairing = false,
                actions = RemoteActions(
                    onKey = { code, isRepeat ->
                        presses.add(code to isRepeat)
                        tvListens
                    },
                    onHold = { code, isHeld ->
                        holds.add(code to isHeld)
                        tvListens
                    },
                ),
            )
        }
    }

    private fun swipe(x: Float, y: Float, millis: Long = 200): List<Pair<Int, Boolean>> {
        presses.clear()
        pad.performTouchInput { swipe(center, center + Offset(x, y), millis) }
        rule.waitForIdle()
        return presses.toList()
    }

    private fun pass(millis: Long) {
        rule.mainClock.advanceTimeBy(millis)
        rule.waitForIdle()
    }

    private fun touch(gesture: TouchInjectionScope.() -> Unit) {
        pad.performTouchInput(gesture)
        rule.waitForIdle()
    }

    @Test
    fun `a tap is OK, also when the finger shakes`() {
        showPad()
        pad.performClick()
        rule.waitForIdle()
        touch {
            down(center)
            moveBy(Offset(5.dp.toPx(), 0f))
            up()
        }
        assertEquals(List(2) { PadKey.OK.code to false }, presses)
        assertEquals(emptyList(), holds)
    }

    @Test
    fun `a swipe is one press in its own direction, short or long, slow or fast`() {
        showPad()
        for ((key, way) in mapOf(
            PadKey.RIGHT to Offset(1f, 0.1f),
            PadKey.LEFT to Offset(-1f, -0.1f),
            PadKey.DOWN to Offset(0.1f, 1f),
            PadKey.UP to Offset(-0.1f, -1f),
        )) {
            for (distance in listOf(60f, 150f, 420f)) for (millis in listOf(20L, 100L, 600L)) {
                assertEquals(listOf(key.code to false), swipe(way.x * distance, way.y * distance, millis), "$key $distance px in $millis ms")
            }
        }
        assertEquals(emptyList(), holds)
    }

    @Test
    fun `a flick that arrives as a single movement still counts`() {
        showPad()
        touch {
            down(center)
            updatePointerTo(0, center + Offset(200f, 0f))
            up()
        }
        assertEquals(listOf(PadKey.RIGHT.code to false), presses)
    }

    @Test
    fun `resting after a swipe repeats, faster after a while, and stops with the finger`() {
        showPad()
        // Otherwise waiting for the dot to settle uses up some of the time measured here.
        rule.mainClock.autoAdvance = false
        touch {
            down(center)
            moveBy(Offset(100f, 0f))
        }
        assertEquals(1, presses.size)
        pass(650)
        assertEquals(1, presses.size)
        pass(150)
        assertEquals(2, presses.size)
        pass(500)
        assertEquals(3, presses.size)
        pass(1_000)
        assertEquals(7, presses.size)
        assertEquals(listOf(false) + List(6) { true }, presses.map { it.second })
        touch { up() }
        pass(2_000)
        assertEquals(7, presses.size)
        assertEquals(emptyList(), holds)
    }

    @Test
    fun `turning without lifting presses the new arrow at once and repeats that one`() {
        showPad()
        touch {
            down(center)
            moveBy(Offset(100f, 0f))
            moveBy(Offset(0f, 200f))
        }
        pass(800)
        assertEquals(listOf(PadKey.RIGHT to false, PadKey.DOWN to false, PadKey.DOWN to true).map { it.first.code to it.second }, presses)
        touch { up() }
    }

    @Test
    fun `a press the TV did not get ends the repeating`() {
        showPad()
        touch {
            down(center)
            moveBy(Offset(100f, 0f))
        }
        tvListens = false
        pass(5_000)
        assertEquals(2, presses.size)
        touch { up() }
    }

    @Test
    fun `the hint goes away once the pad is used, and comes back with the pad`() {
        showPad()
        val hint = rule.onNodeWithText("Swipe to navigate", useUnmergedTree = true)
        for (use in listOf<() -> Unit>({ pad.performClick() }, { swipe(150f, 0f) })) {
            hint.assertExists()
            use()
            rule.waitForIdle()
            hint.assertDoesNotExist()
            padMode = PadMode.ARROWS
            rule.waitForIdle()
            padMode = PadMode.SWIPE
            rule.waitForIdle()
        }
    }

    private val heldAndReleased = listOf(PadKey.OK.code to true, PadKey.OK.code to false)

    @Test
    fun `a long press holds OK on the TV until the finger lifts, and is no tap or swipe`() {
        showPad()
        touch { down(center) }
        pass(1_000)
        assertEquals(heldAndReleased.take(1), holds)
        touch { moveBy(Offset(300f, 0f)) }
        pass(1_000)
        assertEquals(heldAndReleased.take(1), holds)
        touch { up() }
        assertEquals(heldAndReleased, holds)
        assertEquals(emptyList(), presses)
    }

    private fun assertReleasedBy(leave: () -> Unit) {
        showPad()
        touch { down(center) }
        pass(1_000)
        assertEquals(heldAndReleased.take(1), holds)
        leave()
        rule.waitForIdle()
        assertEquals(heldAndReleased, holds)
        assertEquals(emptyList(), presses)
    }

    @Test
    fun `a cancelled touch releases a held OK`() = assertReleasedBy { touch { cancel() } }

    @Test
    fun `changing to the D-pad releases a held OK`() = assertReleasedBy { padMode = PadMode.ARROWS }

    @Test
    fun `leaving the screen releases a held OK`() = assertReleasedBy { isShown = false }

    @Test
    fun `leaving the screen stops the repeating`() {
        showPad()
        touch {
            down(center)
            moveBy(Offset(100f, 0f))
        }
        isShown = false
        rule.waitForIdle()
        pass(3_000)
        assertEquals(1, presses.size)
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
