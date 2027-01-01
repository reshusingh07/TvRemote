package com.tvremote.app.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class EnterCodeTest {
    @get:Rule
    val rule = createComposeRule()

    private val codes = mutableListOf<String>()
    private val typed = TextFieldState()
    private var cancels = 0
    private var requests = 0
    private var isExpired by mutableStateOf(false)
    private var wrongCodes by mutableStateOf(0)
    private val field get() = rule.onNodeWithContentDescription("Pairing code")

    private fun showScreen() = rule.setContent {
        RemoteTheme { EnterCodeScreen("TV", wrongCodes, isExpired, onCode = { codes += it }, onNewCode = { requests++ }, onCancel = { cancels++ }, typed) }
    }

    @Test
    fun `the code is sent once, as soon as it is complete`() {
        showScreen()
        field.assertIsFocused()
        field.performTextInput("89c")
        field.performTextInput("x85")
        rule.waitForIdle()
        assertEquals(emptyList(), codes)

        field.performTextInput("37")
        rule.waitForIdle()
        assertEquals(listOf("89C853"), codes)
        assertEquals("89C853", typed.text.toString())
    }

    @Test
    fun `a wrong code stays for correcting and is only sent again after a change`() {
        showScreen()
        field.performTextInput("89C853")
        rule.waitForIdle()
        wrongCodes = 1
        rule.onNodeWithText("That code doesn’t match. Try again.").assertExists()
        assertEquals("89C853", typed.text.toString())
        assertEquals(1, codes.size)

        field.performTextReplacement("89C85")
        rule.waitForIdle()
        field.performTextInput("4")
        rule.waitForIdle()
        assertEquals(listOf("89C853", "89C854"), codes)
    }

    @Test
    fun `the message follows the code from typing to checking to wrong and back`() {
        showScreen()
        rule.onNodeWithText("Pair once. Then it connects by itself.").assertExists()
        field.performTextInput("89C853")
        rule.onNodeWithText("Checking…").assertExists()
        wrongCodes = 1
        rule.onNodeWithText("That code doesn’t match. Try again.").assertExists()
        field.performTextReplacement("89C85")
        rule.onNodeWithText("That code doesn’t match. Try again.").assertDoesNotExist()

        field.performTextInput("4")
        rule.onNodeWithText("Checking…").assertExists()
        wrongCodes = 2
        rule.onNodeWithText("That code doesn’t match. Try again.").assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h300dp-port-hdpi")
    fun `an expired code makes room for asking for a new one`() {
        showScreen()
        field.performTextInput("89C")
        isExpired = true
        rule.onNodeWithText("This code has expired.").assertIsDisplayed()
        field.assertDoesNotExist()
        rule.onNodeWithText("Get a new code").assertIsDisplayed().performClick()
        assertEquals(1, requests)

        isExpired = false
        field.assertIsFocused()
        assertEquals("", typed.text.toString())
        assertEquals(emptyList(), codes)
    }

    @Test
    @Config(qualifiers = "w320dp-h300dp-port-hdpi")
    fun `the code, its message and the way back stay visible above the keyboard of a small phone`() {
        showScreen()
        field.assertIsDisplayed()
        rule.onNodeWithText("Pair once. Then it connects by itself.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Go back").assertIsDisplayed().performClick()
        assertEquals(1, cancels)
    }
}
