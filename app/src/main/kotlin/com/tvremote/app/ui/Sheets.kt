package com.tvremote.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import com.tvremote.app.R
import com.tvremote.app.hasTwin
import com.tvremote.app.isNamedLike
import com.tvremote.core.ConnectionState
import com.tvremote.core.DiscoveredTv
import com.tvremote.core.Phase
import com.tvremote.core.SavedTv
import com.tvremote.core.TvType

@Composable
private fun SheetColumn(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = RemoteDimens.screenPadding)
            .padding(bottom = RemoteDimens.largeGap),
        verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap),
    ) {
        Text(title, style = MaterialTheme.typography.sheetTitle)
        content()
    }
}

@Composable
internal fun TvsSheet(
    tvs: List<SavedTv>,
    nearby: List<DiscoveredTv>,
    currentKey: String?,
    connection: ConnectionState,
    onChoose: (SavedTv) -> Unit,
    onDisconnect: () -> Unit,
    onRename: (SavedTv) -> Unit,
    onForget: (SavedTv) -> Unit,
    onAdd: () -> Unit,
) {
    SheetColumn(stringResource(R.string.tvs_title)) {
        Column(verticalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
            tvs.forEach { tv ->
                val status = if (tv.key == currentKey) statusText(connection) else null
                TvRow(
                    tv.title,
                    tv.type.label(status ?: listHint(tv.host.takeIf { tvs.hasTwin(tv) }, isNearby = tvs.canSee(tv, nearby))),
                    onClick = { onChoose(tv) },
                    isConnected = status != null && connection.isListening,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    TvOptions(
                        tv.title,
                        onRename = { onRename(tv) },
                        onDisconnect = onDisconnect.takeIf { status != null && connection.phase != Phase.IDLE },
                        onForget = { onForget(tv) },
                    )
                }
            }
            AddRow(stringResource(R.string.action_add_tv), onAdd)
        }
    }
}

/** Of TVs with the same name, only the address says which one it is. */
private fun List<SavedTv>.canSee(tv: SavedTv, nearby: List<DiscoveredTv>): Boolean {
    val isOnlyOne = count { it.type == tv.type && it.name == tv.name } == 1
    return nearby.any { tv.isNamedLike(it) && (isOnlyOne || it.host == tv.host) }
}

/** Does not say that a TV is off, because the search can also miss one. */
@Composable
private fun listHint(address: String?, isNearby: Boolean): String = when {
    !isNearby -> tapHint(address.orEmpty(), hasTwin = address != null)
    address == null -> stringResource(R.string.tv_nearby)
    else -> stringResource(R.string.tv_nearby_at, address)
}

@Composable
private fun TvOptions(tvName: String, onRename: () -> Unit, onDisconnect: (() -> Unit)?, onForget: () -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton({ isOpen = true }) {
            Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_tv_options, tvName), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        RemoteMenu(isOpen, { isOpen = false }) { closing ->
            MenuRow(R.drawable.ic_edit, R.string.action_rename, closing(onRename))
            if (onDisconnect != null) MenuRow(R.drawable.ic_tv_off, R.string.action_disconnect, closing(onDisconnect))
            MenuRow(R.drawable.ic_delete, R.string.action_forget, closing(onForget))
        }
    }
}

@Composable
private fun AddRow(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(RemoteDimens.rowCorner)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(null, pressEffect(shape), role = Role.Button, onClick = onClick)
            .heightIn(min = RemoteDimens.touchTarget)
            .padding(horizontal = RemoteDimens.padGap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap),
    ) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = null, Modifier.size(RemoteDimens.pillIcon), MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun RenameDialog(tv: SavedTv, onRename: (String) -> Unit, onDismiss: () -> Unit, isNameTaken: Boolean = false) {
    var name by rememberSaveable { mutableStateOf(tv.title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNameTaken) stringResource(R.string.name_taken_title) else stringResource(R.string.action_rename_tv, tv.title)) },
        text = {
            OutlinedTextField(
                name,
                { name = it },
                label = { Text(stringResource(R.string.rename_label)) },
                supportingText = { Text(stringResource(if (isNameTaken) R.string.name_taken_hint else R.string.rename_hint, tv.name)) },
                singleLine = true,
            )
        },
        confirmButton = { TextButton({ onRename(name) }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
internal fun ForgetDialog(tv: SavedTv, onForget: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.forget_title, tv.title)) },
        text = { Text(stringResource(R.string.forget_body)) },
        confirmButton = { TextButton(onForget) { Text(stringResource(R.string.action_forget)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
internal fun MicrophoneDialog(onOpenSettings: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.microphone_title)) },
        text = { Text(stringResource(R.string.microphone_body)) },
        confirmButton = { TextButton(onOpenSettings) { Text(stringResource(R.string.action_open_settings)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetPreview(content: @Composable () -> Unit) = RemoteTheme {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Surface(shape = BottomSheetDefaults.ExpandedShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                BottomSheetDefaults.DragHandle()
                content()
            }
        }
    }
}

@Preview
@Composable
private fun TvsSheetPreview() = SheetPreview {
    val tvs = listOf(previewTv, SavedTv("b", "Bedroom", "192.168.1.21"), SavedTv("c", "Kitchen", "192.168.1.30", type = TvType.APPLE_TV))
    TvsSheet(tvs, listOf(DiscoveredTv("Bedroom", "192.168.1.21", null)), previewTv.key, ConnectionState(Phase.CONNECTED), {}, {}, {}, {}, {})
}

@Preview
@Composable
private fun RenameDialogPreview() = RemoteTheme { RenameDialog(previewTv, {}, {}) }

@Preview
@Composable
private fun NameTakenDialogPreview() = RemoteTheme { RenameDialog(SavedTv("b", "R3G", "192.168.1.21"), {}, {}, isNameTaken = true) }

@Preview
@Composable
private fun ForgetDialogPreview() = RemoteTheme { ForgetDialog(previewTv, {}, {}) }

@Preview
@Composable
private fun MicrophoneDialogPreview() = RemoteTheme { MicrophoneDialog(onOpenSettings = {}, onDismiss = {}) }

private val previewTv = SavedTv("a", "R3G", "192.168.1.20", label = "Living Room")
