package com.tvremote.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import com.tvremote.app.R
import kotlinx.coroutines.delay

/** [content] gets at least the height of the screen, and scrolls when large text or a small phone needs more. */
@Composable
internal fun ScreenSurface(content: @Composable (Modifier) -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            content(
                Modifier
                    .widthIn(max = RemoteDimens.maxContentWidth)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = RemoteDimens.screenPadding, vertical = RemoteDimens.smallGap),
            )
        }
    }
}

@Composable
internal fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) = ScreenSurface { modifier ->
    Column(modifier, verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap), content = content)
}

private const val REPEAT_MILLIS = 120L
private const val PRESSED_SCALE = 0.94f
private const val LIGHT_ALPHA = 0.12f

@Composable
internal fun pressEffect(
    shape: Shape,
    light: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = LIGHT_ALPHA),
    pressedScale: Float = PRESSED_SCALE,
) = PressEffect(shape, light, pressedScale)

/**
 * A press on the TV. Holding sends more presses instead of one long one, so losing the connection halfway
 * cannot leave a key stuck down on the TV. [onPress] returns false when the TV did not get it, which ends the repeating.
 */
@Composable
internal fun Modifier.pressable(repeats: Boolean, effect: PressEffect, onPress: (isRepeat: Boolean) -> Boolean): Modifier {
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
        indication = effect,
        role = Role.Button,
        hapticFeedbackEnabled = false,
        onLongClick = if (repeats) ({ isHeld = latestOnPress(false) }) else null,
        onClick = { latestOnPress(false) },
    )
}

/** A raised key: its edge catches light from above. */
@Composable
internal fun Modifier.keySurface(shape: Shape, color: Color = MaterialTheme.colorScheme.surfaceContainer): Modifier {
    val edge = MaterialTheme.colorScheme.outlineVariant
    return background(color, shape).border(RemoteDimens.edge, Brush.verticalGradient(listOf(edge, color)), shape)
}

@Composable
internal fun RemoteKey(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onPress: (isRepeat: Boolean) -> Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(RemoteDimens.keyCorner),
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    tint: Color = contentColorFor(color),
    iconSize: Dp = RemoteDimens.keyIcon,
) {
    Box(
        modifier
            .heightIn(min = RemoteDimens.touchTarget)
            .clip(shape)
            .pressable(repeats = false, pressEffect(shape, light = tint.copy(alpha = LIGHT_ALPHA)), onPress)
            .keySurface(shape, color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(iconSize), tint)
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
    val shape = RoundedCornerShape(RemoteDimens.keyCorner)
    Box(
        modifier
            .heightIn(min = RemoteDimens.keyHeight)
            .clip(shape)
            .pressable(repeats, pressEffect(shape), onPress)
            .keySurface(shape),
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

internal class RockerEnd(
    @param:DrawableRes val icon: Int,
    @param:StringRes val label: Int,
    val onPress: (isRepeat: Boolean) -> Boolean,
)

/** Two keys in one body, with [content] between them. */
@Composable
internal fun Rocker(up: RockerEnd, down: RockerEnd, repeats: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(RemoteDimens.rockerCorner)
    Column(
        modifier.heightIn(min = RemoteDimens.rockerHeight).clip(shape).keySurface(shape),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RockerKey(up, repeats)
        content()
        RockerKey(down, repeats)
    }
}

@Composable
private fun RockerKey(end: RockerEnd, repeats: Boolean) {
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = RemoteDimens.keyHeight)
            .pressable(repeats, pressEffect(RoundedCornerShape(RemoteDimens.rockerCorner)), end.onPress),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(end.icon), stringResource(end.label))
    }
}

/** A letter instead of the app's logo, which belongs to its maker. */
@Composable
internal fun AppBadge(name: String) {
    val color = MaterialTheme.colorScheme.primaryContainer
    Box(
        Modifier
            .clearAndSetSemantics {}
            .heightIn(min = RemoteDimens.appBadge)
            .widthIn(min = RemoteDimens.appBadge)
            .background(color, RoundedCornerShape(RemoteDimens.appBadgeCorner)),
        contentAlignment = Alignment.Center,
    ) {
        Text(name.firstLetter(), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
    }
}

/** Also right for names that start with an emoji, which takes two characters. */
internal fun String.firstLetter(): String = trim().let { if (it.isEmpty()) "" else it.take(Character.charCount(it.codePointAt(0))).uppercase() }

@Preview
@Composable
private fun KeysPreview() = RemoteTheme {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RemoteDimens.gap)) {
        RemoteKey(R.drawable.ic_home, R.string.key_home, { true }, Modifier.size(RemoteDimens.keyHeight))
        LabeledKey(R.drawable.ic_backspace, R.string.action_delete_letter, { true }, Modifier.weight(1f))
        AppBadge("YouTube")
    }
}

@Preview
@Composable
private fun RockerPreview() = RemoteTheme {
    Rocker(
        RockerEnd(R.drawable.ic_up, R.string.key_channel_up) { true },
        RockerEnd(R.drawable.ic_down, R.string.key_channel_down) { true },
        repeats = false,
        Modifier.widthIn(max = RemoteDimens.rockerWidth),
    ) { Text(stringResource(R.string.channel), style = MaterialTheme.typography.labelMedium) }
}
