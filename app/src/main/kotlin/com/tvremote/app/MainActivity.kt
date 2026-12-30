package com.tvremote.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.PAIRING_CODE_LENGTH
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
import com.tvremote.androidtv.Volume

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<PocViewModel>()
    private val askForNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            PocScreen(
                state = state,
                onSearch = viewModel::searchForMore,
                onConnect = viewModel::connect,
                onForget = viewModel::forget,
                onPair = viewModel::pair,
                onDisconnect = viewModel::disconnect,
                onCode = viewModel::submitCode,
                onCancelCode = viewModel::cancelPairing,
                onKey = viewModel::key,
                onType = viewModel::type,
                onOpen = viewModel::open,
                onMeasure = viewModel::measureDelay,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        val allowed = Build.VERSION.SDK_INT < 37 ||
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
        if (allowed) viewModel.start() else askForNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) viewModel.stop()
    }
}

private val keys = listOf(
    "Up" to KeyEvent.KEYCODE_DPAD_UP,
    "Down" to KeyEvent.KEYCODE_DPAD_DOWN,
    "Left" to KeyEvent.KEYCODE_DPAD_LEFT,
    "Right" to KeyEvent.KEYCODE_DPAD_RIGHT,
    "OK" to KeyEvent.KEYCODE_DPAD_CENTER,
    "Back" to KeyEvent.KEYCODE_BACK,
    "Home" to KeyEvent.KEYCODE_HOME,
    "Vol+" to KeyEvent.KEYCODE_VOLUME_UP,
    "Vol-" to KeyEvent.KEYCODE_VOLUME_DOWN,
    "Mute" to KeyEvent.KEYCODE_VOLUME_MUTE,
    "Play" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
    "Power" to KeyEvent.KEYCODE_POWER,
)

private val runningPhases = setOf(Phase.CONNECTING, Phase.CONNECTED, Phase.RECONNECTING, Phase.UNREACHABLE)

@Composable
private fun statusText(state: PocState): String {
    val message = when (state.connection.phase) {
        Phase.IDLE -> if (state.saved.isEmpty() && state.nearby.isEmpty()) R.string.state_searching else R.string.state_choose_tv
        Phase.CONNECTING -> R.string.state_connecting
        Phase.CONNECTED -> if (state.connection.status.poweredOn == false) R.string.state_asleep else R.string.state_connected
        Phase.RECONNECTING -> R.string.state_reconnecting
        Phase.UNREACHABLE -> R.string.state_unreachable
        Phase.PAIR_AGAIN -> R.string.state_pair_again
        Phase.IDENTITY_CHANGED -> R.string.state_identity_changed
    }
    return stringResource(message, state.current?.name.orEmpty())
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PocScreen(
    state: PocState,
    onSearch: () -> Unit,
    onConnect: (SavedTv) -> Unit,
    onForget: (SavedTv) -> Unit,
    onPair: (DiscoveredTv) -> Unit,
    onDisconnect: () -> Unit,
    onCode: (String) -> Unit,
    onCancelCode: () -> Unit,
    onKey: (Int) -> Unit,
    onType: (String) -> Unit,
    onOpen: (String) -> Unit,
    onMeasure: () -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    MaterialTheme(colorScheme = darkColorScheme()) {
        if (state.awaitingCode) CodeDialog(state.wrongCode, onCode, onCancelCode)
        Surface(Modifier.fillMaxSize()) {
            // One scrolling list, so the keyboard or a small screen cannot hide the buttons for good.
            LazyColumn(
                Modifier.safeDrawingPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { Text(statusText(state)) }
                item { Text("${state.connection.status}", style = MaterialTheme.typography.bodySmall) }
                items(state.saved) { tv ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${tv.name} ${tv.host}")
                        if (tv.key == state.current?.key && state.connection.phase in runningPhases) {
                            Button(onDisconnect) { Text("Disconnect") }
                        } else {
                            Button({ onConnect(tv) }) { Text("Connect") }
                        }
                        Button({ onForget(tv) }) { Text(stringResource(R.string.action_forget)) }
                    }
                }
                items(state.nearby) { tv ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${tv.name} ${tv.host}")
                        Button({ onPair(tv) }) { Text("Pair") }
                    }
                }
                if (state.connection.phase == Phase.CONNECTED && !state.searchAsked) {
                    item { Button(onSearch) { Text(stringResource(R.string.action_search)) } }
                }
                item { OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), singleLine = true) }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button({ onType(input) }) { Text("Type on TV") }
                        Button({ onKey(KeyEvent.KEYCODE_DEL) }) { Text("Delete") }
                        Button({ onOpen(input) }) { Text("Open link") }
                        Button({ onOpen("https://www.youtube.com") }) { Text("YouTube") }
                        Button(onMeasure) { Text("Measure") }
                    }
                }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        keys.forEach { (label, code) -> Button({ onKey(code) }) { Text(label) } }
                    }
                }
                items(state.log) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

/** Sends by itself once the code is complete. */
@Composable
private fun CodeDialog(wrongCode: Boolean, onCode: (String) -> Unit, onCancel: () -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Enter the code on your TV") },
        text = {
            OutlinedTextField(
                value = code,
                onValueChange = { typed ->
                    val next = typed.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(PAIRING_CODE_LENGTH)
                    if (next != code && next.length == PAIRING_CODE_LENGTH) onCode(next)
                    code = next
                },
                modifier = Modifier.focusRequester(focus),
                singleLine = true,
                isError = wrongCode,
                supportingText = {
                    Text(if (wrongCode) "Wrong code. Check the TV and try again." else "6 characters: 0-9 and A-F")
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                ),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(onCancel) { Text("Cancel") } },
    )
}

@Preview
@Composable
private fun CodeDialogPreview() {
    MaterialTheme(colorScheme = darkColorScheme()) { CodeDialog(wrongCode = false, onCode = {}, onCancel = {}) }
}

@Preview
@Composable
private fun CodeDialogWrongCodePreview() {
    MaterialTheme(colorScheme = darkColorScheme()) { CodeDialog(wrongCode = true, onCode = {}, onCancel = {}) }
}

private val previewTv = SavedTv("3f2a", "Living Room TV", "192.168.1.20")

@Composable
private fun PocScreenPreview(connection: ConnectionState) {
    PocScreen(
        state = PocState(
            saved = listOf(previewTv),
            nearby = listOf(DiscoveredTv("Bedroom TV", "192.168.1.21", null)),
            current = previewTv,
            connection = connection,
            log = listOf("Connected in 240 ms", "Paired with Living Room TV"),
        ),
        onSearch = {}, onConnect = {}, onForget = {}, onPair = {}, onDisconnect = {}, onCode = {}, onCancelCode = {},
        onKey = {}, onType = {}, onOpen = {}, onMeasure = {},
    )
}

@Preview
@Composable
private fun PocScreenConnectedPreview() {
    val status = AtvStatus(ready = true, model = "R3G", poweredOn = true, volume = Volume(12, 100, false))
    PocScreenPreview(ConnectionState(Phase.CONNECTED, status))
}

@Preview
@Composable
private fun PocScreenUnreachablePreview() = PocScreenPreview(ConnectionState(Phase.UNREACHABLE))

@Preview
@Composable
private fun PocScreenIdentityChangedPreview() = PocScreenPreview(ConnectionState(Phase.IDENTITY_CHANGED))
