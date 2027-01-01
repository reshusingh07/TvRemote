package com.tvremote.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.SavedTv
import com.tvremote.app.R
import com.tvremote.app.paired

private const val LINK_DOTS = 3
private const val SETUP_BUTTON_WIDTH = 0.8f
private const val SELECT_MILLIS = 200
private const val CONNECTED_TINT = 0.35f
private const val ROW_PRESSED_SCALE = 0.98f

/** Only shows while Android does not allow finding devices. */
@Composable
internal fun WelcomeScreen(isDenied: Boolean, onFindTv: () -> Unit, onOpenSettings: () -> Unit) {
    ScreenSurface { modifier ->
        Column(modifier, verticalArrangement = Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
                PhoneToTv(Modifier.padding(vertical = RemoteDimens.pictureSpace))
                Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineSmall)
                PairOnceLine()
            }
            Column(Modifier.padding(vertical = RemoteDimens.padGap), verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
                Text(
                    stringResource(if (isDenied) R.string.welcome_denied else R.string.welcome_permission),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isDenied) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SetupButton(
                    stringResource(if (isDenied) R.string.action_open_settings else R.string.action_find_tv),
                    if (isDenied) onOpenSettings else onFindTv,
                )
            }
        }
    }
}

/** Asks before [onReplace], because every TV has to be paired again after it. */
@Composable
internal fun PhoneKeyScreen(onRetry: () -> Unit, onReplace: () -> Unit) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    ScreenColumn {
        Spacer(Modifier.height(RemoteDimens.largeGap))
        Text(stringResource(R.string.phone_key_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.phone_key_body), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        WideButton(stringResource(R.string.action_retry), onRetry, Modifier.padding(top = RemoteDimens.gap))
        SecondaryButton(stringResource(R.string.action_new_key), { isAsking = true })
    }
    if (isAsking) {
        NewKeyDialog(
            onReplace = {
                isAsking = false
                onReplace()
            },
            onDismiss = { isAsking = false },
        )
    }
}

