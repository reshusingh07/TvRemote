package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.TextBox
import com.tvremote.androidtv.Volume
import com.tvremote.app.R
import com.tvremote.app.Voice

internal class RemoteActions(
    val onKey: (code: Int, isRepeat: Boolean) -> Boolean = { _, _ -> true },
    val onHold: (code: Int, isHeld: Boolean) -> Boolean = { _, _ -> true },
    val onPadMode: (PadMode) -> Unit = {},
    val onShortcut: (Shortcut) -> Unit = {},
    val onSwitchTv: () -> Unit = {},
    val onKeyboard: () -> Unit = {},
    val onVoice: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onDisconnect: () -> Unit = {},
    val onPairAgain: () -> Unit = {},
)

@Composable
internal fun RemoteScreen(
    tvName: String,
    connection: ConnectionState,
    padMode: PadMode,
    isPairing: Boolean,
    actions: RemoteActions,
    tvAddress: String? = null,
    voice: Voice = Voice.OFF,
    voiceLevel: () -> Float = { 0f },
) {
    when (connection.phase) {
        Phase.PAIR_AGAIN -> ScreenColumn {
            Header(tvName, connection, padMode = null, actions, tvAddress)
            PairAgain(
                title = stringResource(R.string.pair_again_title, tvName),
                reason = stringResource(R.string.pair_again_reason),
                isPairing = isPairing,
                onPairAgain = actions.onPairAgain,
            )
        }
        Phase.IDENTITY_CHANGED -> ScreenColumn {
            Header(tvName, connection, padMode = null, actions, tvAddress)
            PairAgain(
                title = stringResource(R.string.identity_changed_title),
                reason = stringResource(R.string.identity_changed_reason, tvName),
                isPairing = isPairing,
                onPairAgain = actions.onPairAgain,
                onChooseAnother = actions.onSwitchTv,
            )
        }
        else -> ScreenSurface { modifier ->
            val padMax by animateDpAsState(
                if (padMode == PadMode.SWIPE) RemoteDimens.touchpadMax else RemoteDimens.padMax,
                tween(MORPH_MILLIS),
                label = "padMax",
            )
            AroundPad(
                padMax,
                modifier,
                above = {
                    Column(verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
                        Header(tvName, connection, padMode, actions, tvAddress)
                        if (connection.phase == Phase.UNREACHABLE) RetryHint(actions.onRetry)
                        if (connection.isListening && connection.status.textBox != null) {
                            Box(Modifier.fillMaxWidth().padding(top = RemoteDimens.gap), Alignment.Center) {
                                OutlinePill(R.drawable.ic_keyboard, R.string.action_open_keyboard, actions.onKeyboard)
                            }
                        }
                    }
                },
                pad = {
                    Pad(
                        padMode,
                        onPress = { key, isRepeat -> actions.onKey(key.code, isRepeat) },
                        onHold = { key, isHeld -> actions.onHold(key.code, isHeld) },
                        Modifier.dimmed(!connection.isListening),
                    )
                },
                below = {
                    Column(Modifier.dimmed(!connection.isListening), verticalArrangement = Arrangement.spacedBy(RemoteDimens.largeGap)) {
                        // Until the TV has answered nobody knows, and the keys should not move on every reconnect.
                        val hasVoice = connection.phase != Phase.CONNECTED || connection.status.hasVoice
                        NavigationKeys(hasVoice, voice, voiceLevel, actions)
                        VolumeKeys(isMuted = connection.status.volume?.muted == true, actions)
                        Shortcuts(actions.onShortcut)
                    }
                },
            )
        }
    }
}

/** The pad gets the height the rest leaves over, within its limits. The page scrolls when that is too little. */
@Composable
private fun AroundPad(
    padMax: Dp,
    modifier: Modifier,
    above: @Composable () -> Unit,
    pad: @Composable () -> Unit,
    below: @Composable () -> Unit,
) {
    Layout(listOf(above, pad, below), modifier) { (aboves, pads, belows), constraints ->
        val width = constraints.maxWidth
        val gap = RemoteDimens.padGap.roundToPx()
        val top = aboves.single().measure(Constraints.fixedWidth(width))
        val bottom = belows.single().measure(Constraints.fixedWidth(width))
        val padHeight = (constraints.minHeight - top.height - bottom.height - 2 * gap)
            .coerceIn(RemoteDimens.padMin.roundToPx(), padMax.roundToPx())
        val middle = pads.single().measure(Constraints.fixed(width, padHeight))
        val height = maxOf(constraints.minHeight, top.height + padHeight + bottom.height + 2 * gap)
        layout(width, height) {
            val bottomY = height - bottom.height
            top.place(0, 0)
            middle.place(0, (top.height + bottomY - padHeight) / 2)
            bottom.place(0, bottomY)
        }
    }
}

@Composable
private fun RetryHint(onRetry: () -> Unit) {
    val shape = RoundedCornerShape(RemoteDimens.hintCorner)
    Row(
        Modifier.fillMaxWidth().keySurface(shape).padding(start = RemoteDimens.padGap, end = RemoteDimens.tinyGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.unreachable_hint), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onRetry, Modifier.heightIn(min = RemoteDimens.touchTarget)) { Text(stringResource(R.string.action_try_again)) }
    }
}

