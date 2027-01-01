package com.tvremote.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import com.tvremote.app.R
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal const val IDLE_MILLIS = 10_000L

/** Only watches, so it cannot delay or take away a touch. A finger that rests on the screen is not idle. */
@Composable
private fun Modifier.onIdleChange(onChange: (isIdle: Boolean) -> Unit): Modifier {
    var touches by remember { mutableIntStateOf(0) }
    var isTouched by remember { mutableStateOf(false) }
    // Not timed in pointerInput, which only starts to run at the first touch.
    LaunchedEffect(Unit) {
        snapshotFlow { touches to isTouched }.collectLatest { (_, isHeld) ->
            onChange(false)
            if (!isHeld) {
                delay(IDLE_MILLIS)
                onChange(true)
            }
        }
    }
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touches++
            isTouched = true
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
            isTouched = false
        }
    }
}

/** [content] gets at least the height of the screen, and scrolls when large text or a small phone needs more. */
@Composable
internal fun ScreenSurface(
    sidePadding: Dp = RemoteDimens.screenPadding,
    ambient: Ambient = Ambient.OFF,
    content: @Composable (Modifier) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var isIdle by remember { mutableStateOf(false) }
    Surface(
        Modifier.fillMaxSize().onIdleChange { isIdle = it },
        color = if (ambient == Ambient.OFF) colors.background else AmbientColors.background,
        contentColor = colors.onBackground,
    ) {
        if (ambient != Ambient.OFF) AmbientLight(isMoving = ambient == Ambient.MOVING && !isIdle)
        val scroll = rememberScrollState()
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            content(
                Modifier
                    .widthIn(max = RemoteDimens.maxContentWidth)
                    .fillMaxHeight()
                    // Scrolling takes the touch away from a key once the finger slides, so only where there is something to scroll.
                    .verticalScroll(scroll, enabled = scroll.maxValue > 0)
                    .padding(horizontal = sidePadding, vertical = RemoteDimens.smallGap),
            )
        }
    }
}

@Composable
internal fun ScreenColumn(
    sidePadding: Dp = RemoteDimens.screenPadding,
    ambient: Ambient = Ambient.OFF,
    content: @Composable ColumnScope.() -> Unit,
) = ScreenSurface(sidePadding, ambient) { modifier ->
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
    lightsPress: Boolean = true,
) = PressEffect(shape, light, pressedScale, lightsPress)

/**
 * A press on the TV. Holding sends more presses instead of one long one, so losing the connection halfway
 * cannot leave a key stuck down on the TV. [onPress] returns false when the TV did not get it, which ends the repeating.
 * With [onHold], holding keeps the key down on the TV instead. It always ends with false, also when the key disappears.
 */
@Composable
internal fun Modifier.pressable(
    repeats: Boolean,
    effect: PressEffect,
    onHold: ((isHeld: Boolean) -> Unit)? = null,
    onPress: (isRepeat: Boolean) -> Boolean,
): Modifier {
    val interactions = remember { MutableInteractionSource() }
    val isPressed by interactions.collectIsPressedAsState()
    var isHeld by remember { mutableStateOf(false) }
    val latestOnPress by rememberUpdatedState(onPress)
    val latestOnHold by rememberUpdatedState(onHold)
    if (isHeld && onHold != null) {
        DisposableEffect(Unit) {
            latestOnHold?.invoke(true)
            onDispose { latestOnHold?.invoke(false) }
        }
    }
    LaunchedEffect(isHeld, isPressed) {
        if (isHeld && isPressed) {
            if (onHold != null) awaitCancellation()
            do delay(REPEAT_MILLIS) while (latestOnPress(true))
        }
        isHeld = false
    }
    return combinedClickable(
        interactionSource = interactions,
        indication = null,
        role = Role.Button,
        hapticFeedbackEnabled = false,
        onLongClick = when {
            onHold != null -> ({ isHeld = true })
            repeats -> ({ isHeld = latestOnPress(false) })
            else -> null
        },
        onClick = { latestOnPress(false) },
    ).indication(interactions, effect)
}

@Composable
internal fun RemoteKey(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onPress: (isRepeat: Boolean) -> Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(RemoteDimens.keyCorner),
    glass: Glass? = GlassColors.key,
    base: Color? = null,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    iconSize: Dp = RemoteDimens.keyIcon,
    repeats: Boolean = false,
) {
    Box(
        modifier
            .heightIn(min = RemoteDimens.touchTarget)
            .clip(shape)
            .pressable(repeats, pressEffect(shape, light = tint.copy(alpha = LIGHT_ALPHA)), onPress = onPress)
            .then(if (glass == null) Modifier else Modifier.glass(shape, glass, base ?: glass.base)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(iconSize), tint)
    }
}

/** For places that cannot grow: large text gets as large as fits. */
@Composable
internal fun FittingLabel(text: String, style: TextStyle, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    style = style,
    textAlign = TextAlign.Center,
    autoSize = TextAutoSize.StepBased(minFontSize = with(LocalDensity.current) { RemoteDimens.smallestLabel.toSp() }, maxFontSize = style.fontSize),
    maxLines = 1,
)

@Preview
@Composable
private fun KeyPreview() = RemoteTheme {
    RemoteKey(R.drawable.ic_home, R.string.key_home, { true }, Modifier.size(RemoteDimens.keyHeight))
}
