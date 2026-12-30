package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.Volume
import com.tvremote.app.R
import com.tvremote.app.Shortcut
import com.tvremote.app.readyShortcuts
import kotlinx.coroutines.delay

private const val SWITCH_MILLIS = 300
private const val LEVEL_MILLIS = 150
private const val TICK_MILLIS = 1_200L
private const val SHORTCUTS_IN_VIEW = 3

/** Shows part of the next shortcut, as a hint that the row scrolls. */
private const val SHORTCUTS_IN_VIEW_WHEN_SCROLLING = 3.3f

internal class RemoteActions(
    val onKey: (code: Int, isRepeat: Boolean) -> Boolean = { _, _ -> true },
    val onPadMode: (PadMode) -> Unit = {},
    val onShortcut: (Shortcut) -> Unit = {},
    val onEditShortcuts: () -> Unit = {},
    val onSwitchTv: () -> Unit = {},
    val onKeyboard: () -> Unit = {},
    val onRetry: () -> Unit = {},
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
    when (connection.phase) {
        Phase.PAIR_AGAIN -> ScreenColumn {
            TopBar(tvName, connection, actions)
            PairAgain(
                title = stringResource(R.string.pair_again_title, tvName),
                reason = stringResource(R.string.pair_again_reason),
                isPairing = isPairing,
                onPairAgain = actions.onPairAgain,
            )
        }
        Phase.IDENTITY_CHANGED -> ScreenColumn {
            TopBar(tvName, connection, actions)
            PairAgain(
                title = stringResource(R.string.identity_changed_title),
                reason = stringResource(R.string.identity_changed_reason, tvName),
                isPairing = isPairing,
                onPairAgain = actions.onPairAgain,
                onChooseAnother = actions.onSwitchTv,
            )
        }
        else -> ScreenSurface { modifier ->
            AroundPad(
                modifier,
                above = {
                    Column(verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
                        TopBar(tvName, connection, actions)
                        if (connection.phase == Phase.UNREACHABLE) RetryHint(actions.onRetry)
                        PadModeSwitch(padMode, actions.onPadMode)
                    }
                },
                pad = {
                    Pad(
                        padMode,
                        onPress = { key, isRepeat -> actions.onKey(key.code, isRepeat) },
                        Modifier.dimmed(!connection.isListening),
                    )
                },
                below = {
                    Column(Modifier.dimmed(!connection.isListening), verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
                        Keys(connection.status.volume, actions)
                        Shortcuts(shortcuts, actions)
                    }
                },
            )
        }
    }
}

