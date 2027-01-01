package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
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
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import com.tvremote.app.R
import com.tvremote.app.Voice
import com.tvremote.core.AtvStatus
import com.tvremote.core.ConnectionState
import com.tvremote.core.Phase
import com.tvremote.core.TextBox
import com.tvremote.core.TvType
import com.tvremote.core.Volume
import kotlin.math.roundToInt

internal class RemoteActions(
    val onKey: (code: Int, isRepeat: Boolean) -> Boolean = { _, _ -> true },
    val onPadKey: (code: Int, isRepeat: Boolean) -> Boolean = onKey,
    val onHold: (code: Int, isHeld: Boolean) -> Boolean = { _, _ -> true },
    val onPadMode: (PadMode) -> Unit = {},
    val onTouchpadUsed: () -> Unit = {},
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
    isTouchpadHintShown: Boolean = true,
    type: TvType = TvType.ANDROID_TV,
) {
    when (connection.phase) {
        Phase.PAIR_AGAIN -> ScreenColumn(RemoteDimens.remotePadding, Ambient.MOVING) {
            Header(tvName, connection, padMode = null, actions, tvAddress)
            PairAgain(
                title = stringResource(R.string.pair_again_title, tvName),
                reason = stringResource(R.string.pair_again_reason),
                isPairing = isPairing,
                onPairAgain = actions.onPairAgain,
            )
        }
        Phase.IDENTITY_CHANGED -> ScreenColumn(RemoteDimens.remotePadding, Ambient.MOVING) {
            Header(tvName, connection, padMode = null, actions, tvAddress)
            PairAgain(
                title = stringResource(R.string.identity_changed_title),
                reason = stringResource(R.string.identity_changed_reason, tvName),
                isPairing = isPairing,
                onPairAgain = actions.onPairAgain,
                onChooseAnother = actions.onSwitchTv,
            )
        }
        // Held while the voice glow moves, which needs the time for its own pictures.
        else -> ScreenSurface(RemoteDimens.remotePadding, if (voice == Voice.OFF) Ambient.MOVING else Ambient.STILL) { modifier ->
            AroundPad(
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
                        onPress = { key, isRepeat -> actions.onPadKey(key.code, isRepeat) },
                        onHold = { key, isHeld -> actions.onHold(key.code, isHeld) },
                        Modifier.dimmed(!connection.isListening),
                        isTouchpadHintShown,
                        actions.onTouchpadUsed,
                        voice,
                        voiceLevel,
                    )
                },
                below = {
                    Column(Modifier.dimmed(!connection.isListening), verticalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
                        // Until the TV has answered nobody knows, and the keys should not move on every reconnect.
                        val hasVoice = type == TvType.ANDROID_TV && (connection.phase != Phase.CONNECTED || connection.status.hasVoice)
                        NavigationKeys(hasVoice, hasMenu = type == TvType.FIRE_TV, voice, actions)
                        VolumeKeys(isMuted = connection.status.volume?.muted == true, connection.status.hasVolume, type, actions)
                    }
                },
            )
        }
    }
}

/** How much higher than wide the pad gets, so that it stays a pad on a tablet. */
private const val PAD_HIGHEST = 1.6f
private const val HOME_WEIGHT = 1.46f
private const val MUTE_WEIGHT = 0.33f

/** The pad gets the height the rest leaves over, within its limits. The page scrolls when that is too little. */
@Composable
private fun AroundPad(
    modifier: Modifier,
    above: @Composable () -> Unit,
    pad: @Composable () -> Unit,
    below: @Composable () -> Unit,
) {
    Layout(listOf(above, pad, below), modifier) { (aboves, pads, belows), constraints ->
        val width = constraints.maxWidth
        val gap = RemoteDimens.smallGap.roundToPx()
        val top = aboves.single().measure(Constraints.fixedWidth(width))
        val bottom = belows.single().measure(Constraints.fixedWidth(width))
        val padHeight = (constraints.minHeight - top.height - bottom.height - 2 * gap)
            .coerceIn(RemoteDimens.padMin.roundToPx(), (width * PAD_HIGHEST).roundToInt())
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
        Modifier.fillMaxWidth().glass(shape, GlassColors.key).padding(start = RemoteDimens.padGap, end = RemoteDimens.tinyGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.unreachable_hint), Modifier.weight(1f), style = MaterialTheme.typography.hintRow)
        // The row is lower than a finger needs. Compose still takes touches just outside it.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            TextButton(onRetry, Modifier.heightIn(min = RemoteDimens.hintHeight)) {
                Text(stringResource(R.string.action_try_again), style = MaterialTheme.typography.hintRow.copy(fontWeight = FontWeight.Medium))
            }
        }
    }
}

