package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.DpOffset
import com.tvremote.androidtv.AtvStatus
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.app.R

private const val OPEN_SHADE = 0.1f
private const val HALF_TURN = 180f
private const val SELECTED_SHADE = 0.12f

internal val ConnectionState.isListening get() = phase == Phase.CONNECTED && status.poweredOn != false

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

/** Without a [padMode] there is no menu, only the way to another TV. [tvAddress] is for a TV whose name is not unique. */
@Composable
internal fun Header(tvName: String, connection: ConnectionState, padMode: PadMode?, actions: RemoteActions, tvAddress: String? = null) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RemoteDimens.tinyGap)) {
        Box(Modifier.weight(1f)) {
            var isOpen by rememberSaveable { mutableStateOf(false) }
            TvPill(tvName, tvAddress, connection, actions.onSwitchTv, isOpen, onOpen = { isOpen = true }.takeIf { padMode != null })
            if (padMode != null) {
                // Lies over the chevron, so that the menu opens from there.
                Box(Modifier.align(Alignment.BottomEnd).size(RemoteDimens.touchTarget)) {
                    TvMenu(isOpen, onDismiss = { isOpen = false }, isIdle = connection.phase == Phase.IDLE, padMode, actions)
                }
            }
        }
        val isAsleep = connection.phase == Phase.CONNECTED && !connection.isListening
        // As high as the pill. The offset lines up what is visible, not the touch area, with the keys below.
        RemoteKey(
            R.drawable.ic_power,
            R.string.key_power,
            { actions.onKey(KeyEvent.KEYCODE_POWER, it) },
            Modifier.offset(x = RemoteDimens.tinyGap).size(RemoteDimens.touchTarget),
            CircleShape,
            color = if (isAsleep) colors.primaryContainer else colors.surfaceContainer,
            tint = if (isAsleep) colors.primary else colors.error,
            iconSize = RemoteDimens.pillIcon,
            inset = RemoteDimens.tinyGap,
        )
    }
}

/** Green while the TV listens. Otherwise it also says what is going on. */
@Composable
private fun TvPill(
    tvName: String,
    tvAddress: String?,
    connection: ConnectionState,
    onSwitchTv: () -> Unit,
    isOpen: Boolean,
    onOpen: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val isListening = connection.isListening
    val color by animateColorAsState(if (isListening) colors.primary else colors.surfaceContainer, label = "pill")
    val tint by animateColorAsState(if (isListening) colors.onPrimary else colors.onSurface, label = "pillText")
    val status = statusText(connection)
    val round = CornerSize(50)
    val tight = CornerSize(RemoteDimens.pillInnerCorner)
    val end = if (onOpen == null) round else tight
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(RemoteDimens.pillGap)) {
        PillPart(
            RoundedCornerShape(round, end, end, round),
            color,
            stringResource(R.string.action_switch_tv),
            onSwitchTv,
            Modifier.weight(1f).semantics {
                stateDescription = status
                liveRegion = LiveRegionMode.Polite
            },
        ) {
            Row(Modifier.padding(start = RemoteDimens.padGap, end = RemoteDimens.gap), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_tv_filled), contentDescription = null, Modifier.size(RemoteDimens.pillIcon), tint)
                Column(Modifier.weight(1f).padding(start = RemoteDimens.smallGap), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tvName, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val detail = if (isListening) tvAddress else status
                    val detailColor = if (isListening) tint else colors.onSurfaceVariant
                    if (detail != null) FittingLabel(detail, MaterialTheme.typography.labelSmall.copy(color = detailColor))
                }
            }
        }
        if (onOpen != null) {
            val turn by animateFloatAsState(if (isOpen) HALF_TURN else 0f, menuTween(isOpen), label = "turn")
            val corner by animateDpAsState(
                if (isOpen) RemoteDimens.touchTarget / 2 else RemoteDimens.pillInnerCorner,
                menuTween(isOpen),
                label = "corner",
            )
            PillPart(
                RoundedCornerShape(CornerSize(corner), round, round, CornerSize(corner)),
                if (isOpen) tint.copy(alpha = OPEN_SHADE).compositeOver(color) else color,
                clickLabel = null,
                onOpen,
                Modifier.width(RemoteDimens.touchTarget),
            ) {
                Icon(painterResource(R.drawable.ic_expand), stringResource(R.string.action_menu), Modifier.size(RemoteDimens.pillIcon).rotate(turn), tint)
            }
        }
    }
}

