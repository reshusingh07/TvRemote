package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
import com.tvremote.app.Shortcut
import com.tvremote.app.readyShortcuts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SheetsTest {
    @get:Rule
    val rule = createComposeRule()

    private val events = mutableListOf<String>()
    private val living = SavedTv("a", "R3G", "10.0.0.1", label = "Living Room")
    private val bedroom = SavedTv("b", "Bedroom", "10.0.0.2")

    private fun show(content: @Composable () -> Unit) = rule.setContent { RemoteTheme(content) }

    private fun tap(text: String) {
        rule.onNodeWithText(text).performClick()
        rule.waitForIdle()
    }

    private fun tapIcon(label: String) {
        rule.onNodeWithContentDescription(label).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun `text stays until the TV got it, for the button and for the keyboard`() {
        var tvListens = false
        show {
            KeyboardSheet(
                onSend = {
                    events += it
                    tvListens
                },
                onKey = { _, _ -> true },
            )
        }
        rule.onNodeWithText("Send").assertIsNotEnabled()
        rule.onNodeWithText("Text").performTextInput("lofi")
        tap("Send")
        rule.onNodeWithText("lofi").assertExists()

        tvListens = true
        rule.onNodeWithText("lofi").performImeAction()
        rule.waitForIdle()
        rule.onNodeWithText("lofi").assertDoesNotExist()
        assertEquals(listOf("lofi", "lofi"), events)
    }

    @Test
    fun `delete removes a letter on the TV`() {
        val codes = mutableListOf<Int>()
        show { KeyboardSheet(onSend = { true }, onKey = { code, _ -> codes.add(code) }) }
        tap("Delete on TV")
        assertEquals(listOf(KeyEvent.KEYCODE_DEL), codes)
    }

    @Test
    fun `each TV row acts on its own TV`() {
        show {
            TvsSheet(
                tvs = listOf(living, bedroom),
                currentKey = living.key,
                connection = ConnectionState(Phase.CONNECTED),
                onChoose = { events += "choose ${it.key}" },
                onDisconnect = { events += "disconnect" },
                onRename = { events += "rename ${it.key}" },
                onForget = { events += "forget ${it.key}" },
                onAdd = { events += "add" },
            )
        }
        rule.onNodeWithText("Connected").assertExists()
        tap("Bedroom")
        tapIcon("Options for Living Room")
        tap("Rename")
        tapIcon("Options for Bedroom")
        rule.onNodeWithText("Disconnect").assertDoesNotExist()
        tap("Forget")
        tapIcon("Options for Living Room")
        tap("Disconnect")
        val smallest = with(rule.density) { 47.9.dp.toPx() }
        rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { assertTrue(it.touchBoundsInRoot.height >= smallest, "${it.config}") }
        tap("Add a TV")
        assertEquals(listOf("choose b", "rename a", "forget b", "disconnect", "add"), events)
    }

    @Test
    fun `shortcuts can be moved, removed and added`() {
        val (youTube, netflix, prime) = readyShortcuts
        var shortcuts by mutableStateOf(listOf(youTube, netflix, prime))
        show { ShortcutsSheet(shortcuts, onEdit = { shortcuts = it(shortcuts) }) }

        rule.onNodeWithContentDescription("Move YouTube up").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Move Prime Video down").assertIsNotEnabled()
        tapIcon("Move YouTube down")
        assertEquals(listOf(netflix, youTube, prime), shortcuts)
        tapIcon("Move Prime Video up")
        assertEquals(listOf(netflix, prime, youTube), shortcuts)
        tapIcon("Remove Netflix")
        assertEquals(listOf(prime, youTube), shortcuts)
        rule.onNodeWithText("Spotify").performScrollTo()
        tap("Spotify")
        assertEquals(listOf("Prime Video", "YouTube", "Spotify"), shortcuts.map { it.name })
    }

    @Test
    fun `an own link needs a name and a link, and is completed`() {
        var shortcuts by mutableStateOf(emptyList<Shortcut>())
        show { ShortcutsSheet(shortcuts, onEdit = { shortcuts = it(shortcuts) }) }

        rule.onNodeWithText("Name").performScrollTo().performTextInput("Arte")
        rule.onNodeWithText("Add").assertIsNotEnabled()
        rule.onNodeWithText("Link").performScrollTo().performTextInput("arte.tv")
        rule.onNodeWithText("Add").performScrollTo().assertIsEnabled()
        tap("Add")
        assertEquals(listOf(Shortcut("Arte", "https://arte.tv")), shortcuts)
        rule.onNodeWithText("arte.tv").assertDoesNotExist()
    }

    @Test
    fun `forgetting asks first`() {
        show { ForgetDialog(living, onForget = { events += "forget" }, onDismiss = { events += "cancel" }) }
        rule.onNodeWithText("Forget Living Room?").assertExists()
        tap("Cancel")
        tap("Forget")
        assertEquals(listOf("cancel", "forget"), events)
    }
}
