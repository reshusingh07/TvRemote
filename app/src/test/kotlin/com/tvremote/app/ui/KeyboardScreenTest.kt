package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.tvremote.core.AtvStatus
import com.tvremote.core.ConnectionState
import com.tvremote.core.Phase
import com.tvremote.core.TextBox
import com.tvremote.core.TvType
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class KeyboardScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val sent = mutableListOf<String>()
    private var tvListens = true
    private var isNavigating = false
    private var box by mutableStateOf(TextBox(counter = 1, label = "Search", text = ""))

    private val field get() = rule.onNode(hasSetTextAction())

    private fun show(firstText: String = "", type: TvType = TvType.ANDROID_TV) {
        box = box.copy(text = firstText)
        rule.setContent {
            RemoteTheme {
                KeyboardScreen(
                    tvName = "TV",
                    connection = ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, poweredOn = true, textBox = box)),
                    padMode = PadMode.SWIPE,
                    actions = RemoteActions(),
                    box = box,
                    onType = { send(it) },
                    onKey = { send(if (it == KeyEvent.KEYCODE_DEL) "<" else "key $it") },
                    onNavigate = { isNavigating = true },
                    type = type,
                )
            }
        }
        rule.waitForIdle()
    }

    private fun send(what: String): Boolean {
        if (tvListens) sent += what
        return tvListens
    }

    private fun tvReports(text: String) {
        box = box.copy(counter = box.counter + 1, text = text)
        rule.waitForIdle()
    }

    private fun assertSent(vararg expected: String) {
        rule.waitForIdle()
        assertEquals(expected.toList(), sent)
        sent.clear()
    }

    private fun assertText(expected: String) = field.assertTextEquals(expected, includeEditableText = true)

    private fun waitForReport() {
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    @Test
    fun `the keyboard opens for an empty box and leads back to the remote`() {
        show()
        field.assertIsFocused()
        rule.onNodeWithText("Start typing on your phone to see it on TV").assertExists()
        rule.onNodeWithText("Switch to navigation").performClick()
        assertEquals(true, isNavigating)
    }

    @Test
    fun `each letter is sent as it is typed, after what is already there`() {
        show("clock")
        assertText("clock")
        field.performTextInput("s")
        assertSent("s")
        tvReports("clocks")
        field.performTextInput("!")
        assertSent("!")
        tvReports("clocks!")
        assertSent()
        assertText("clocks!")
    }

    @Test
    fun `a correction waits until the TV has deleted the old letters`() {
        show("teh")
        field.performTextReplacement("the")
        assertSent("<", "<")
        tvReports("te")
        assertSent()
        tvReports("t")
        assertSent("he")
        tvReports("the")
        assertSent()
        assertText("the")
    }

    @Test
    fun `an Apple TV gets the whole text each time, also for corrections`() {
        show("teh", TvType.APPLE_TV)
        field.performTextReplacement("the")
        assertSent("the")
        tvReports("the")
        field.performTextReplacement("")
        assertSent("")
        tvReports("")
        assertSent()
    }

    @Test
    fun `on an Apple TV the phone's Go key sends the last letters, then leads back to the remote`() {
        show(type = TvType.APPLE_TV)
        field.performTextInput("lofi")
        field.performImeAction()
        assertSent("lofi")
        assertEquals(false, isNavigating)
        tvReports("lofi")
        assertSent()
        assertEquals(true, isNavigating)
    }

    @Test
    fun `a Fire TV gets the whole text each time, and then the Go key`() {
        show("teh", TvType.FIRE_TV)
        field.performTextReplacement("the")
        assertSent("the")
        tvReports("the")
        field.performImeAction()
        assertSent("key ${KeyEvent.KEYCODE_ENTER}")
        assertEquals(false, isNavigating)
    }

    @Test
    fun `letters typed while the TV is busy follow together`() {
        show()
        field.performTextInput("l")
        assertSent("l")
        field.performTextInput("o")
        field.performTextInput("fi")
        assertSent()
        tvReports("l")
        assertSent("ofi")
    }

    @Test
    fun `a TV app that reports nothing still gets everything once`() {
        show()
        field.performTextInput("a")
        assertSent("a")
        waitForReport()
        field.performTextInput("b")
        assertSent("b")
        waitForReport()
        field.performTextReplacement("a")
        assertSent("<")
        waitForReport()
        assertSent()
        assertText("a")
    }

    @Test
    fun `a TV app that changes the text wins`() {
        show()
        field.performTextInput("1234")
        assertSent("1234")
        tvReports("12 34")
        waitForReport()
        assertSent()
        assertText("12 34")
    }

    @Test
    fun `text that changes on the TV also changes here`() {
        show("clo")
        tvReports("clock radio")
        assertText("clock radio")
        assertSent()
    }

    @Test
    fun `text the TV did not get is taken back`() {
        show("clock")
        tvListens = false
        field.performTextInput("s")
        rule.waitForIdle()
        assertText("clock")
        tvListens = true
        field.performTextInput("x")
        assertSent("x")
    }

    @Test
    fun `enter comes after the text`() {
        show()
        field.performTextInput("lofi")
        field.performImeAction()
        assertSent("lofi")
        tvReports("lofi")
        assertSent("key ${KeyEvent.KEYCODE_ENTER}")
        waitForReport()
        assertSent()
    }

    @Test
    fun `clearing a long text happens in parts, and an emoji is one letter`() {
        show("a".repeat(39) + "🎵")
        field.performTextReplacement("")
        assertSent(*Array(32) { "<" })
        tvReports("a".repeat(8))
        assertSent(*Array(8) { "<" })
        tvReports("")
        assertSent()
        rule.onNodeWithText("Start typing on your phone to see it on TV").assertExists()
    }
}