/** Looks lower than the area that reacts to a touch. */
@Composable
private fun PillPart(shape: Shape, color: Color, clickLabel: String?, onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier
            .fillMaxHeight()
            .heightIn(min = RemoteDimens.touchTarget)
            .clickable(interactions, indication = null, onClickLabel = clickLabel, role = Role.Button, onClick = onClick)
            .padding(vertical = RemoteDimens.tinyGap)
            .clip(shape)
            .background(color)
            .indication(interactions, ripple()),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun TvMenu(isOpen: Boolean, onDismiss: () -> Unit, isIdle: Boolean, padMode: PadMode, actions: RemoteActions) {
    // Kept while the menu closes, or Disconnect would turn into Connect on its way out.
    var showsConnect by remember { mutableStateOf(isIdle) }
    if (isOpen) showsConnect = isIdle
    RemoteMenu(isOpen, onDismiss) { closing ->
        MenuRow(R.drawable.ic_devices, R.string.action_select_tv, closing(actions.onSwitchTv))
        if (showsConnect) {
            MenuRow(R.drawable.ic_tv, R.string.action_connect, closing(actions.onRetry))
        } else {
            MenuRow(R.drawable.ic_tv_off, R.string.action_disconnect, closing(actions.onDisconnect))
        }
        HorizontalDivider(Modifier.padding(horizontal = RemoteDimens.padGap, vertical = RemoteDimens.smallGap), color = MaterialTheme.colorScheme.outlineVariant)
        MenuRow(R.drawable.ic_swipe, R.string.pad_swipe, closing { actions.onPadMode(PadMode.SWIPE) }, isSelected = padMode == PadMode.SWIPE)
        MenuRow(R.drawable.ic_dpad, R.string.pad_arrows, closing { actions.onPadMode(PadMode.ARROWS) }, isSelected = padMode == PadMode.ARROWS)
    }
}

/** [content] wraps what its rows do in `closing`, which ignores taps on a menu that is already closing. */
@Composable
internal fun RemoteMenu(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.(closing: (() -> Unit) -> () -> Unit) -> Unit,
) {
    MaterialTheme(motionScheme = remember(isOpen) { MenuMotion(isOpen) }) {
        DropdownMenu(
            isOpen,
            onDismiss,
            Modifier.widthIn(min = RemoteDimens.menuWidth),
            offset = DpOffset(RemoteDimens.none, RemoteDimens.tinyGap),
            shape = RoundedCornerShape(RemoteDimens.menuCorner),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            content { action ->
                {
                    if (isOpen) {
                        onDismiss()
                        action()
                    }
                }
            }
        }
    }
}

/** [isSelected] is null for a row that does something instead of being a choice. */
@Composable
internal fun MenuRow(@DrawableRes icon: Int, @StringRes text: Int, onClick: () -> Unit, isSelected: Boolean? = null) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(RemoteDimens.rowCorner)
    val chosen by animateFloatAsState(if (isSelected == true) 1f else 0f, menuTween(isOpen = false), label = "chosen")
    Row(
        Modifier
            .padding(horizontal = RemoteDimens.smallGap)
            .fillMaxWidth()
            .clickable(null, pressEffect(shape), onClick = onClick)
            .semantics {
                if (isSelected != null) {
                    role = Role.RadioButton
                    selected = isSelected
                }
            }
            .background(colors.primary.copy(alpha = SELECTED_SHADE * chosen), shape)
            .heightIn(min = RemoteDimens.touchTarget)
            .padding(horizontal = RemoteDimens.smallGap),
        horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = lerp(colors.onSurfaceVariant, colors.primary, chosen))
        Text(stringResource(text), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        // Also takes its space when it is not visible, so that the menu keeps its width.
        if (isSelected != null) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                Modifier.graphicsLayer {
                    alpha = chosen
                    scaleX = chosen
                    scaleY = chosen
                },
                colors.primary,
            )
        }
    }
}

@Composable
private fun HeaderPreview(phase: Phase, padMode: PadMode? = PadMode.SWIPE, poweredOn: Boolean = true, tvAddress: String? = null) = RemoteTheme {
    val status = AtvStatus(ready = phase == Phase.CONNECTED, poweredOn = poweredOn)
    Box(Modifier.background(MaterialTheme.colorScheme.background).padding(RemoteDimens.padGap)) {
        Header("Living Room", ConnectionState(phase, status), padMode, RemoteActions(), tvAddress)
    }
}

@Preview
@Composable
private fun HeaderConnectedPreview() = HeaderPreview(Phase.CONNECTED)

@Preview
@Composable
private fun HeaderSameNamePreview() = HeaderPreview(Phase.CONNECTED, tvAddress = "192.168.1.20")

@Preview
@Composable
private fun HeaderAsleepPreview() = HeaderPreview(Phase.CONNECTED, poweredOn = false)

@Preview
@Composable
private fun HeaderReconnectingPreview() = HeaderPreview(Phase.RECONNECTING)

@Preview
@Composable
private fun HeaderPairAgainPreview() = HeaderPreview(Phase.PAIR_AGAIN, padMode = null)

@Composable
private fun TvMenuPreview(isIdle: Boolean, padMode: PadMode) = RemoteTheme {
    Box(Modifier.size(RemoteDimens.padMax)) { TvMenu(isOpen = true, onDismiss = {}, isIdle, padMode, RemoteActions()) }
}

@Preview
@Composable
private fun TvMenuConnectedPreview() = TvMenuPreview(isIdle = false, PadMode.SWIPE)

@Preview
@Composable
private fun TvMenuDisconnectedPreview() = TvMenuPreview(isIdle = true, PadMode.ARROWS)
