package com.tvremote.app.ui

import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.tvremote.app.RemoteState
import com.tvremote.app.RemoteViewModel
import com.tvremote.app.Saved
import com.tvremote.app.Voice
import com.tvremote.core.AtvStatus
import com.tvremote.core.ConnectionState
import com.tvremote.core.DiscoveredTv
import com.tvremote.core.Phase
import com.tvremote.core.SavedTv
import com.tvremote.core.TextBox
import com.tvremote.core.TvType
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
class RemoteAppTest {
    @get:Rule
    val rule = createComposeRule()

    private val tv = SavedTv("a", "Living Room", "10.0.0.1")
    private val nearby = DiscoveredTv("Bedroom", "10.0.0.2", network = null)
    private val noTvs = RemoteState(saved = Saved())
    private val paired = RemoteState(
        saved = Saved(listOf(tv)),
        currentKey = tv.key,
        connection = ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, poweredOn = true)),
    )

    private val withVoice = paired.copy(connection = ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, poweredOn = true, features = 623)))

    private var state by mutableStateOf(noTvs)
    private var asked = 0
    private var settingsOpened = 0
    private var isMicAllowed = false
    private val permissions = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, isMicAllowed)
            }
        }
    }
    private val viewModel by lazy { RemoteViewModel(ApplicationProvider.getApplicationContext<Application>()) }

    private fun showApp(first: RemoteState, isAllowed: Boolean = true, isDenied: Boolean = false) {
        state = first
        rule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides permissions) {
                RemoteApp(state, viewModel, isAllowed, isDenied, onAskPermission = { asked++ }, onOpenSettings = { settingsOpened++ })
            }
        }
    }

    private fun assertShows(text: String) = rule.onNodeWithText(text).assertExists()

    private fun tapIcon(label: String) {
        rule.onNodeWithContentDescription(label).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun `each state shows its screen`() {
        showApp(noTvs)
        assertShows("Connect your TV")
        state = noTvs.copy(nearby = listOf(nearby))
        assertShows("Bedroom")
        state = state.copy(pairingWith = nearby)
        assertShows("Asking it to show a code…")
        state = state.copy(awaitingCode = true)
        assertShows("Type the 6 characters shown on Bedroom.")
        state = paired
        assertShows("Living Room")
        rule.onNode(hasStateDescription("Connected")).assertExists()
    }

    @Test
    fun `an Android TV has mute and voice, an Apple TV play and pause instead`() {
        fun assertKeys(present: List<String>, missing: List<String>) {
            present.forEach { rule.onNodeWithContentDescription(it).assertExists() }
            missing.forEach { rule.onNodeWithContentDescription(it).assertDoesNotExist() }
        }
        val shared = listOf("Power", "Back", "Home", "Volume down", "Volume up")
        showApp(withVoice)
        assertKeys(shared + "Mute" + "Voice search", listOf("Play or pause"))
        val apple = tv.copy(type = TvType.APPLE_TV)
        for (phase in listOf(Phase.CONNECTED, Phase.CONNECTING)) {
            state = withVoice.copy(saved = Saved(listOf(apple)), connection = ConnectionState(phase, AtvStatus(ready = true)))
            assertKeys(shared + "Play or pause", listOf("Mute", "Voice search"))
        }
    }

    @Test
    fun `a Fire TV has a menu key, and volume unless it said no`() {
        val fire = tv.copy(type = TvType.FIRE_TV)
        fun show(hasVolume: Boolean) {
            state = withVoice.copy(
                saved = Saved(listOf(fire)),
                connection = ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, hasVolume = hasVolume)),
            )
        }
        showApp(withVoice)
        rule.onNodeWithContentDescription("Menu").assertDoesNotExist()
        show(hasVolume = true)
        for (key in listOf("Power", "Back", "Home", "Menu", "Play or pause", "Volume down", "Volume up")) rule.onNodeWithContentDescription(key).assertExists()
        for (key in listOf("Mute", "Voice search")) rule.onNodeWithContentDescription(key).assertDoesNotExist()
        show(hasVolume = false)
        for (key in listOf("Volume down", "Volume up")) rule.onNodeWithContentDescription(key).assertDoesNotExist()
        rule.onNodeWithContentDescription("Play or pause").assertExists()
    }

    @Test
    fun `of two TVs with the same name only the Apple TV is named as one`() {
        val apple = nearby.copy(host = "10.0.0.3", type = TvType.APPLE_TV, port = 49153)
        showApp(noTvs.copy(nearby = listOf(nearby, apple)))
        assertShows("10.0.0.2")
        assertShows("Apple TV · 10.0.0.3")
        state = state.copy(pairingWith = apple, awaitingCode = true)
        assertShows("Type the 4 digits shown on Bedroom.")
        state = noTvs.copy(nearby = listOf(nearby, apple), failedPairing = TvType.APPLE_TV)
        rule.onNodeWithText("AirPlay and HomeKit", substring = true).assertExists()
        val fire = nearby.copy(host = "10.0.0.4", type = TvType.FIRE_TV)
        state = noTvs.copy(nearby = listOf(fire), failedPairing = TvType.FIRE_TV)
        assertShows("Fire TV · Tap to connect")
        rule.onNodeWithText("Vega OS aren’t supported", substring = true).assertExists()
    }

    @Test
    fun `the remote says what is wrong and what to do`() {
        showApp(paired)
        for ((connection, text) in listOf(
            ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, poweredOn = false)) to "Asleep",
            ConnectionState(Phase.CONNECTING) to "Connecting…",
            ConnectionState(Phase.RECONNECTING) to "Reconnecting…",
            ConnectionState(Phase.UNREACHABLE) to "No answer",
            ConnectionState(Phase.PAIR_AGAIN) to "Pair with Living Room again",
            ConnectionState(Phase.IDENTITY_CHANGED) to "Is this still your TV?",
        )) {
            state = paired.copy(connection = connection)
            assertShows(text)
        }
        assertShows("Pair again")
        rule.onNodeWithContentDescription("Up").assertDoesNotExist()
    }

    @Test
    fun `welcome asks for the permission`() {
        showApp(noTvs, isAllowed = false)
        rule.onNodeWithText("Find my TV").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, asked)
    }

    @Test
    fun `there is only a way back when there is a remote to go back to`() {
        showApp(noTvs)
        rule.onNodeWithContentDescription("Go back").assertDoesNotExist()
        state = paired.copy(isChoosingTv = true)
        rule.onNodeWithContentDescription("Go back").assertExists()
    }

    @Test
    fun `TVs with the same name are told apart by their address`() {
        showApp(noTvs.copy(isChoosingTv = true, nearby = listOf(nearby, nearby.copy(name = "R3G", host = "10.0.0.3"))))
        rule.onNodeWithText("10.0.0.2").assertDoesNotExist()
        state = state.copy(nearby = listOf(nearby, nearby.copy(host = "10.0.0.3")))
        assertShows("10.0.0.2")
        assertShows("10.0.0.3")
    }

    @Test
    fun `a paired TV shows its own name and that it is paired`() {
        val bedroom = SavedTv("b", nearby.name, nearby.host, label = "Kids")
        showApp(noTvs.copy(saved = Saved(listOf(tv, bedroom)), isChoosingTv = true, nearby = listOf(nearby, nearby.copy(host = "10.0.0.3"))))
        assertShows("Kids")
        assertShows("Paired. Tap to connect")
        assertShows("10.0.0.3")
    }

    @Test
    fun `a TV shows its address as long as another one has the same name`() {
        val twin = tv.copy(key = "b", host = "10.0.0.2")
        showApp(paired)
        rule.onNodeWithText(tv.host).assertDoesNotExist()
        state = paired.copy(saved = Saved(listOf(tv, twin)), currentKey = twin.key)
        assertShows(twin.host)
        state = state.copy(saved = Saved(listOf(tv, twin.copy(label = "Left TV"))))
        assertShows("Left TV")
        rule.onNodeWithText(twin.host).assertDoesNotExist()
    }

    @Test
    fun `the search runs while the list of TVs is open`() {
        showApp(paired)
        rule.onNodeWithText("Living Room").performClick()
        rule.waitForIdle()
        assertEquals(true, viewModel.state.value.isListOpen)
        state = noTvs
        rule.waitForIdle()
        assertEquals(false, viewModel.state.value.isListOpen)
    }

    @Test
    fun `after a refusal only Settings can help`() {
        showApp(noTvs, isAllowed = false, isDenied = true)
        assertShows("Open Settings")
        rule.onNodeWithText("Find my TV").assertDoesNotExist()
    }

    @Test
    fun `the address can be typed after a long search without results`() {
        showApp(noTvs.copy(isChoosingTv = true))
        assertShows("Connect your TV")
        rule.onNodeWithText("IP address").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(9_000)
        rule.waitForIdle()
        assertShows("IP address")
        assertShows("No TV found yet")
    }

    @Test
    fun `the address can also be typed when only another TV is found`() {
        showApp(noTvs.copy(isChoosingTv = true, nearby = listOf(nearby)))
        rule.onNodeWithText("IP address").assertDoesNotExist()
        rule.onNodeWithText("My TV isn’t here").performScrollTo().performClick()
        assertShows("IP address")
        assertShows("Bedroom")
    }

    @Test
    fun `the identity warning leads to the other TVs`() {
        showApp(paired.copy(connection = ConnectionState(Phase.IDENTITY_CHANGED)))
        rule.onNodeWithText("Choose another TV").performClick()
        assertShows("Select a device")
    }

    @Test
    fun `the keyboard opens and closes with the text box on the TV`() {
        fun box(text: String, label: String = "Search") =
            paired.copy(connection = ConnectionState(Phase.CONNECTED, AtvStatus(ready = true, poweredOn = true, textBox = TextBox(1, label, text))))
        showApp(paired)
        rule.onNodeWithText("Open keyboard").assertDoesNotExist()
        state = box("lofi")
        assertShows("lofi")
        rule.onNodeWithText("Switch to navigation").performClick()
        state = box("lofi girl")
        rule.onNodeWithText("lofi girl").assertDoesNotExist()
        rule.onNodeWithContentDescription("Home").assertExists()
        rule.onNodeWithText("Open keyboard").performClick()
        assertShows("lofi girl")
        rule.onNodeWithText("Switch to navigation").performClick()
        state = box("me@example.com", label = "Email")
        assertShows("me@example.com")
        state = paired
        rule.onNodeWithText("Switch to navigation").assertDoesNotExist()
        rule.onNodeWithContentDescription("Home").assertExists()
    }

    @Test
    fun `a refused microphone leads to Settings`() {
        showApp(withVoice)
        tapIcon("Voice search")
        assertShows("Allow the microphone")
        rule.onNodeWithText("Open Settings").performClick()
        rule.waitForIdle()
        assertEquals(1, settingsOpened)
        rule.onNodeWithText("Allow the microphone").assertDoesNotExist()
        assertEquals(Voice.OFF, viewModel.state.value.voice)
    }

    @Test
    fun `an allowed microphone starts voice and a failure is told`() {
        isMicAllowed = true
        showApp(withVoice)
        tapIcon("Voice search")
        // The view model of this test is not connected.
        assertEquals(Voice.FAILED, viewModel.state.value.voice)
        state = withVoice.copy(voice = Voice.FAILED)
        rule.waitForIdle()
        assertEquals("Voice search didn’t start. Try again.", ShadowToast.getTextOfLatestToast())
        assertEquals(Voice.OFF, viewModel.state.value.voice)
    }

    @Test
    fun `the lit microphone stays in sight when a text box opens`() {
        val status = withVoice.connection.status.copy(textBox = TextBox(1, "Search", "lofi"))
        showApp(withVoice.copy(connection = ConnectionState(Phase.CONNECTED, status), voice = Voice.LISTENING))
        for ((voice, description) in listOf(Voice.LISTENING to "Listening…", Voice.PROCESSING to "Processing…", Voice.DONE to "Done", Voice.STARTING to "Starting…")) {
            state = state.copy(voice = voice)
            rule.onNode(hasStateDescription(description)).assertExists()
        }
        state = state.copy(voice = Voice.OFF)
        assertShows("lofi")
    }

    @Test
    fun `the name opens the list of TVs, and leaving the remote closes it`() {
        showApp(paired)
        rule.onNodeWithText("Living Room").performClick()
        assertShows("Select a device")
        state = noTvs
        rule.waitForIdle()
        state = paired
        rule.onNodeWithText("Select a device").assertDoesNotExist()
        rule.onNodeWithText("Living Room").performClick()
        assertShows("Select a device")
        assertShows("Add a TV")
    }

    @Test
    fun `the menu also leads to the other TVs`() {
        showApp(paired)
        tapIcon("More options")
        rule.onNodeWithText("Select device").performClick()
        assertShows("Select a device")
        assertShows("Add a TV")
    }

    @Test
    fun `choosing the TV in use only closes its panel`() {
        showApp(paired)
        rule.onNodeWithText("Living Room").performClick()
        assertShows("Select a device")
        rule.onAllNodesWithText("Living Room").onLast().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Select a device").assertDoesNotExist()
        rule.onNode(hasStateDescription("Connected")).assertExists()
    }
}
