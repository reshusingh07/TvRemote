package com.tvremote.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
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
    fun `each TV row acts on its own TV`() {
        show {
            TvsSheet(
                tvs = listOf(living, bedroom),
                nearby = emptyList(),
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
    fun `the list says which other TV is around, and never mixes up two with the same name`() {
        val (left, right) = listOf(SavedTv("l", "R3G", "10.0.0.3"), SavedTv("r", "R3G", "10.0.0.4"))
        var nearby by mutableStateOf(emptyList<DiscoveredTv>())
        show { TvsSheet(listOf(living.copy(name = "Den"), bedroom, left, right), nearby, "a", ConnectionState(Phase.CONNECTED), {}, {}, {}, {}, {}) }
        rule.onNodeWithText("Tap to connect").assertExists()
        rule.onNodeWithText("10.0.0.3").assertExists()

        nearby = listOf(DiscoveredTv("Bedroom", "10.0.0.9", null), DiscoveredTv("R3G", right.host, null))
        rule.onNodeWithText("On your Wi-Fi").assertExists()
        rule.onNodeWithText("10.0.0.3").assertExists()
        rule.onNodeWithText("On your Wi-Fi, 10.0.0.4").assertExists()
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
