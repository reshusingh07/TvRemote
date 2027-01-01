package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import com.tvremote.app.R
import com.tvremote.core.AtvStatus
import com.tvremote.core.ConnectionState
import com.tvremote.core.Phase
import com.tvremote.core.TextBox
import com.tvremote.core.TvType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val REPORT_MILLIS = 500L
private const val MOST_DELETES = 32

/** What is typed here shows up in [box] on the TV right away. [onType] and [onKey] return false when the TV did not get it. */
@Composable
internal fun KeyboardScreen(
    tvName: String,
    connection: ConnectionState,
    padMode: PadMode,
    actions: RemoteActions,
    box: TextBox,
    onType: (String) -> Boolean,
    onKey: (code: Int) -> Boolean,
    onNavigate: () -> Unit,
    tvAddress: String? = null,
    type: TvType = TvType.ANDROID_TV,
) {
    BackHandler(onBack = onNavigate)
    val text = rememberTextFieldState(box.text)
    val isApple = type == TvType.APPLE_TV
    val mirror = remember(text) { TextMirror(text, replacesAll = isApple) }
    val latestBox by rememberUpdatedState(box)
    val latestOnType by rememberUpdatedState(onType)
    val latestOnKey by rememberUpdatedState { code: Int ->
        if (isApple && code == KeyEvent.KEYCODE_ENTER) {
            // It has no such key. The results are reached with the arrows.
            onNavigate()
            true
        } else {
            onKey(code)
        }
    }
    LaunchedEffect(mirror) { mirror.run({ latestBox }, { latestOnType(it) }, { latestOnKey(it) }) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    ScreenSurface(RemoteDimens.remotePadding, Ambient.MOVING) { modifier ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            Header(tvName, connection, padMode, actions, tvAddress)
            TypedText(text, onEnter = mirror::enter, Modifier.weight(1f).focusRequester(focus))
            OutlinePill(R.drawable.ic_remote, R.string.action_navigate, onNavigate)
        }
    }
}

@Composable
private fun TypedText(text: TextFieldState, onEnter: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.headlineLarge
    BasicTextField(
        text,
        modifier.fillMaxWidth().padding(vertical = RemoteDimens.largeGap),
        textStyle = style.copy(color = colors.onSurface),
        // The TV gets every correction as deleted and new letters, so the keyboard should not make its own.
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
        onKeyboardAction = { onEnter() },
        lineLimits = TextFieldLineLimits.SingleLine,
        cursorBrush = SolidColor(colors.primary),
        decorator = { field ->
            Box {
                if (text.text.isEmpty()) Text(stringResource(R.string.keyboard_hint), color = colors.outline, style = style)
                field()
            }
        },
    )
}

@Composable
internal fun OutlinePill(@DrawableRes icon: Int, @StringRes text: Int, onClick: () -> Unit) = OutlinedButton(
    onClick,
    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
    border = BorderStroke(RemoteDimens.edge, MaterialTheme.colorScheme.outlineVariant),
) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(RemoteDimens.pillIcon))
    Text(stringResource(text), Modifier.padding(start = RemoteDimens.gap))
}

/**
 * Keeps [text] and the box on the TV the same, whichever of them changes. A TV garbles text that follows a delete
 * too quickly, so each step waits for the TV to report the last one, and starts from what the TV reported.
 * With [replacesAll] every step sends the whole text instead.
 */
private class TextMirror(private val text: TextFieldState, private val replacesAll: Boolean) {
    private var isEntered by mutableStateOf(false)

    /** Sent once the TV has all the text. */
    fun enter() {
        isEntered = true
    }

    suspend fun run(box: () -> TextBox, onType: (String) -> Boolean, onKey: (code: Int) -> Boolean) {
        var report = box()
        var onTv = report.text
        fun typed() = text.text.toString()
        fun follow() {
            if (typed() != onTv) text.setTextAndPlaceCursorAtEnd(onTv)
        }
        while (true) {
            snapshotFlow { typed() != onTv || box() != report || isEntered }.first { it }
            if (box() != report) {
                val isPhoneIdle = typed() == onTv
                report = box()
                onTv = report.text
                if (isPhoneIdle) follow()
                continue
            }
            val target = typed()
            if (target == onTv) {
                isEntered = false
                onKey(KeyEvent.KEYCODE_ENTER)
                continue
            }
            val kept = onTv.commonPrefixWith(target).length
            val deletes = if (replacesAll) 0 else onTv.codePointCount(kept, onTv.length).coerceAtMost(MOST_DELETES)
            val next = if (deletes > 0) onTv.take(onTv.offsetByCodePoints(onTv.length, -deletes)) else target
            val isSent = if (deletes > 0) (1..deletes).all { onKey(KeyEvent.KEYCODE_DEL) } else onType(if (replacesAll) target else target.drop(kept))
            if (!isSent) {
                isEntered = false
                follow()
                continue
            }
            withTimeoutOrNull(REPORT_MILLIS) { snapshotFlow(box).first { it != report && it.text == next } }
            // Some TV apps do not report changes.
            val isReported = box() != report
            report = box()
            onTv = if (isReported) report.text else next
            // The TV app has its own idea of the text, and sending it again would not end.
            if (onTv != next && typed() == target) follow()
        }
    }
}

@Composable
private fun KeyboardPreview(text: String) = RemoteTheme {
    val box = TextBox(counter = 1, label = "Search", text)
    val status = AtvStatus(ready = true, poweredOn = true, textBox = box)
    KeyboardScreen("Living Room", ConnectionState(Phase.CONNECTED, status), PadMode.SWIPE, RemoteActions(), box, { true }, { true }, {})
}

@Preview
@Composable
private fun KeyboardEmptyPreview() = KeyboardPreview("")

@Preview
@Composable
private fun KeyboardTypedPreview() = KeyboardPreview("lofi girl")