/** The pad gets the height the rest leaves over, within its limits. The page scrolls when that is too little. */
@Composable
private fun AroundPad(modifier: Modifier, above: @Composable () -> Unit, pad: @Composable () -> Unit, below: @Composable () -> Unit) {
    Layout(listOf(above, pad, below), modifier) { (aboves, pads, belows), constraints ->
        val width = constraints.maxWidth
        val gap = RemoteDimens.padGap.roundToPx()
        val top = aboves.single().measure(Constraints.fixedWidth(width))
        val bottom = belows.single().measure(Constraints.fixedWidth(width))
        val padHeight = (constraints.minHeight - top.height - bottom.height - 2 * gap)
            .coerceIn(RemoteDimens.padMin.roundToPx(), RemoteDimens.padMax.roundToPx())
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

private val ConnectionState.isListening get() = phase == Phase.CONNECTED && status.poweredOn != false

@Composable
private fun TopBar(tvName: String, connection: ConnectionState, actions: RemoteActions) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
        Row(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(RemoteDimens.tvBadgeCorner))
                .clickable(onClickLabel = stringResource(R.string.action_switch_tv), onClick = actions.onSwitchTv)
                .heightIn(min = RemoteDimens.keyHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap),
        ) {
            TvBadge(isConnected = connection.phase == Phase.CONNECTED)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tvName,
                        Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(painterResource(R.drawable.ic_expand), contentDescription = null, tint = colors.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
                    val light by animateColorAsState(
                        when (connection.phase) {
                            Phase.UNREACHABLE, Phase.PAIR_AGAIN, Phase.IDENTITY_CHANGED -> colors.error
                            Phase.CONNECTING, Phase.RECONNECTING -> colors.primary
                            else -> if (connection.isListening) colors.tertiary else colors.onSurfaceVariant
                        },
                        label = "light",
                    )
                    Box(Modifier.size(RemoteDimens.statusLight).drawBehind { drawCircle(light) })
                    Text(
                        statusText(connection),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
        val isAsleep = connection.phase == Phase.CONNECTED && !connection.isListening
        RemoteKey(
            R.drawable.ic_power,
            R.string.key_power,
            { actions.onKey(KeyEvent.KEYCODE_POWER, it) },
            Modifier.size(RemoteDimens.keyHeight),
            shape = CircleShape,
            color = if (isAsleep) colors.primaryContainer else colors.surfaceContainer,
            tint = if (isAsleep) colors.primary else colors.error,
        )
    }
}

/** Turns into a tick for a moment when the TV has just connected. */
@Composable
private fun TvBadge(isConnected: Boolean) {
    var wasConnected by remember { mutableStateOf(isConnected) }
    var isTicked by remember { mutableStateOf(false) }
    LaunchedEffect(isConnected) {
        if (isConnected && !wasConnected) {
            isTicked = true
            delay(TICK_MILLIS)
        }
        isTicked = false
        wasConnected = isConnected
    }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(RemoteDimens.tvBadge).background(colors.primaryContainer, RoundedCornerShape(RemoteDimens.tvBadgeCorner)),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(isTicked, label = "tick") { ticked ->
            Icon(
                painterResource(if (ticked) R.drawable.ic_check else R.drawable.ic_tv),
                contentDescription = null,
                tint = if (ticked) colors.tertiary else colors.primary,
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
private fun RetryHint(onRetry: () -> Unit) {
    val shape = RoundedCornerShape(RemoteDimens.switchCorner)
    Row(
        Modifier.fillMaxWidth().keySurface(shape).padding(start = RemoteDimens.padGap, end = RemoteDimens.tinyGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.unreachable_hint), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onRetry, Modifier.heightIn(min = RemoteDimens.touchTarget)) { Text(stringResource(R.string.action_try_again)) }
    }
}

@Composable
private fun PadModeSwitch(selected: PadMode, onSelect: (PadMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(RemoteDimens.switchCorner)
    val slide = animateFloatAsState(selected.ordinal.toFloat(), tween(SWITCH_MILLIS), label = "slide")
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .border(RemoteDimens.edge, colors.outlineVariant, shape)
            .drawBehind {
                val half = size.width / PadMode.entries.size
                val place = if (layoutDirection == LayoutDirection.Rtl) 1f - slide.value else slide.value
                val topLeft = Offset(half * place, 0f)
                val corner = CornerRadius(RemoteDimens.switchCorner.toPx())
                drawRoundRect(colors.primaryContainer, topLeft, size.copy(width = half), corner)
            }
            .selectableGroup(),
    ) {
        PadMode.entries.forEach { mode ->
            val isSelected = mode == selected
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = RemoteDimens.touchTarget)
                    .selectable(isSelected, role = Role.RadioButton) { onSelect(mode) }
                    .padding(horizontal = RemoteDimens.smallGap),
                horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(if (mode == PadMode.ARROWS) R.drawable.ic_dpad else R.drawable.ic_touchpad),
                    contentDescription = null,
                    Modifier.size(RemoteDimens.switchIcon),
                    tint = if (isSelected) colors.primary else colors.onSurfaceVariant,
                )
                FittingLabel(
                    stringResource(if (mode == PadMode.ARROWS) R.string.pad_arrows else R.string.pad_touchpad),
                    MaterialTheme.typography.labelLarge.copy(color = if (isSelected) colors.onPrimaryContainer else colors.onSurfaceVariant),
                )
            }
        }
    }
}

/** For places that cannot grow: large text gets as large as fits. */
@Composable
private fun FittingLabel(text: String, style: TextStyle, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    style = style,
    textAlign = TextAlign.Center,
    autoSize = TextAutoSize.StepBased(minFontSize = with(LocalDensity.current) { RemoteDimens.smallestLabel.toSp() }, maxFontSize = style.fontSize),
    maxLines = 1,
)

@Composable
private fun Keys(volume: Volume?, actions: RemoteActions) {
    val colors = MaterialTheme.colorScheme
    fun send(code: Int) = { isRepeat: Boolean -> actions.onKey(code, isRepeat) }
    Row(horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
        val key = Modifier.weight(1f).heightIn(min = RemoteDimens.keyHeight)
        RemoteKey(R.drawable.ic_back, R.string.key_back, send(KeyEvent.KEYCODE_BACK), key)
        RemoteKey(R.drawable.ic_home, R.string.key_home, send(KeyEvent.KEYCODE_HOME), key)
        RemoteKey(
            R.drawable.ic_keyboard,
            R.string.action_keyboard,
            {
                actions.onKeyboard()
                true
            },
            key,
        )
    }
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
        val rocker = Modifier.width(RemoteDimens.rockerWidth).fillMaxHeight()
        Rocker(
            RockerEnd(R.drawable.ic_add, R.string.key_volume_up, send(KeyEvent.KEYCODE_VOLUME_UP)),
            RockerEnd(R.drawable.ic_remove, R.string.key_volume_down, send(KeyEvent.KEYCODE_VOLUME_DOWN)),
            repeats = true,
            rocker,
        ) { VolumeLevel(volume) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
                val key = Modifier.weight(1f).fillMaxHeight()
                val isMuted = volume?.muted == true
                RemoteKey(
                    R.drawable.ic_mute,
                    R.string.key_mute,
                    send(KeyEvent.KEYCODE_VOLUME_MUTE),
                    key,
                    color = if (isMuted) colors.primaryContainer else colors.surfaceContainer,
                    tint = if (isMuted) colors.primary else colors.onSurface,
                )
                RemoteKey(
                    R.drawable.ic_play_pause,
                    R.string.key_play_pause,
                    send(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
                    key,
                    color = colors.inverseSurface,
                    tint = colors.inverseOnSurface,
                    iconSize = RemoteDimens.playIcon,
                )
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
                val key = Modifier.weight(1f).fillMaxHeight()
                RemoteKey(R.drawable.ic_rewind, R.string.key_rewind, send(KeyEvent.KEYCODE_MEDIA_REWIND), key)
                RemoteKey(R.drawable.ic_forward, R.string.key_forward, send(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD), key)
            }
        }
        Rocker(
            RockerEnd(R.drawable.ic_up, R.string.key_channel_up, send(KeyEvent.KEYCODE_CHANNEL_UP)),
            RockerEnd(R.drawable.ic_down, R.string.key_channel_down, send(KeyEvent.KEYCODE_CHANNEL_DOWN)),
            repeats = false,
            rocker,
        ) { FittingLabel(stringResource(R.string.channel), MaterialTheme.typography.labelMedium, Modifier.padding(horizontal = RemoteDimens.tinyGap)) }
    }
}

