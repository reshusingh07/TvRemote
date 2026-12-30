package com.tvremote.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.tvremote.androidtv.DiscoveredTv
import com.tvremote.androidtv.PAIRING_CODE_LENGTH
import com.tvremote.app.R
import kotlinx.coroutines.flow.filter

@Composable
internal fun WelcomeScreen(asksPermission: Boolean, isDenied: Boolean, onFindTv: () -> Unit, onOpenSettings: () -> Unit) {
    ScreenColumn {
        Pad(PadMode.ARROWS, isLit = !isDenied, onPress = { _, _ -> true }, Modifier.clearAndSetSemantics {})
        Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.welcome_body), style = MaterialTheme.typography.bodyLarge)
        if (asksPermission) {
            Text(
                stringResource(if (isDenied) R.string.welcome_denied else R.string.welcome_permission),
                style = MaterialTheme.typography.bodyLarge,
                color = if (isDenied) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        WideButton(
            stringResource(if (isDenied) R.string.action_open_settings else R.string.action_find_tv),
            if (isDenied) onOpenSettings else onFindTv,
            Modifier.padding(top = RemoteDimens.gap),
        )
    }
}

@Composable
internal fun WideButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, isEnabled: Boolean = true) {
    Button(onClick, modifier.fillMaxWidth().heightIn(min = RemoteDimens.keyHeight), enabled = isEnabled) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun ChooseTvScreen(
    tvs: List<DiscoveredTv>,
    pairingWith: DiscoveredTv?,
    hasFailed: Boolean,
    hasSearchedLong: Boolean,
    onChoose: (DiscoveredTv) -> Unit,
    onConnectAddress: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var address by rememberSaveable { mutableStateOf("") }
    ScreenColumn {
        Text(stringResource(R.string.choose_title), style = MaterialTheme.typography.headlineMedium)
        if (hasFailed) Text(stringResource(R.string.choose_failed), color = MaterialTheme.colorScheme.error)
        tvs.forEach { tv ->
            val detail = if (tv == pairingWith) stringResource(R.string.choose_asking) else tv.host
            TvRow(tv.name, detail, onClick = { onChoose(tv) })
        }
        if (tvs.isEmpty() && hasSearchedLong) {
            Text(stringResource(R.string.choose_none_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.choose_none_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                stringResource(R.string.choose_address_title),
                Modifier.padding(top = RemoteDimens.largeGap),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(stringResource(R.string.choose_address_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                address,
                { address = it },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.choose_address_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            WideButton(stringResource(R.string.action_connect), { onConnectAddress(address) }, isEnabled = address.isNotBlank() && pairingWith == null)
        } else {
            Row(
                Modifier.padding(vertical = RemoteDimens.gap),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap),
            ) {
                CircularProgressIndicator(Modifier.size(RemoteDimens.progress), strokeWidth = RemoteDimens.progressStroke)
                Text(stringResource(R.string.choose_searching), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        TextButton(onCancel, Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_cancel)) }
    }
}

@Composable
internal fun TvRow(
    name: String,
    detail: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    Surface(
        onClick,
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RemoteDimens.rowCorner),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            Modifier.heightIn(min = RemoteDimens.rowHeight).padding(horizontal = RemoteDimens.screenPadding, vertical = RemoteDimens.gap),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap),
        ) {
            Icon(painterResource(R.drawable.ic_tv), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            trailing()
        }
    }
}

/** The TV shows 0-9 and A-F, so anything else is a slip. */
internal fun cleanCode(typed: String) = typed.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(PAIRING_CODE_LENGTH)

/** Sends by itself once the code is complete. */
@Composable
internal fun EnterCodeScreen(
    tvName: String,
    isWrong: Boolean,
    onCode: (String) -> Unit,
    onCancel: () -> Unit,
    code: TextFieldState = rememberTextFieldState(),
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(code) {
        snapshotFlow { code.text.toString() }.filter { it.length == PAIRING_CODE_LENGTH }.collect(onCode)
    }
    ScreenColumn {
        Text(stringResource(R.string.code_title, tvName), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.code_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val label = stringResource(R.string.code_label)
        BasicTextField(
            state = code,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = RemoteDimens.gap)
                .focusRequester(focus)
                .semantics { contentDescription = label },
            inputTransformation = {
                val clean = cleanCode(asCharSequence().toString())
                if (clean != asCharSequence().toString()) replace(0, length, clean)
            },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
            ),
            decorator = { field ->
                Box {
                    Box(Modifier.matchParentSize().alpha(0f)) { field() }
                    Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
                        repeat(PAIRING_CODE_LENGTH) {
                            CodeCell(code.text.getOrNull(it), isNext = it == code.text.length, isWrong, Modifier.weight(1f))
                        }
                    }
                }
            },
        )
        if (isWrong) Text(stringResource(R.string.code_wrong), color = MaterialTheme.colorScheme.error)
        TextButton(onCancel, Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_cancel)) }
    }
}

@Composable
private fun CodeCell(character: Char?, isNext: Boolean, isWrong: Boolean, modifier: Modifier = Modifier) {
    val color = when {
        isWrong -> MaterialTheme.colorScheme.error
        isNext -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    Box(
        modifier
            .heightIn(min = RemoteDimens.codeCellHeight)
            .border(RemoteDimens.codeCellBorder, color, RoundedCornerShape(RemoteDimens.codeCellCorner)),
        contentAlignment = Alignment.Center,
    ) {
        Text(character?.toString().orEmpty(), style = MaterialTheme.typography.headlineSmall)
    }
}

private val previewTvs = listOf(DiscoveredTv("Living Room", "192.168.1.20", null), DiscoveredTv("Bedroom", "192.168.1.21", null))

@Composable
private fun ChooseTvPreview(tvs: List<DiscoveredTv>, pairingWith: DiscoveredTv? = null, hasFailed: Boolean = false) = RemoteTheme {
    ChooseTvScreen(tvs, pairingWith, hasFailed, hasSearchedLong = true, onChoose = {}, onConnectAddress = {}, onCancel = {})
}

@Preview
@Composable
private fun WelcomePreview() = RemoteTheme { WelcomeScreen(asksPermission = true, isDenied = false, onFindTv = {}, onOpenSettings = {}) }

@Preview
@Composable
private fun WelcomeDeniedPreview() = RemoteTheme { WelcomeScreen(asksPermission = true, isDenied = true, onFindTv = {}, onOpenSettings = {}) }

@Preview
@Composable
private fun ChooseTvFoundPreview() = ChooseTvPreview(previewTvs, pairingWith = previewTvs.first())

@Preview
@Composable
private fun ChooseTvNonePreview() = ChooseTvPreview(emptyList())

@Preview
@Composable
private fun ChooseTvFailedPreview() = ChooseTvPreview(previewTvs, hasFailed = true)

@Preview
@Composable
private fun EnterCodePreview() = RemoteTheme { EnterCodeScreen("Living Room", isWrong = false, onCode = {}, onCancel = {}, TextFieldState("89C")) }

@Preview
@Composable
private fun EnterCodeWrongPreview() = RemoteTheme { EnterCodeScreen("Living Room", isWrong = true, onCode = {}, onCancel = {}, TextFieldState("89C853")) }
