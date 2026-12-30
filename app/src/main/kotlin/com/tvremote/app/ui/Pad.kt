package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.tvremote.app.R
import kotlin.math.abs
import kotlin.math.sign

internal enum class PadMode { ARROWS, SWIPE }

internal enum class PadKey(val code: Int, @StringRes val label: Int) {
    UP(KeyEvent.KEYCODE_DPAD_UP, R.string.key_up),
    DOWN(KeyEvent.KEYCODE_DPAD_DOWN, R.string.key_down),
    LEFT(KeyEvent.KEYCODE_DPAD_LEFT, R.string.key_left),
    RIGHT(KeyEvent.KEYCODE_DPAD_RIGHT, R.string.key_right),
    OK(KeyEvent.KEYCODE_DPAD_CENTER, R.string.key_ok),
}

private const val GLOW_ALPHA = 0.45f
private const val GLOW_LAYERS = 14

/** The light around the pad is the connection: lit when the TV listens, dark when it does not. */
@Composable
internal fun Pad(mode: PadMode, isLit: Boolean, onPress: (key: PadKey, isRepeat: Boolean) -> Boolean, modifier: Modifier = Modifier) {
    val light by animateFloatAsState(if (isLit) 1f else 0f, label = "light")
    Box(modifier.fillMaxWidth().padding(RemoteDimens.padGlow), contentAlignment = Alignment.Center) {
        when (mode) {
            PadMode.ARROWS -> Arrows(isLit, light, onPress)
            PadMode.SWIPE -> SwipePad(light, onPress)
        }
    }
}

@Composable
private fun Arrows(isLit: Boolean, light: Float, onPress: (key: PadKey, isRepeat: Boolean) -> Boolean) {
    val lamp = MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .size(RemoteDimens.padSize)
            .drawBehind {
                val outer = size.minDimension / 2 + RemoteDimens.padGlow.toPx()
                val edge = size.minDimension / 2 / outer
                drawCircle(
                    Brush.radialGradient(edge to lamp.copy(alpha = GLOW_ALPHA * light), 1f to lamp.copy(alpha = 0f), radius = outer),
                    radius = outer,
                )
            }
            .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape),
    ) {
        Arrow(PadKey.UP, R.drawable.ic_up, Alignment.TopCenter, onPress)
        Arrow(PadKey.DOWN, R.drawable.ic_down, Alignment.BottomCenter, onPress)
        Arrow(PadKey.LEFT, R.drawable.ic_left, AbsoluteAlignment.CenterLeft, onPress)
        Arrow(PadKey.RIGHT, R.drawable.ic_right, AbsoluteAlignment.CenterRight, onPress)
        Box(
            Modifier
                .size(RemoteDimens.okSize)
                .align(Alignment.Center)
                .clip(CircleShape)
                .background(if (isLit) lamp else MaterialTheme.colorScheme.surfaceContainerHigh)
                .pressable(repeats = false) { onPress(PadKey.OK, it) },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.key_ok),
                color = if (isLit) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}

@Composable
private fun BoxScope.Arrow(
    key: PadKey,
    @DrawableRes icon: Int,
    alignment: Alignment,
    onPress: (key: PadKey, isRepeat: Boolean) -> Boolean,
) {
    Box(
        Modifier
            .size(RemoteDimens.arrowSize)
            .align(alignment)
            .clip(CircleShape)
            .pressable(repeats = true) { onPress(key, it) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), stringResource(key.label), Modifier.size(RemoteDimens.arrowIcon))
    }
}

/** Turns a finger's path into arrow presses, one per [step] along the direction it mostly moves in. */
internal class SwipeSteps(private val step: Float) {
    private var x = 0f
    private var y = 0f

    fun move(dx: Float, dy: Float): List<PadKey> {
        x += dx
        y += dy
        val keys = mutableListOf<PadKey>()
        while (maxOf(abs(x), abs(y)) >= step) {
            // The other direction starts over, or a slightly slanted swipe would drift off the row.
            if (abs(x) >= abs(y)) {
                keys += if (x > 0) PadKey.RIGHT else PadKey.LEFT
                x -= step * sign(x)
                y = 0f
            } else {
                keys += if (y > 0) PadKey.DOWN else PadKey.UP
                y -= step * sign(y)
                x = 0f
            }
        }
        return keys
    }
}

@Composable
private fun SwipePad(light: Float, onPress: (key: PadKey, isRepeat: Boolean) -> Boolean) {
    val lamp = MaterialTheme.colorScheme.primary
    val latestOnPress by rememberUpdatedState(onPress)
    // Swipes belong to the screen reader when it is on, so it gets the arrows as actions.
    val arrows = (PadKey.entries - PadKey.OK).map { key ->
        CustomAccessibilityAction(stringResource(key.label)) { latestOnPress(key, false) }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(RemoteDimens.padSize)
            .drawBehind {
                // Stacked outlines, because Compose has no blurred shadow for older Android versions.
                val step = RemoteDimens.padGlow.toPx() / GLOW_LAYERS
                repeat(GLOW_LAYERS) { layer ->
                    val spread = step * (layer + 1)
                    drawRoundRect(
                        lamp.copy(alpha = GLOW_ALPHA * light / GLOW_LAYERS),
                        topLeft = Offset(-spread, -spread),
                        size = Size(size.width + 2 * spread, size.height + 2 * spread),
                        cornerRadius = CornerRadius(RemoteDimens.touchpadCorner.toPx() + spread),
                    )
                }
            }
            .clip(RoundedCornerShape(RemoteDimens.touchpadCorner))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .pointerInput(Unit) {
                var steps = SwipeSteps(RemoteDimens.swipeStep.toPx())
                var isRepeat = false
                detectDragGestures(
                    onDragStart = {
                        steps = SwipeSteps(RemoteDimens.swipeStep.toPx())
                        isRepeat = false
                    },
                ) { change, moved ->
                    change.consume()
                    steps.move(moved.x, moved.y).forEach {
                        latestOnPress(it, isRepeat)
                        isRepeat = true
                    }
                }
            }
            .pressable(repeats = false) { latestOnPress(PadKey.OK, it) }
            .semantics { customActions = arrows },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.touchpad_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview
@Composable
private fun ArrowsLitPreview() = RemoteTheme { Pad(PadMode.ARROWS, isLit = true, onPress = { _, _ -> true }) }

@Preview
@Composable
private fun ArrowsDarkPreview() = RemoteTheme { Pad(PadMode.ARROWS, isLit = false, onPress = { _, _ -> true }) }

@Preview
@Composable
private fun SwipePadPreview() = RemoteTheme { Pad(PadMode.SWIPE, isLit = true, onPress = { _, _ -> true }) }
