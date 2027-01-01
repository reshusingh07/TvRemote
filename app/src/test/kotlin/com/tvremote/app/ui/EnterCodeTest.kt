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
import com.tvremote.core.TvType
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
    private var wrongCodes by mutableStateOf(0)
    private val field get() = rule.onNodeWithContentDescription("Pairing code")

    private fun showScreen(type: TvType = TvType.ANDROID_TV) = rule.setContent {
        RemoteTheme { EnterCodeScreen("TV", wrongCodes, onCode = { codes += it }, onCancel = { cancels++ }, typed, type) }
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
    fun `an Apple TV has a code of 4 digits, and after a wrong one the field is empty for the new code`() {
        showScreen(TvType.APPLE_TV)
        rule.onNodeWithText("Type the 4 digits shown on TV.").assertExists()
        field.performTextInput("a04b2")
        rule.waitForIdle()
        assertEquals(emptyList(), codes)
        field.performTextInput("7")
        rule.onNodeWithText("Checking…").assertExists()

        wrongCodes = 1
        rule.onNodeWithText("That code doesn’t match. Type the new code on the TV.").assertExists()
        assertEquals("", typed.text.toString())
        field.performTextInput("1")
        rule.onNodeWithText("That code doesn’t match. Type the new code on the TV.").assertDoesNotExist()
        field.performTextInput("111")
        rule.waitForIdle()
        assertEquals(listOf("0427", "1111"), codes)
    }

    @Test
    fun `only the kinds of TV that need it get help for a missing code`() {
        showScreen()
        rule.onNodeWithText("No code on the TV?", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a Fire TV has a code of 4 digits, and a wrong one can be corrected`() {
        showScreen(TvType.FIRE_TV)
        rule.onNodeWithText("Type the 4 digits shown on TV.").assertExists()
        rule.onNodeWithText("Vega OS aren’t supported", substring = true).assertExists()
        field.performTextInput("a04b27")
        rule.waitForIdle()
        assertEquals(listOf("0427"), codes)
        wrongCodes = 1
        rule.onNodeWithText("That code doesn’t match. Try again.").assertExists()
        assertEquals("0427", typed.text.toString())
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