@Composable
private fun NavigationKeys(hasVoice: Boolean, voice: Voice, voiceLevel: () -> Float, actions: RemoteActions) = Row(
    horizontalArrangement = Arrangement.spacedBy(RemoteDimens.homeGap),
    verticalAlignment = Alignment.CenterVertically,
) {
    RemoteKey(R.drawable.ic_back, R.string.key_back, actions.send(KeyEvent.KEYCODE_BACK), Modifier.size(RemoteDimens.backKey), CircleShape)
    RemoteKey(
        R.drawable.ic_home,
        R.string.key_home,
        actions.send(KeyEvent.KEYCODE_HOME),
        Modifier.weight(1f).height(RemoteDimens.homeHeight),
        CircleShape,
        iconSize = RemoteDimens.homeIcon,
    )
    if (hasVoice) VoiceKey(voice, voiceLevel, actions.onVoice)
}

/** Volume down and up are one shape, split in the middle. */
@Composable
private fun VolumeKeys(isMuted: Boolean, actions: RemoteActions) = Row(horizontalArrangement = Arrangement.spacedBy(RemoteDimens.largeGap)) {
    val colors = MaterialTheme.colorScheme
    val round = CornerSize(50)
    val inner = CornerSize(RemoteDimens.volumeInnerCorner)
    val muted = stringResource(R.string.volume_muted)
    RemoteKey(
        R.drawable.ic_mute,
        R.string.key_mute,
        actions.send(KeyEvent.KEYCODE_VOLUME_MUTE),
        Modifier.size(RemoteDimens.muteWidth, RemoteDimens.keyHeight).semantics { if (isMuted) stateDescription = muted },
        CircleShape,
        color = if (isMuted) colors.primaryContainer else colors.surfaceContainer,
        tint = if (isMuted) colors.primary else colors.onSurface,
    )
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(RemoteDimens.tinyGap)) {
        val half = Modifier.weight(1f).height(RemoteDimens.keyHeight)
        RemoteKey(
            R.drawable.ic_volume_down,
            R.string.key_volume_down,
            actions.send(KeyEvent.KEYCODE_VOLUME_DOWN),
            half,
            RoundedCornerShape(round, inner, inner, round),
            repeats = true,
        )
        RemoteKey(
            R.drawable.ic_volume_up,
            R.string.key_volume_up,
            actions.send(KeyEvent.KEYCODE_VOLUME_UP),
            half,
            RoundedCornerShape(inner, round, round, inner),
            repeats = true,
        )
    }
}

private fun RemoteActions.send(code: Int) = { isRepeat: Boolean -> onKey(code, isRepeat) }

@Composable
private fun Shortcuts(onShortcut: (Shortcut) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
    Shortcut.entries.forEach { AppKey(it, { onShortcut(it) }, Modifier.weight(1f)) }
}

@Composable
private fun PairAgain(
    title: String,
    reason: String,
    isPairing: Boolean,
    onPairAgain: () -> Unit,
    onChooseAnother: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = RemoteDimens.largeGap),
        verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(reason, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val pairAgain = stringResource(R.string.action_pair_again)
        if (onChooseAnother == null) {
            WideButton(pairAgain, onPairAgain, Modifier.padding(top = RemoteDimens.gap), isEnabled = !isPairing)
        } else {
            WideButton(stringResource(R.string.action_choose_another), onChooseAnother, Modifier.padding(top = RemoteDimens.gap))
            SecondaryButton(pairAgain, onPairAgain, isEnabled = !isPairing)
        }
    }
}

@Composable
private fun RemotePreview(
    phase: Phase,
    poweredOn: Boolean = true,
    padMode: PadMode = PadMode.ARROWS,
    muted: Boolean = false,
    textBox: TextBox? = null,
    hasVoice: Boolean = true,
    voice: Voice = Voice.OFF,
) = RemoteTheme {
    val status = if (phase == Phase.CONNECTED) AtvStatus(ready = true, poweredOn = poweredOn, volume = Volume(39, 100, muted), textBox = textBox, features = if (hasVoice) 623 else 615) else AtvStatus()
    RemoteScreen("Living Room", ConnectionState(phase, status), padMode, isPairing = false, RemoteActions(), voice = voice, voiceLevel = { 0.8f })
}

@Preview
@Composable
private fun RemoteConnectedPreview() = RemotePreview(Phase.CONNECTED)

@Preview
@Composable
private fun RemoteSwipePreview() = RemotePreview(Phase.CONNECTED, padMode = PadMode.SWIPE)

@Preview
@Composable
private fun RemoteMutedPreview() = RemotePreview(Phase.CONNECTED, muted = true)

@Preview
@Composable
private fun RemoteListeningPreview() = RemotePreview(Phase.CONNECTED, voice = Voice.LISTENING)

@Preview
@Composable
private fun RemoteWithoutVoicePreview() = RemotePreview(Phase.CONNECTED, hasVoice = false)

@Preview
@Composable
private fun RemoteTextBoxPreview() = RemotePreview(Phase.CONNECTED, textBox = TextBox(counter = 1, label = "Search", text = "lofi"))

@Preview
@Composable
private fun RemoteAsleepPreview() = RemotePreview(Phase.CONNECTED, poweredOn = false)

@Preview
@Composable
private fun RemoteUnreachablePreview() = RemotePreview(Phase.UNREACHABLE)

@Preview
@Composable
private fun RemotePairAgainPreview() = RemotePreview(Phase.PAIR_AGAIN)

@Preview
@Composable
private fun RemoteIdentityChangedPreview() = RemotePreview(Phase.IDENTITY_CHANGED)

@Preview(fontScale = 2f)
@Composable
private fun RemoteLargeTextPreview() = RemotePreview(Phase.CONNECTED)