/** Null when the TV has not told its volume yet. */
@Composable
private fun VolumeLevel(volume: Volume?) {
    val spoken = when {
        volume == null -> stringResource(R.string.volume)
        volume.muted -> stringResource(R.string.volume_muted)
        else -> stringResource(R.string.volume_level, volume.level)
    }
    Column(
        Modifier.semantics(mergeDescendants = true) { contentDescription = spoken }.padding(horizontal = RemoteDimens.tinyGap),
        verticalArrangement = Arrangement.spacedBy(RemoteDimens.tinyGap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FittingLabel(
            when {
                volume == null -> stringResource(R.string.volume_short)
                volume.muted -> spoken
                else -> volume.level.toString()
            },
            MaterialTheme.typography.labelLarge,
        )
        if (volume != null && volume.max > 0) {
            val level = animateFloatAsState(if (volume.muted) 0f else volume.level.toFloat() / volume.max, tween(LEVEL_MILLIS), label = "level")
            val colors = MaterialTheme.colorScheme
            Box(
                Modifier.size(RemoteDimens.levelWidth, RemoteDimens.levelHeight).clip(CircleShape).drawBehind {
                    drawRect(colors.outlineVariant)
                    drawRect(colors.primary, size = size.copy(width = size.width * level.value))
                },
            )
        }
    }
}

@Composable
private fun Shortcuts(shortcuts: List<Shortcut>, actions: RemoteActions) {
    val shape = RoundedCornerShape(RemoteDimens.shortcutCorner)
    Row(horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f).clip(shape)) {
            val gaps = RemoteDimens.smallGap * (SHORTCUTS_IN_VIEW - 1)
            val inView = if (shortcuts.size > SHORTCUTS_IN_VIEW) SHORTCUTS_IN_VIEW_WHEN_SCROLLING else SHORTCUTS_IN_VIEW.toFloat()
            val tileWidth = (maxWidth - gaps) / inView
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
                shortcuts.forEach { shortcut ->
                    Column(
                        Modifier
                            .widthIn(min = tileWidth)
                            .heightIn(min = RemoteDimens.shortcutHeight)
                            .clip(shape)
                            .clickable(
                                interactionSource = null,
                                indication = pressEffect(shape),
                                role = Role.Button,
                            ) { actions.onShortcut(shortcut) }
                            .keySurface(shape)
                            .padding(horizontal = RemoteDimens.tinyGap, vertical = RemoteDimens.smallGap),
                        verticalArrangement = Arrangement.spacedBy(RemoteDimens.tinyGap, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AppBadge(shortcut.name)
                        Text(shortcut.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }
        RemoteKey(
            R.drawable.ic_edit,
            R.string.action_edit_shortcuts,
            {
                actions.onEditShortcuts()
                true
            },
            Modifier.size(RemoteDimens.touchTarget, RemoteDimens.shortcutHeight),
            shape = shape,
        )
    }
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
private fun RemotePreview(phase: Phase, poweredOn: Boolean = true, padMode: PadMode = PadMode.ARROWS, muted: Boolean = false, apps: Int = 3) = RemoteTheme {
    val status = if (phase == Phase.CONNECTED) AtvStatus(ready = true, poweredOn = poweredOn, volume = Volume(39, 100, muted)) else AtvStatus()
    RemoteScreen("Living Room", ConnectionState(phase, status), padMode, readyShortcuts.take(apps), isPairing = false, RemoteActions())
}

@Preview
@Composable
private fun RemoteConnectedPreview() = RemotePreview(Phase.CONNECTED)

@Preview
@Composable
private fun RemoteSwipePreview() = RemotePreview(Phase.CONNECTED, padMode = PadMode.SWIPE)

@Preview
@Composable
private fun RemoteMutedPreview() = RemotePreview(Phase.CONNECTED, muted = true, apps = 5)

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
