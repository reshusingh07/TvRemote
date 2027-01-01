package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.app.Voice
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class RemoteTouchTest {
    @get:Rule
    val rule = createComposeRule()

    private data class Press(val code: Int, val isRepeat: Boolean = false)

    private val presses = mutableListOf<Press>()
    private var voiceTaps = 0
    private var tvListens = true
    private var isShown by mutableStateOf(true)
    private var padMode by mutableStateOf(PadMode.ARROWS)

    private val holds = mutableListOf<Pair<Int, Boolean>>()

    private fun showRemote(phase: Phase = Phase.CONNECTED, poweredOn: Boolean = true, features: Int = 623, voice: Voice = Voice.OFF) = rule.setContent {
        if (isShown) RemoteTheme {
            RemoteScreen(
                tvName = "TV",
                connection = ConnectionState(phase, AtvStatus(ready = phase == Phase.CONNECTED, poweredOn = poweredOn, features = features)),
                padMode = padMode,
                isPairing = false,
                voice = voice,
                actions = RemoteActions(
                    onVoice = { voiceTaps++ },
                    onKey = { code, isRepeat ->
                        if (tvListens) presses += Press(code, isRepeat)
                        tvListens
                    },
                    onHold = { code, isHeld -> holds.add(code to isHeld) },
                ),
            )
        }
    }

    private fun key(label: String): SemanticsNodeInteraction = rule.onNodeWithContentDescription(label)

    private fun SemanticsNodeInteraction.hold(millis: Long) {
        performTouchInput { down(center) }
        pass(millis)
    }

    private fun pass(millis: Long) {
        rule.mainClock.advanceTimeBy(millis)
        rule.waitForIdle()
    }

    private fun assertNoMorePresses() {
        val before = presses.toList()
        pass(2_000)
        assertEquals(before, presses)
    }

    private val keys = mapOf(
        "Power" to KeyEvent.KEYCODE_POWER,
        "Up" to KeyEvent.KEYCODE_DPAD_UP,
        "Down" to KeyEvent.KEYCODE_DPAD_DOWN,
        "Left" to KeyEvent.KEYCODE_DPAD_LEFT,
        "Right" to KeyEvent.KEYCODE_DPAD_RIGHT,
        "OK" to KeyEvent.KEYCODE_DPAD_CENTER,
        "Back" to KeyEvent.KEYCODE_BACK,
        "Home" to KeyEvent.KEYCODE_HOME,
        "Mute" to KeyEvent.KEYCODE_VOLUME_MUTE,
        "Volume down" to KeyEvent.KEYCODE_VOLUME_DOWN,
        "Volume up" to KeyEvent.KEYCODE_VOLUME_UP,
    )

    private fun tapEveryKey(keys: Map<String, Int> = this.keys) {
        keys.keys.forEach { label ->
            key(label).also { if (label != "Power") it.scrollThere() }.performClick()
        }
        rule.waitForIdle()
        assertEquals(keys.values.map { Press(it) }, presses)
    }

    @Test
    fun `every key sends its code once per tap`() {
        showRemote()
        tapEveryKey()
    }

    @Test
    fun `every key around the touchpad sends its code`() {
        padMode = PadMode.SWIPE
        showRemote()
        tapEveryKey(keys - listOf("Up", "Down", "Left", "Right", "OK"))
    }

    @Test
    fun `every key still tries to send while the TV is asleep`() {
        showRemote(poweredOn = false)
        tapEveryKey()
    }

    @Test
    fun `every key still tries to send while the TV does not answer`() {
        showRemote(Phase.UNREACHABLE)
        tapEveryKey()
    }

    @Test
    fun `the microphone asks for voice and sends no key`() {
        showRemote()
        key("Voice search").scrollThere().performClick()
        rule.waitForIdle()
        assertEquals(1, voiceTaps)
        assertEquals(emptyList(), presses)
    }

    @Test
    fun `every key works while the microphone is on`() {
        showRemote(voice = Voice.LISTENING)
        tapEveryKey()
        key("Voice search").scrollThere().performClick()
        rule.waitForIdle()
        assertEquals(1, voiceTaps)
    }

    @Test
    fun `a TV without voice gets no microphone key`() {
        showRemote(features = 615)
        key("Voice search").assertDoesNotExist()
        key("Home").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h731dp-port-xhdpi")
    fun `a second finger can swipe while the first holds a volume key`() {
        padMode = PadMode.SWIPE
        showRemote()
        val volume = key("Volume up").fetchSemanticsNode().boundsInRoot.center
        val pad = rule.onNodeWithContentDescription("Touchpad", substring = true).fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { down(0, volume) }
        pass(1_000)
        rule.onRoot().performTouchInput {
            down(1, pad)
            moveBy(1, Offset(200f, 0f))
            up(1)
        }
        pass(500)
        rule.onRoot().performTouchInput { up(0) }
        rule.waitForIdle()
        assertEquals(1, presses.count { it.code == KeyEvent.KEYCODE_DPAD_RIGHT })
        val swiped = presses.indexOfFirst { it.code == KeyEvent.KEYCODE_DPAD_RIGHT }
        assertTrue(presses.take(swiped).any { it.isRepeat } && presses.drop(swiped + 1).any { it.isRepeat }, "$presses")
        assertNoMorePresses()
    }

    @Test
    fun `ten quick taps are ten presses`() {
        showRemote()
        repeat(10) { key("Right").performClick() }
        rule.waitForIdle()
        assertEquals(List(10) { Press(KeyEvent.KEYCODE_DPAD_RIGHT) }, presses)
    }

    @Test
    fun `holding an arrow or volume repeats until the finger lifts`() {
        showRemote()
        assertRepeats("Up", "Down", "Left", "Right", "Volume up", "Volume down")
        padMode = PadMode.SWIPE
        rule.waitForIdle()
        assertRepeats("Volume up", "Volume down")
    }

    private fun assertRepeats(vararg labels: String) {
        for (label in labels) {
            presses.clear()
            key(label).hold(1_500)
            assertTrue(presses.size in 7..12, "$label was sent ${presses.size} times")
            assertEquals(listOf(false) + List(presses.size - 1) { true }, presses.map { it.isRepeat })
            key(label).performTouchInput { up() }
            assertNoMorePresses()
        }
    }

    @Test
    fun `holding any other key is one press, sent when the finger lifts`() {
        showRemote()
        for (label in listOf("Back", "Home", "Mute", "Power")) {
            presses.clear()
            key(label).hold(2_000)
            assertEquals(emptyList(), presses, label)
            key(label).performTouchInput { up() }
            rule.waitForIdle()
            assertEquals(1, presses.size, label)
        }
    }

    @Test
    fun `holding OK holds it on the TV until the finger lifts, and is no press`() {
        showRemote()
        key("OK").hold(1_500)
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_CENTER to true), holds)
        key("OK").performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_CENTER to true, KeyEvent.KEYCODE_DPAD_CENTER to false), holds)
        assertNoMorePresses()
        assertEquals(emptyList(), presses)
    }

    @Test
    fun `a held OK is released when the remote goes away`() {
        showRemote()
        key("OK").hold(1_500)
        isShown = false
        rule.waitForIdle()
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_CENTER to true, KeyEvent.KEYCODE_DPAD_CENTER to false), holds)
    }

    @Test
    @Config(qualifiers = "w360dp-h731dp-port-xhdpi")
    fun `a finger that slides up or down on a key still presses it`() {
        showRemote()
        for (label in listOf("Up", "OK", "Back", "Home", "Mute", "Volume up", "Power")) {
            for (way in listOf(-1, 1)) {
                presses.clear()
                key(label).performTouchInput {
                    down(center)
                    moveBy(Offset(0f, way * viewConfiguration.touchSlop * 1.1f))
                    up()
                }
                rule.waitForIdle()
                assertEquals(1, presses.size, "$label, $way")
            }
        }
    }

    @Test
    fun `a cancelled touch stops repeating`() {
        showRemote()
        key("Up").hold(900)
        assertTrue(presses.size > 1)
        key("Up").performTouchInput { cancel() }
        assertNoMorePresses()
    }

    @Test
    fun `nothing repeats after the finger slid off and lifted`() {
        showRemote()
        key("Up").hold(900)
        key("Up").performTouchInput { moveTo(Offset(-400f, -400f)) }
        pass(500)
        key("Up").performTouchInput { up() }
        assertNoMorePresses()
        assertTrue(presses.all { it.code == KeyEvent.KEYCODE_DPAD_UP })
    }

    @Test
    fun `leaving the screen stops a held key`() {
        showRemote()
        key("Up").hold(900)
        isShown = false
        rule.waitForIdle()
        assertNoMorePresses()
    }

    @Test
    fun `changing to the touchpad stops a held arrow`() {
        showRemote()
        key("Up").hold(900)
        padMode = PadMode.SWIPE
        rule.waitForIdle()
        assertNoMorePresses()
    }

    @Test
    fun `the whole ring around OK belongs to the arrows`() {
        showRemote()
        val ok = key("OK").fetchSemanticsNode().boundsInRoot
        val up = key("Up").fetchSemanticsNode().boundsInRoot
        val ring = (up.top - ok.center.y) * 0.8f
        val expected = mapOf(
            40.0 to KeyEvent.KEYCODE_DPAD_UP,
            50.0 to KeyEvent.KEYCODE_DPAD_RIGHT,
            130.0 to KeyEvent.KEYCODE_DPAD_RIGHT,
            140.0 to KeyEvent.KEYCODE_DPAD_DOWN,
            220.0 to KeyEvent.KEYCODE_DPAD_DOWN,
            230.0 to KeyEvent.KEYCODE_DPAD_LEFT,
            310.0 to KeyEvent.KEYCODE_DPAD_LEFT,
            320.0 to KeyEvent.KEYCODE_DPAD_UP,
        )
        for (clockwise in expected.keys) {
            val angle = Math.toRadians(clockwise)
            rule.onRoot().performTouchInput { click(ok.center + Offset(-ring * sin(angle).toFloat(), ring * cos(angle).toFloat())) }
        }
        rule.waitForIdle()
        assertEquals(expected.values.toList(), presses.map { it.code })
    }

    @Test
    fun `a press the TV did not get ends the repeating for good`() {
        showRemote()
        key("Up").hold(900)
        tvListens = false
        pass(500)
        tvListens = true
        assertNoMorePresses()
    }
}
