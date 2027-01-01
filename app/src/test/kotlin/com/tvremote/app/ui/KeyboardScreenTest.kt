package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.TextBox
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

    private fun show(firstText: String = "") {
        box = box.copy(text = firstText)
        rule.setContent { Screen() }
        rule.waitForIdle()
    }

    @Composable
    private fun Screen() = RemoteTheme {
        KeyboardScreen(
            tvName = "TV",
            connection = ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, poweredOn = true, textBox = box)),
            padMode = PadMode.SWIPE,
            actions = RemoteActions(),
            box = box,
            onType = { send(it) },
            onKey = { send(if (it == KeyEvent.KEYCODE_DEL) "<" else "key $it") },
            onNavigate = { isNavigating = true },
        )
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

    private fun waitForReport(millis: Long = 600) {
        rule.mainClock.advanceTimeBy(millis)
        rule.waitForIdle()
    }

    private fun tvMovesTo(field: Int, label: String, text: String = "") {
        box = TextBox(box.counter + 1, label, text, field)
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
    fun `a late report of older text does not repeat or remove letters`() {
        show()
        field.performTextInput("l")
        assertSent("l")
        field.performTextInput("ofi")
        waitForReport()
        assertSent("ofi")
        tvReports("l")
        waitForReport()
        assertSent()
        assertText("lofi")
        tvReports("lofi")
        field.performTextInput("!")
        assertSent("!")
        assertText("lofi!")
    }

    @Test
    fun `a TV that reports gets more time than one that never did`() {
        show()
        field.performTextInput("l")
        tvReports("l")
        assertSent("l")
        field.performTextInput("o")
        assertSent("o")
        field.performTextInput("fi")
        waitForReport(1_500)
        assertSent()
        tvReports("lo")
        assertSent("fi")
    }

    @Test
    fun `a TV that stops reporting does not block typing`() {
        show()
        field.performTextInput("l")
        tvReports("l")
        assertSent("l")
        field.performTextInput("o")
        assertSent("o")
        field.performTextInput("fi")
        waitForReport(2_100)
        assertSent("fi")
    }

    @Test
    fun `waiting letters are not typed into the next field`() {
        show()
        field.performTextInput("m")
        assertSent("m")
        field.performTextInput("e@x")
        tvMovesTo(field = 2, label = "Search")
        waitForReport(3_000)
        assertSent()
        field.assertIsFocused()
        field.performTextInput("secret")
        assertSent("secret")
        assertText("secret")
    }

    @Test
    fun `another label alone is also another field`() {
        show()
        field.performTextInput("m")
        assertSent("m")
        field.performTextInput("e@x")
        tvMovesTo(field = 0, label = "Password")
        waitForReport(3_000)
        assertSent()
    }

    @Test
    fun `old text does not come back after the phone closed the app meanwhile`() {
        val restoration = StateRestorationTester(rule)
        box = box.copy(text = "old search")
        restoration.setContent {
            Screen()
            DisposableEffect(Unit) { onDispose { box = TextBox(counter = 9, label = "Search", text = "new") } }
        }
        rule.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        waitForReport(3_000)
        assertText("new")
        assertSent()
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
