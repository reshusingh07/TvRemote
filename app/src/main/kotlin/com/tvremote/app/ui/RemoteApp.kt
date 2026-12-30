package com.tvremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.tvremote.androidtv.Phase
import com.tvremote.app.RemoteState
import com.tvremote.app.RemoteViewModel
import com.tvremote.app.Saved
import com.tvremote.app.Screen
import com.tvremote.app.screenFor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val LONG_SEARCH_MILLIS = 8_000L

private enum class Sheet { KEYBOARD, TVS, SHORTCUTS }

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
                onCode = viewModel::submitCode,
                onCancel = viewModel::cancelPairing,
            )
        }
        Screen.REMOTE -> state.saved?.let { Remote(state, it, viewModel) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Remote(state: RemoteState, saved: Saved, viewModel: RemoteViewModel) {
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var forgetting by rememberSaveable { mutableStateOf<String?>(null) }
    val haptics = LocalHapticFeedback.current

    fun felt(isSent: Boolean, isRepeat: Boolean = false): Boolean {
        haptics.performHapticFeedback(
            when {
                !isSent -> HapticFeedbackType.Reject
                isRepeat -> HapticFeedbackType.SegmentFrequentTick
                else -> HapticFeedbackType.VirtualKey
            },
        )
        return isSent
    }

    val onKey = { code: Int, isRepeat: Boolean -> felt(viewModel.key(code), isRepeat) }
    RemoteScreen(
        tvName = state.current?.title.orEmpty(),
        connection = state.connection,
        padMode = if (saved.isSwipePad) PadMode.SWIPE else PadMode.ARROWS,
        shortcuts = saved.shortcuts,
        isPairing = state.pairingWith != null,
        actions = RemoteActions(
            onKey = onKey,
            onHold = { code, isHeld ->
                viewModel.hold(code, isHeld).also {
                    if (isHeld) haptics.performHapticFeedback(if (it) HapticFeedbackType.LongPress else HapticFeedbackType.Reject)
                }
            },
            onPadMode = { viewModel.useSwipePad(it == PadMode.SWIPE) },
            onShortcut = { felt(viewModel.open(it.link)) },
            onEditShortcuts = { sheet = Sheet.SHORTCUTS },
            onSwitchTv = { sheet = Sheet.TVS },
            onKeyboard = { sheet = Sheet.KEYBOARD },
            onRetry = { state.current?.let(viewModel::connect) },
            onDisconnect = viewModel::disconnect,
            onPairAgain = viewModel::pairAgain,
        ),
    )
    sheet?.let { open ->
        val sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
        val scope = rememberCoroutineScope()
        fun close(andThen: () -> Unit = {}) {
            scope.launch { sheetState.hide() }.invokeOnCompletion {
                sheet = null
                andThen()
            }
        }
        ModalBottomSheet(
            onDismissRequest = { sheet = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            when (open) {
                Sheet.KEYBOARD -> KeyboardSheet(onSend = { felt(viewModel.type(it)) }, onKey = onKey)
                Sheet.TVS -> TvsSheet(
                    tvs = saved.tvs,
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
                Sheet.SHORTCUTS -> ShortcutsSheet(saved.shortcuts, viewModel::editShortcuts)
            }
        }
    }
    saved.tvs.find { it.key == renaming }?.let { tv ->
        RenameDialog(
            tv,
            onRename = {
                viewModel.rename(tv, it)
                renaming = null
            },
            onDismiss = { renaming = null },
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