@Composable
private fun NewKeyDialog(onReplace: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_key_title)) },
        text = { Text(stringResource(R.string.new_key_body)) },
        confirmButton = { TextButton(onReplace) { Text(stringResource(R.string.action_new_key)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
internal fun PairOnceLine() {
    Row(
        Modifier.heightIn(min = RemoteDimens.messageHeight),
        horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_bolt), contentDescription = null, Modifier.size(RemoteDimens.messageIcon), MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.pair_once), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun BackKey(onBack: () -> Unit) {
    IconButton(onBack, Modifier.offset(x = -RemoteDimens.gap)) {
        Icon(painterResource(R.drawable.ic_back), stringResource(R.string.action_go_back))
    }
}

@Composable
private fun PhoneToTv(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PictureCircle(R.drawable.ic_smartphone, colors.surfaceContainer, colors.onSurface)
        repeat(LINK_DOTS) { Box(Modifier.size(RemoteDimens.linkDot).background(colors.primary, CircleShape)) }
        PictureCircle(R.drawable.ic_tv_filled, colors.primary, colors.onPrimary)
    }
}

@Composable
private fun PictureCircle(@DrawableRes icon: Int, color: Color, tint: Color) {
    Box(Modifier.size(RemoteDimens.ringCore).background(color, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(RemoteDimens.pictureIcon), tint)
    }
}

@Composable
internal fun WideButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
    minHeight: Dp = RemoteDimens.keyHeight,
) {
    Button(
        onClick,
        modifier.fillMaxWidth().heightIn(min = minHeight),
        enabled = isEnabled,
        shape = RoundedCornerShape(RemoteDimens.keyCorner),
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun SetupButton(text: String, onClick: () -> Unit, isEnabled: Boolean = true) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        WideButton(text, onClick, Modifier.fillMaxWidth(SETUP_BUTTON_WIDTH), isEnabled, RemoteDimens.setupButtonHeight)
    }
}

@Composable
internal fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, isEnabled: Boolean = true) {
    OutlinedButton(
        onClick,
        modifier.fillMaxWidth().heightIn(min = RemoteDimens.keyHeight),
        enabled = isEnabled,
        shape = RoundedCornerShape(RemoteDimens.keyCorner),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/** [onCancel] is null when there is no remote to go back to yet. */
@Composable
internal fun ChooseTvScreen(
    tvs: List<DiscoveredTv>,
    saved: List<SavedTv>,
    pairingWith: DiscoveredTv?,
    hasFailed: Boolean,
    hasSearchedLong: Boolean,
    onChoose: (DiscoveredTv) -> Unit,
    onConnectAddress: (String) -> Unit,
    onCancel: (() -> Unit)?,
) {
    var wantsHelp by rememberSaveable { mutableStateOf(false) }
    val isEmpty = tvs.isEmpty() && hasSearchedLong
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val body = MaterialTheme.typography.bodyMedium
    ScreenColumn {
        if (onCancel != null) BackKey(onCancel) else Spacer(Modifier.height(RemoteDimens.largeGap))
        Text(stringResource(if (isEmpty) R.string.choose_none_title else R.string.choose_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(if (isEmpty) R.string.choose_help else R.string.choose_body), color = muted, style = body)
        if (hasFailed) Text(stringResource(R.string.choose_failed), color = MaterialTheme.colorScheme.error, style = body)
        if (tvs.isEmpty()) SearchRings(isSearching = true, Modifier.padding(vertical = RemoteDimens.gap))
        tvs.forEach { tv ->
            val paired = saved.paired(tv)
            val detail = when {
                tv == pairingWith -> stringResource(R.string.choose_asking)
                paired != null -> stringResource(R.string.choose_paired)
                else -> tapHint(tv.host, hasTwin = tvs.count { it.name == tv.name } > 1)
            }
            TvRow(paired?.title ?: tv.name, detail, onClick = { onChoose(tv) })
        }
        if (!isEmpty) PairOnceLine()
        if (wantsHelp || isEmpty) {
            if (!isEmpty) Text(stringResource(R.string.choose_help), color = muted, style = body)
            // From then on it stays, also when a TV is found.
            AddressForm(isEnabled = pairingWith == null, onUsed = { wantsHelp = true }, onConnectAddress)
        } else {
            TextButton(
                { wantsHelp = true },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                contentPadding = RemoteDimens.flushButton,
            ) { Text(stringResource(R.string.action_tv_missing)) }
        }
    }
}

@Composable
private fun AddressForm(isEnabled: Boolean, onUsed: () -> Unit, onConnect: (String) -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(
        address,
        { address = it },
        Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) onUsed() },
        label = { Text(stringResource(R.string.choose_address_label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
    SetupButton(stringResource(R.string.action_connect), { onConnect(address) }, isEnabled = isEnabled && address.isNotBlank())
}

/** [isConnected] marks the TV in use. */
@Composable
internal fun TvRow(
    name: String,
    detail: String,
    onClick: () -> Unit,
    isConnected: Boolean = false,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    trailing: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(RemoteDimens.rowCorner)
    val tint = colors.primaryContainer.copy(alpha = CONNECTED_TINT).compositeOver(color)
    val background by animateColorAsState(if (isConnected) tint else color, tween(SELECT_MILLIS), label = "row")
    val iconTint by animateColorAsState(if (isConnected) colors.primary else colors.onSurfaceVariant, tween(SELECT_MILLIS), label = "icon")
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(null, pressEffect(shape, pressedScale = ROW_PRESSED_SCALE), role = Role.Button, onClick = onClick)
            .background(background, shape)
            .heightIn(min = RemoteDimens.rowHeight)
            .padding(start = RemoteDimens.padGap, end = RemoteDimens.tinyGap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap),
    ) {
        Icon(painterResource(R.drawable.ic_tv_filled), contentDescription = null, Modifier.size(RemoteDimens.pillIcon), iconTint)
        Column(Modifier.weight(1f).padding(vertical = RemoteDimens.smallGap)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RemoteDimens.linkDot)) {
                if (isConnected) Box(Modifier.size(RemoteDimens.linkDot).background(colors.primary, CircleShape))
                Text(detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        trailing()
    }
}

/** The address only helps to tell two TVs with the same name apart. */
@Composable
internal fun tapHint(host: String, hasTwin: Boolean) = if (hasTwin) host else stringResource(R.string.choose_tap)

private val previewSaved = SavedTv("b", "Bedroom", "192.168.1.21", label = "Kids’ room")
private val previewTvs = listOf(DiscoveredTv("Living Room", "192.168.1.20", null), DiscoveredTv("Bedroom", "192.168.1.21", null))

@Composable
private fun ChooseTvPreview(tvs: List<DiscoveredTv>, pairingWith: DiscoveredTv? = null, hasFailed: Boolean = false) = RemoteTheme {
    ChooseTvScreen(tvs, listOf(previewSaved), pairingWith, hasFailed, hasSearchedLong = true, onChoose = {}, onConnectAddress = {}, onCancel = {})
}

@Preview
@Composable
private fun WelcomePreview() = RemoteTheme { WelcomeScreen(isDenied = false, onFindTv = {}, onOpenSettings = {}) }

@Preview
@Composable
private fun WelcomeDeniedPreview() = RemoteTheme { WelcomeScreen(isDenied = true, onFindTv = {}, onOpenSettings = {}) }

@Preview
@Composable
private fun PhoneKeyPreview() = RemoteTheme { PhoneKeyScreen(onRetry = {}, onReplace = {}) }

@Preview
@Composable
private fun NewKeyPreview() = RemoteTheme { NewKeyDialog(onReplace = {}, onDismiss = {}) }

@Preview
@Composable
private fun ChooseTvFoundPreview() = ChooseTvPreview(previewTvs, pairingWith = previewTvs.first())

@Preview
@Composable
private fun ChooseTvNonePreview() = ChooseTvPreview(emptyList())

@Preview
@Composable
private fun ChooseTvFailedPreview() = ChooseTvPreview(previewTvs, hasFailed = true)