@Composable
private fun NavigationKeys(hasVoice: Boolean, hasMenu: Boolean, voice: Voice, actions: RemoteActions) = Row(
    horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap),
) {
    val side = Modifier.weight(1f).height(RemoteDimens.keyHeight)
    RemoteKey(R.drawable.ic_back, R.string.key_back, actions.send(KeyEvent.KEYCODE_BACK), side, CircleShape)
    RemoteKey(
        R.drawable.ic_home,
        R.string.key_home,
        actions.send(KeyEvent.KEYCODE_HOME),
        Modifier.weight(HOME_WEIGHT).height(RemoteDimens.keyHeight),
        CircleShape,
        glass = GlassColors.home,
        iconSize = RemoteDimens.homeIcon,
    )
    if (hasVoice) VoiceKey(voice, actions.onVoice, side)
    if (hasMenu) RemoteKey(R.drawable.ic_menu, R.string.key_menu, actions.send(KeyEvent.KEYCODE_MENU), side, CircleShape)
}

@Composable
private fun VolumeKeys(isMuted: Boolean, hasVolume: Boolean, type: TvType, actions: RemoteActions) = Row(
    horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap),
) {
    val round = CornerSize(50)
    val straight = CornerSize(0)
    val side = Modifier.weight(MUTE_WEIGHT).height(RemoteDimens.lowKeyHeight)
    when (type) {
        TvType.ANDROID_TV -> MuteKey(isMuted, actions, side)
        // An Apple TV cannot be muted by a remote, and a Fire TV never tells whether it is muted.
        TvType.APPLE_TV, TvType.FIRE_TV ->
            RemoteKey(R.drawable.ic_play_pause, R.string.key_play_pause, actions.send(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE), side, CircleShape)
    }
    if (hasVolume) Row(Modifier.weight(1f).glass(CircleShape, GlassColors.key), verticalAlignment = Alignment.CenterVertically) {
        val half = Modifier.weight(1f).height(RemoteDimens.lowKeyHeight)
        RemoteKey(
            R.drawable.ic_volume_down,
            R.string.key_volume_down,
            actions.send(KeyEvent.KEYCODE_VOLUME_DOWN),
            half,
            RoundedCornerShape(round, straight, straight, round),
            glass = null,
            repeats = true,
        )
        Box(Modifier.size(RemoteDimens.edge, RemoteDimens.keyDivider).background(GlassColors.divider))
        RemoteKey(
            R.drawable.ic_volume_up,
            R.string.key_volume_up,
            actions.send(KeyEvent.KEYCODE_VOLUME_UP),
            half,
            RoundedCornerShape(straight, round, round, straight),
            glass = null,
            repeats = true,
        )
    }
}

@Composable
private fun MuteKey(isMuted: Boolean, actions: RemoteActions, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val muted = stringResource(R.string.volume_muted)
    RemoteKey(
        R.drawable.ic_mute,
        R.string.key_mute,
        actions.send(KeyEvent.KEYCODE_VOLUME_MUTE),
        modifier.semantics { if (isMuted) stateDescription = muted },
        CircleShape,
        base = if (isMuted) colors.primaryContainer else GlassColors.key.base,
        tint = if (isMuted) colors.primary else colors.onSurface,
    )
}

private fun RemoteActions.send(code: Int) = { isRepeat: Boolean -> onKey(code, isRepeat) }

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
    type: TvType = TvType.ANDROID_TV,
    hasVolume: Boolean = true,
) = RemoteTheme {
    val status = if (phase == Phase.CONNECTED) AtvStatus(ready = true, poweredOn = poweredOn, volume = Volume(39, 100, muted), hasVolume = hasVolume, textBox = textBox, features = if (hasVoice) 623 else 615) else AtvStatus()
    RemoteScreen("Living Room", ConnectionState(phase, status), padMode, isPairing = false, RemoteActions(), voice = voice, voiceLevel = { 0.8f }, type = type)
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

@Preview
@Composable
private fun RemoteAppleTvPreview() = RemotePreview(Phase.CONNECTED, padMode = PadMode.SWIPE, hasVoice = false, type = TvType.APPLE_TV)

@Preview
@Composable
private fun RemoteFireTvPreview() = RemotePreview(Phase.CONNECTED, hasVoice = false, type = TvType.FIRE_TV)

@Preview
@Composable
private fun RemoteFireTvWithoutVolumePreview() = RemotePreview(Phase.CONNECTED, hasVoice = false, type = TvType.FIRE_TV, hasVolume = false)

@Preview(fontScale = 2f)
@Composable
private fun RemoteLargeTextPreview() = RemotePreview(Phase.CONNECTED)
