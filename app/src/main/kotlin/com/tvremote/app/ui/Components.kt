package com.tvremote.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import com.tvremote.app.R
import kotlinx.coroutines.delay

/** Scrolls when large text or a small phone leaves too little room. */
@Composable
internal fun ScreenColumn(
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(RemoteDimens.gap),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = RemoteDimens.maxContentWidth)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = RemoteDimens.screenPadding, vertical = RemoteDimens.gap),
                verticalArrangement = verticalArrangement,
                content = content,
            )
        }
    }
}

private const val REPEAT_MILLIS = 120L

/**
 * A press on the TV. Holding sends more presses instead of one long one, so losing the connection halfway
 * cannot leave a key stuck down on the TV. [onPress] returns false when the TV did not get it, which ends the repeating.
 */
@Composable
internal fun Modifier.pressable(repeats: Boolean, onPress: (isRepeat: Boolean) -> Boolean): Modifier {
    val interactions = remember { MutableInteractionSource() }
    val isPressed by interactions.collectIsPressedAsState()
    var isHeld by remember { mutableStateOf(false) }
    val latestOnPress by rememberUpdatedState(onPress)
    LaunchedEffect(isHeld, isPressed) {
        if (isHeld && isPressed) {
            do delay(REPEAT_MILLIS) while (latestOnPress(true))
        }
        isHeld = false
    }
    return combinedClickable(
        interactionSource = interactions,
        indication = ripple(),
        role = Role.Button,
        hapticFeedbackEnabled = false,
        onLongClick = if (repeats) ({ isHeld = latestOnPress(false) }) else null,
        onClick = { latestOnPress(false) },
    )
}

@Composable
internal fun RemoteKey(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onPress: (isRepeat: Boolean) -> Boolean,
    modifier: Modifier = Modifier,
    repeats: Boolean = false,
) {
    Box(
        modifier
            .heightIn(min = RemoteDimens.keyHeight)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .pressable(repeats, onPress),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), stringResource(label))
    }
}

@Composable
internal fun LabeledKey(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onPress: (isRepeat: Boolean) -> Boolean,
    modifier: Modifier = Modifier,
    repeats: Boolean = false,
) {
    Box(
        modifier
            .heightIn(min = RemoteDimens.keyHeight)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .pressable(repeats, onPress),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.padding(horizontal = RemoteDimens.gap),
            horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(icon), contentDescription = null)
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Preview
@Composable
private fun KeysPreview() = RemoteTheme {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
        RemoteKey(R.drawable.ic_home, R.string.key_home, { true }, Modifier.weight(1f))
        LabeledKey(R.drawable.ic_backspace, R.string.action_delete_letter, { true }, Modifier.weight(1f))
    }
}
