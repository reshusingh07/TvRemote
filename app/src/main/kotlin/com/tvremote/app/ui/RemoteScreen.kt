package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.Volume
import com.tvremote.app.R
import com.tvremote.app.Shortcut
import com.tvremote.app.readyShortcuts

private const val VOLUME_LABEL_WEIGHT = 1.6f

internal class RemoteActions(
    val onKey: (code: Int, isRepeat: Boolean) -> Boolean = { _, _ -> true },
    val onPadMode: (PadMode) -> Unit = {},
    val onShortcut: (Shortcut) -> Unit = {},
    val onEditShortcuts: () -> Unit = {},
    val onSwitchTv: () -> Unit = {},
    val onKeyboard: () -> Unit = {},
    val onMore: () -> Unit = {},
    val onPairAgain: () -> Unit = {},
)

@Composable
internal fun RemoteScreen(
    tvName: String,
    connection: ConnectionState,
    padMode: PadMode,
    shortcuts: List<Shortcut>,
    isPairing: Boolean,
    actions: RemoteActions,
) {
    ScreenColumn {
        TopBar(tvName, connection, actions)
        when (connection.phase) {
            Phase.PAIR_AGAIN -> PairAgain(
                title = stringResource(R.string.pair_again_title, tvName),
                reason = stringResource(R.string.pair_again_reason),
                isPairing = isPairing,
                onPairAgain = actions.onPairAgain,
            )
            Phase.IDENTITY_CHANGED -> PairAgain(
                title = stringResource(R.string.identity_changed_title),
                reason = stringResource(R.string.identity_changed_reason, tvName),
                isPairing = isPairing,
                onPairAgain = actions.onPairAgain,
            )
            else -> Keys(connection, padMode, shortcuts, actions)
        }
    }
}

@Composable
private fun Keys(connection: ConnectionState, padMode: PadMode, shortcuts: List<Shortcut>, actions: RemoteActions) {
    Pad(padMode, isLit = connection.isListening, onPress = { key, isRepeat -> actions.onKey(key.code, isRepeat) })
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
        IconButton(actions.onKeyboard) { Icon(painterResource(R.drawable.ic_keyboard), stringResource(R.string.action_keyboard)) }
        PadModeSwitch(padMode, actions.onPadMode, Modifier.weight(1f))
        IconButton(actions.onMore) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more)) }
    }
    KeyRow {
        RemoteKey(R.drawable.ic_back, R.string.key_back, { actions.onKey(KeyEvent.KEYCODE_BACK, it) }, Modifier.weight(1f))
        RemoteKey(R.drawable.ic_home, R.string.key_home, { actions.onKey(KeyEvent.KEYCODE_HOME, it) }, Modifier.weight(1f))
        RemoteKey(R.drawable.ic_mute, R.string.key_mute, { actions.onKey(KeyEvent.KEYCODE_VOLUME_MUTE, it) }, Modifier.weight(1f))
    }
    VolumeRocker(connection.status.volume, actions.onKey)
    KeyRow {
        RemoteKey(R.drawable.ic_rewind, R.string.key_rewind, { actions.onKey(KeyEvent.KEYCODE_MEDIA_REWIND, it) }, Modifier.weight(1f))
        RemoteKey(R.drawable.ic_play_pause, R.string.key_play_pause, { actions.onKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, it) }, Modifier.weight(1f))
        RemoteKey(R.drawable.ic_forward, R.string.key_forward, { actions.onKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, it) }, Modifier.weight(1f))
    }
    Shortcuts(shortcuts, actions)
}

private val ConnectionState.isListening get() = phase == Phase.CONNECTED && status.poweredOn != false

@Composable
private fun KeyRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap), content = content)

@Composable
private fun TopBar(tvName: String, connection: ConnectionState, actions: RemoteActions) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
        Column(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(RemoteDimens.codeCellCorner))
                .clickable(onClickLabel = stringResource(R.string.action_switch_tv), onClick = actions.onSwitchTv)
                .heightIn(min = RemoteDimens.keyHeight),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tvName,
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(painterResource(R.drawable.ic_expand), contentDescription = null)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
                val color = when (connection.phase) {
                    Phase.UNREACHABLE, Phase.PAIR_AGAIN, Phase.IDENTITY_CHANGED -> MaterialTheme.colorScheme.error
                    else -> if (connection.isListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                }
                Box(Modifier.size(RemoteDimens.statusLight).background(color, CircleShape))
                Text(statusText(connection), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton({ actions.onKey(KeyEvent.KEYCODE_POWER, false) }, Modifier.size(RemoteDimens.keyHeight)) {
            val isAsleep = connection.phase == Phase.CONNECTED && !connection.isListening
            Icon(
                painterResource(R.drawable.ic_power),
                stringResource(R.string.key_power),
                tint = if (isAsleep) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            )
        }
    }
}

