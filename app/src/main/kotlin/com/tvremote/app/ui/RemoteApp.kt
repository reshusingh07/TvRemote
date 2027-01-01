package com.tvremote.app.ui

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tvremote.androidtv.Phase
import com.tvremote.app.R
import com.tvremote.app.RemoteState
import com.tvremote.app.RemoteViewModel
import com.tvremote.app.Saved
import com.tvremote.app.Screen
import com.tvremote.app.Voice
import com.tvremote.app.hasTwin
import com.tvremote.app.screenFor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val LONG_SEARCH_MILLIS = 8_000L

@Composable
internal fun RemoteApp(
    state: RemoteState,
    viewModel: RemoteViewModel,
    isAllowed: Boolean,
    isDenied: Boolean,
    onAskPermission: () -> Unit,
    onOpenSettings: () -> Unit,
) = RemoteTheme {
    when (screenFor(state, isAllowed)) {
        null -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
        Screen.WELCOME -> WelcomeScreen(
            isDenied = isDenied,
            onFindTv = onAskPermission,
            onOpenSettings = onOpenSettings,
        )
        Screen.PHONE_KEY -> PhoneKeyScreen(onRetry = viewModel::retryPhoneKey, onReplace = viewModel::replacePhoneKey)
        Screen.CHOOSE_TV -> {
            val hasRemote = state.current != null
            BackHandler(enabled = hasRemote || state.pairingWith != null, onBack = viewModel::stopChoosing)
            var hasSearchedLong by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(LONG_SEARCH_MILLIS)
                hasSearchedLong = true
            }
            ChooseTvScreen(
                tvs = state.nearby,
                saved = state.saved?.tvs.orEmpty(),
                pairingWith = state.pairingWith,
                hasFailed = state.pairingFailed,
                hasSearchedLong = hasSearchedLong,
                onChoose = viewModel::choose,
                onConnectAddress = viewModel::connectTo,
                onCancel = if (hasRemote) viewModel::stopChoosing else null,
            )
        }
        Screen.ENTER_CODE -> {
            BackHandler(onBack = viewModel::cancelPairing)
            EnterCodeScreen(
                tvName = state.pairingWith?.name.orEmpty(),
                wrongCodes = state.wrongCodes,
                isExpired = state.hasCodeExpired,
                onCode = viewModel::submitCode,
                onNewCode = viewModel::requestNewCode,
                onCancel = viewModel::cancelPairing,
            )
        }
        Screen.REMOTE -> state.saved?.let { Remote(state, it, viewModel, onOpenSettings) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Remote(state: RemoteState, saved: Saved, viewModel: RemoteViewModel, onOpenSettings: () -> Unit) {
    var isListOpen by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var forgetting by rememberSaveable { mutableStateOf<String?>(null) }
    val haptics = LocalHapticFeedback.current

    fun felt(isSent: Boolean, isRepeat: Boolean = false, on: HapticFeedback = haptics): Boolean {
        on.performHapticFeedback(
            when {
                !isSent -> HapticFeedbackType.Reject
                isRepeat -> HapticFeedbackType.SegmentFrequentTick
                else -> HapticFeedbackType.VirtualKey
            },
        )
        return isSent
    }

    val context = LocalContext.current
    val padHaptics = remember(context, haptics) { PadHaptics(context, haptics) }
    val activity = LocalActivity.current
    var isMicRefused by rememberSaveable { mutableStateOf(false) }
    // Answers right away when the permission was given before.
    val askForMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        if (isGranted) {
            viewModel.speak()
        } else {
            // While Android would ask again, the next tap is enough.
            isMicRefused = activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false
        }
    }
    LaunchedEffect(state.voice) {
        // Nothing while the user speaks, because the microphone hears it.
        when (state.voice) {
            Voice.LISTENING -> haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            Voice.DONE -> haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            Voice.FAILED -> {
                felt(isSent = false)
                Toast.makeText(context, R.string.voice_failed, Toast.LENGTH_SHORT).show()
                viewModel.forgetVoiceFailure()
            }
            else -> Unit
        }
    }

    var isTouchpadHintShown by rememberSaveable { mutableStateOf(true) }
    val textBox = state.connection.status.textBox?.takeIf { state.connection.isListening }
    // Another text box opens the keyboard again.
    var isNavigating by rememberSaveable(textBox?.label) { mutableStateOf(false) }
    val tvName = state.current?.title.orEmpty()
    val tvAddress = state.current?.takeIf(saved.tvs::hasTwin)?.host
    val padMode = if (saved.isSwipePad) PadMode.SWIPE else PadMode.ARROWS
    val actions = RemoteActions(
        onKey = { code, isRepeat -> felt(viewModel.key(code), isRepeat) },
        onPadKey = { code, isRepeat -> felt(viewModel.key(code), isRepeat, padHaptics) },
        onHold = { code, isHeld ->
            viewModel.hold(code, isHeld).also {
                if (isHeld) padHaptics.performHapticFeedback(if (it) HapticFeedbackType.LongPress else HapticFeedbackType.Reject)
            }
        },
        onPadMode = {
            felt(isSent = true)
            viewModel.useSwipePad(it == PadMode.SWIPE)
        },
        onTouchpadUsed = { isTouchpadHintShown = false },
        onSwitchTv = { isListOpen = true },
        onKeyboard = { isNavigating = false },
        onVoice = {
            felt(isSent = true)
            askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        },
        onRetry = { state.current?.let(viewModel::connect) },
        onDisconnect = {
            felt(isSent = true)
            viewModel.disconnect()
        },
        onPairAgain = viewModel::pairAgain,
    )
    val voiceLevel = viewModel.voiceLevel.collectAsStateWithLifecycle()
    // The voice search can have a text box of its own, but the lit microphone has to stay in sight.
    if (textBox == null || isNavigating || state.voice != Voice.OFF) {
        RemoteScreen(tvName, state.connection, padMode, isPairing = state.pairingWith != null, actions, tvAddress, state.voice, voiceLevel::value, isTouchpadHintShown)
    } else {
        KeyboardScreen(
            tvName,
            state.connection,
            padMode,
            actions,
            textBox,
            // The phone's keyboard already gives its own feedback for what works.
            onType = { viewModel.type(it) || felt(isSent = false) },
            onKey = { viewModel.key(it) || felt(isSent = false) },
            onNavigate = { isNavigating = true },
            tvAddress,
        )
    }
    if (isListOpen) {
        val sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
        val scope = rememberCoroutineScope()
        fun close(andThen: () -> Unit = {}) {
            scope.launch { sheetState.hide() }.invokeOnCompletion {
                isListOpen = false
                andThen()
            }
        }
        ModalBottomSheet(
            onDismissRequest = { isListOpen = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            DisposableEffect(Unit) {
                viewModel.showList(true)
                onDispose { viewModel.showList(false) }
            }
            TvsSheet(
                tvs = saved.tvs,
                nearby = state.nearby,
                currentKey = state.current?.key,
                connection = state.connection,
                onChoose = {
                    close()
                    if (it.key != state.current?.key || state.connection.phase == Phase.IDLE) viewModel.connect(it)
                },
                onDisconnect = {
                    close()
                    viewModel.disconnect()
                },
                onRename = { renaming = it.key },
                onForget = { forgetting = it.key },
                onAdd = { close(viewModel::chooseTv) },
            )
        }
    }
    if (isMicRefused) {
        MicrophoneDialog(
            onOpenSettings = {
                isMicRefused = false
                onOpenSettings()
            },
            onDismiss = { isMicRefused = false },
        )
    }
    saved.tvs.find { it.key == renaming }?.let { tv ->
        RenameDialog(
            tv,
            saved.tvs,
            onRename = {
                viewModel.rename(tv, it)
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }
    saved.tvs.find { it.key == state.needsName }?.let { tv ->
        RenameDialog(
            tv,
            saved.tvs,
            onRename = {
                viewModel.rename(tv, it)
                viewModel.stopNaming()
            },
            onDismiss = viewModel::stopNaming,
            isNameTaken = true,
        )
    }
    saved.tvs.find { it.key == forgetting }?.let { tv ->
        ForgetDialog(
            tv,
            onForget = {
                viewModel.forget(tv)
                forgetting = null
            },
            onDismiss = { forgetting = null },
        )
    }
}
