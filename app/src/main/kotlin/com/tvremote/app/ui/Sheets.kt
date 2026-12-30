package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.tvremote.androidtv.ConnectionState
import com.tvremote.androidtv.Phase
import com.tvremote.androidtv.SavedTv
import com.tvremote.app.R
import com.tvremote.app.Shortcut
import com.tvremote.app.completeLink
import com.tvremote.app.moved
import com.tvremote.app.readyShortcuts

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
        Text(title, style = MaterialTheme.typography.headlineSmall)
        content()
    }
}

/** [onSend] returns false when the TV did not get the text, which then stays for another try. */
@Composable
internal fun KeyboardSheet(onSend: (String) -> Boolean, onKey: (code: Int, isRepeat: Boolean) -> Boolean, firstText: String = "") {
    var text by rememberSaveable { mutableStateOf(firstText) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val send = { if (text.isNotEmpty() && onSend(text)) text = "" }
    SheetColumn(stringResource(R.string.keyboard_title)) {
        Text(stringResource(R.string.keyboard_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            text,
            { text = it },
            Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text(stringResource(R.string.keyboard_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
            LabeledKey(
                R.drawable.ic_backspace,
                R.string.action_delete_letter,
                { onKey(KeyEvent.KEYCODE_DEL, it) },
                Modifier.weight(1f),
                repeats = true,
            )
            WideButton(stringResource(R.string.action_send), send, Modifier.weight(1f), isEnabled = text.isNotEmpty())
        }
    }
}

@Composable
internal fun MoreSheet(onKey: (code: Int, isRepeat: Boolean) -> Boolean) {
    SheetColumn(stringResource(R.string.more_title)) {
        Text(stringResource(R.string.more_channels), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
            LabeledKey(R.drawable.ic_down, R.string.key_channel_down, { onKey(KeyEvent.KEYCODE_CHANNEL_DOWN, it) }, Modifier.weight(1f))
            LabeledKey(R.drawable.ic_up, R.string.key_channel_up, { onKey(KeyEvent.KEYCODE_CHANNEL_UP, it) }, Modifier.weight(1f))
        }
    }
}

@Composable
internal fun TvsSheet(
    tvs: List<SavedTv>,
    currentKey: String?,
    connection: ConnectionState,
    onChoose: (SavedTv) -> Unit,
    onRename: (SavedTv) -> Unit,
    onForget: (SavedTv) -> Unit,
    onAdd: () -> Unit,
) {
    SheetColumn(stringResource(R.string.tvs_title)) {
        tvs.forEach { tv ->
            TvRow(tv.title, if (tv.key == currentKey) statusText(connection) else tv.host, onClick = { onChoose(tv) }) {
                IconButton({ onRename(tv) }) { Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.action_rename_tv, tv.title)) }
                IconButton({ onForget(tv) }) { Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.action_forget_tv, tv.title)) }
            }
        }
        OutlinedButton(onAdd, Modifier.fillMaxWidth().heightIn(min = RemoteDimens.keyHeight)) {
            Text(stringResource(R.string.action_add_tv), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** [onEdit] gets a change instead of a finished list, so that quick taps cannot undo each other. */
@Composable
internal fun ShortcutsSheet(shortcuts: List<Shortcut>, onEdit: ((List<Shortcut>) -> List<Shortcut>) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var link by rememberSaveable { mutableStateOf("") }
    val suggestions = readyShortcuts - shortcuts.toSet()
    val canAdd = name.isNotBlank() && link.isNotBlank()
    val add = {
        val added = Shortcut(name.trim(), completeLink(link))
        onEdit { it - added + added }
        name = ""
        link = ""
    }
    SheetColumn(stringResource(R.string.shortcuts_title)) {
        Text(stringResource(R.string.shortcuts_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
        shortcuts.forEachIndexed { index, shortcut ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(shortcut.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton({ onEdit { it.moved(shortcut, by = -1) } }, enabled = index > 0) {
                    Icon(painterResource(R.drawable.ic_up), stringResource(R.string.action_move_up, shortcut.name))
                }
                IconButton({ onEdit { it.moved(shortcut, by = 1) } }, enabled = index < shortcuts.lastIndex) {
                    Icon(painterResource(R.drawable.ic_down), stringResource(R.string.action_move_down, shortcut.name))
                }
                IconButton({ onEdit { it - shortcut } }) {
                    Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.action_remove, shortcut.name))
                }
            }
        }
        if (suggestions.isNotEmpty()) {
            Text(stringResource(R.string.shortcuts_suggested), Modifier.padding(top = RemoteDimens.smallGap), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap)) {
                suggestions.forEach { app -> SuggestionChip({ onEdit { it - app + app } }, { Text(app.name) }) }
            }
        }
        Text(stringResource(R.string.shortcuts_custom), Modifier.padding(top = RemoteDimens.smallGap), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            name,
            { name = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.shortcuts_name)) },
            singleLine = true,
            // The keyboard hides the link field, "Next" brings it into view.
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        OutlinedTextField(
            link,
            { link = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.shortcuts_link)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (canAdd) add() else defaultKeyboardAction(ImeAction.Done) }),
        )
        WideButton(
            stringResource(R.string.action_add),
            add,
            isEnabled = canAdd,
        )
    }
}

@Composable
internal fun RenameDialog(tv: SavedTv, onRename: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(tv.title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_rename_tv, tv.title)) },
        text = {
            OutlinedTextField(
                name,
                { name = it },
                label = { Text(stringResource(R.string.shortcuts_name)) },
                supportingText = { Text(stringResource(R.string.rename_hint, tv.name)) },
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetPreview(content: @Composable () -> Unit) = RemoteTheme {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Surface(shape = BottomSheetDefaults.ExpandedShape, color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                BottomSheetDefaults.DragHandle()
                content()
            }
        }
    }
}

@Preview
@Composable
private fun KeyboardSheetPreview() = SheetPreview { KeyboardSheet(onSend = { true }, onKey = { _, _ -> true }, firstText = "lofi songs") }

@Preview
@Composable
private fun MoreSheetPreview() = SheetPreview { MoreSheet { _, _ -> true } }

@Preview
@Composable
private fun TvsSheetPreview() = SheetPreview {
    val tvs = listOf(previewTv, SavedTv("b", "Bedroom", "192.168.1.21"))
    TvsSheet(tvs, previewTv.key, ConnectionState(Phase.CONNECTED), {}, {}, {}, {})
}

@Preview
@Composable
private fun ShortcutsSheetPreview() = SheetPreview {
    ShortcutsSheet(readyShortcuts.take(3), onEdit = {})
}

@Preview
@Composable
private fun RenameDialogPreview() = RemoteTheme { RenameDialog(previewTv, {}, {}) }

@Preview
@Composable
private fun ForgetDialogPreview() = RemoteTheme { ForgetDialog(previewTv, {}, {}) }

private val previewTv = SavedTv("a", "R3G", "192.168.1.20", label = "Living Room")