@Composable
internal fun statusText(connection: ConnectionState): String = stringResource(
    when (connection.phase) {
        Phase.CONNECTED -> if (connection.status.poweredOn == false) R.string.status_asleep else R.string.status_connected
        Phase.CONNECTING -> R.string.status_connecting
        Phase.RECONNECTING -> R.string.status_reconnecting
        Phase.UNREACHABLE -> R.string.status_unreachable
        Phase.IDLE, Phase.PAIR_AGAIN, Phase.IDENTITY_CHANGED -> R.string.status_idle
    },
)

@Composable
private fun PadModeSwitch(selected: PadMode, onSelect: (PadMode) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier) {
        PadMode.entries.forEachIndexed { index, mode ->
            SegmentedButton(
                selected = mode == selected,
                onClick = { onSelect(mode) },
                shape = SegmentedButtonDefaults.itemShape(index, PadMode.entries.size),
                contentPadding = PaddingValues(horizontal = RemoteDimens.tinyGap),
                icon = {},
            ) {
                Text(
                    stringResource(if (mode == PadMode.ARROWS) R.string.pad_arrows else R.string.pad_touchpad),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun VolumeRocker(volume: Volume?, onKey: (code: Int, isRepeat: Boolean) -> Boolean) {
    Surface(Modifier.fillMaxWidth(), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RemoteKey(R.drawable.ic_remove, R.string.key_volume_down, { onKey(KeyEvent.KEYCODE_VOLUME_DOWN, it) }, Modifier.weight(1f), repeats = true)
            Text(
                when {
                    volume == null -> stringResource(R.string.volume)
                    volume.muted -> stringResource(R.string.volume_muted)
                    else -> stringResource(R.string.volume_level, volume.level)
                },
                Modifier.weight(VOLUME_LABEL_WEIGHT),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            RemoteKey(R.drawable.ic_add, R.string.key_volume_up, { onKey(KeyEvent.KEYCODE_VOLUME_UP, it) }, Modifier.weight(1f), repeats = true)
        }
    }
}

@Composable
private fun Shortcuts(shortcuts: List<Shortcut>, actions: RemoteActions) {
    Row(horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
        Row(
            Modifier.weight(1f).clip(CircleShape).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap),
        ) {
            shortcuts.forEach { shortcut ->
                Surface(
                    onClick = { actions.onShortcut(shortcut) },
                    modifier = Modifier.heightIn(min = RemoteDimens.shortcutHeight),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Box(Modifier.padding(horizontal = RemoteDimens.gap), contentAlignment = Alignment.Center) {
                        Text(shortcut.name, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        IconButton(actions.onEditShortcuts, Modifier.size(RemoteDimens.shortcutHeight)) {
            Icon(painterResource(R.drawable.ic_add), stringResource(R.string.action_edit_shortcuts))
        }
    }
}

@Composable
private fun PairAgain(title: String, reason: String, isPairing: Boolean, onPairAgain: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = RemoteDimens.largeGap),
        verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(reason, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        WideButton(stringResource(R.string.action_pair_again), onPairAgain, Modifier.padding(top = RemoteDimens.gap), isEnabled = !isPairing)
    }
}

@Composable
private fun RemotePreview(phase: Phase, poweredOn: Boolean = true, padMode: PadMode = PadMode.ARROWS) = RemoteTheme {
    val status = if (phase == Phase.CONNECTED) AtvStatus(ready = true, poweredOn = poweredOn, volume = Volume(39, 100, false)) else AtvStatus()
    RemoteScreen("Living Room", ConnectionState(phase, status), padMode, readyShortcuts.take(3), isPairing = false, RemoteActions())
}

@Preview
@Composable
private fun RemoteConnectedPreview() = RemotePreview(Phase.CONNECTED)

@Preview
@Composable
private fun RemoteSwipePreview() = RemotePreview(Phase.CONNECTED, padMode = PadMode.SWIPE)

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

@Preview(fontScale = 1.5f)
@Composable
private fun RemoteLargeTextPreview() = RemotePreview(Phase.CONNECTED)
