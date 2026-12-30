package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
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

private const val MORPH_MILLIS = 300
private const val OK_FRACTION = 0.36f
private const val ARROW_LIGHT_ALPHA = 0.22f

/** A quarter of a circle is this wide and half as high as the circle: the sine of 45 degrees. */
private const val QUARTER_WIDTH = 0.7071f
private const val QUARTER_DEGREES = 90f

/** The part of a circle that belongs to one arrow, as a shape that fills its own rectangle. */
private enum class Quarter(private val startDegrees: Float) : Shape {
    TOP(225f), LEFT(135f), RIGHT(315f), BOTTOM(45f);

    private val isWide get() = this == TOP || this == BOTTOM

    val fractionOfWidth get() = if (isWide) QUARTER_WIDTH else 0.5f
    val fractionOfHeight get() = if (isWide) 0.5f else QUARTER_WIDTH

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val center = when (this) {
            TOP -> Offset(size.width / 2, size.height)
            LEFT -> Offset(size.width, size.height / 2)
            RIGHT -> Offset(0f, size.height / 2)
            BOTTOM -> Offset(size.width / 2, 0f)
        }
        val path = Path().apply {
            moveTo(center.x, center.y)
            arcTo(Rect(center, radius = if (isWide) size.height else size.width), startDegrees, QUARTER_DEGREES, forceMoveTo = false)
            close()
        }
        return Outline.Generic(path)
    }
}

/** Its body changes between a circle and a rounded rectangle. Only one set of controls exists at any time. */
@Composable
internal fun Pad(mode: PadMode, onPress: (key: PadKey, isRepeat: Boolean) -> Boolean, modifier: Modifier = Modifier) {
    val stretch = animateFloatAsState(if (mode == PadMode.SWIPE) 1f else 0f, tween(MORPH_MILLIS), label = "stretch")
    val colors = MaterialTheme.colorScheme
    val body = Brush.verticalGradient(listOf(colors.surfaceContainerHigh, colors.surfaceContainer))
    Box(
        modifier.drawBehind {
            val circle = size.minDimension
            val bodySize = Size(lerp(circle, size.width, stretch.value), circle)
            val corner = CornerRadius(lerp(circle / 2, RemoteDimens.touchpadCorner.toPx(), stretch.value))
            val topLeft = Offset((size.width - bodySize.width) / 2, (size.height - circle) / 2)
            drawRoundRect(body, topLeft, bodySize, corner)
            drawRoundRect(colors.outlineVariant, topLeft, bodySize, corner, Stroke(RemoteDimens.edge.toPx()))
        },
        contentAlignment = Alignment.Center,
    ) {
        when (mode) {
            PadMode.ARROWS -> Arrows(onPress, Modifier.graphicsLayer { alpha = 1f - stretch.value })
            PadMode.SWIPE -> SwipePad(onPress, Modifier.graphicsLayer { alpha = stretch.value })
        }
    }
}

@Composable
private fun Arrows(onPress: (key: PadKey, isRepeat: Boolean) -> Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true)) {
        Arrow(PadKey.UP, R.drawable.ic_up, Quarter.TOP, Alignment.TopCenter, onPress)
        Arrow(PadKey.LEFT, R.drawable.ic_left, Quarter.LEFT, AbsoluteAlignment.CenterLeft, onPress)
        Arrow(PadKey.RIGHT, R.drawable.ic_right, Quarter.RIGHT, AbsoluteAlignment.CenterRight, onPress)
        Arrow(PadKey.DOWN, R.drawable.ic_down, Quarter.BOTTOM, Alignment.BottomCenter, onPress)
        Box(
            Modifier
                .fillMaxSize(OK_FRACTION)
                .align(Alignment.Center)
                .drawBehind { drawCircle(colors.background, size.minDimension / 2 + RemoteDimens.okWell.toPx()) }
                .clip(CircleShape)
                .pressable(repeats = false, pressEffect(CircleShape)) { onPress(PadKey.OK, it) }
                .background(colors.primaryContainer)
                .border(RemoteDimens.edge, colors.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.key_ok), color = colors.onPrimaryContainer, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

/** Every point of the ring belongs to an arrow, so a thumb that is slightly off still hits one. */
@Composable
private fun BoxScope.Arrow(
    key: PadKey,
    @DrawableRes icon: Int,
    quarter: Quarter,
    alignment: Alignment,
    onPress: (key: PadKey, isRepeat: Boolean) -> Boolean,
) {
    val light = MaterialTheme.colorScheme.primary.copy(alpha = ARROW_LIGHT_ALPHA)
    Box(
        Modifier
            .fillMaxWidth(quarter.fractionOfWidth)
            .fillMaxHeight(quarter.fractionOfHeight)
            .align(alignment)
            .clip(quarter)
            .pressable(repeats = true, pressEffect(quarter, light, pressedScale = 1f)) { onPress(key, it) }
            .padding(RemoteDimens.arrowInset),
        contentAlignment = alignment,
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
private fun SwipePad(onPress: (key: PadKey, isRepeat: Boolean) -> Boolean, modifier: Modifier) {
    val latestOnPress by rememberUpdatedState(onPress)
    // Swipes belong to the screen reader when it is on, so it gets the arrows as actions.
    val arrows = (PadKey.entries - PadKey.OK).map { key ->
        CustomAccessibilityAction(stringResource(key.label)) { latestOnPress(key, false) }
    }
    val shape = RoundedCornerShape(RemoteDimens.touchpadCorner)
    Column(
        modifier
            .fillMaxSize()
            .clip(shape)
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
            .pressable(repeats = false, pressEffect(shape, pressedScale = 1f)) { latestOnPress(PadKey.OK, it) }
            .semantics { customActions = arrows },
        verticalArrangement = Arrangement.spacedBy(RemoteDimens.gap, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(R.drawable.ic_touchpad),
            contentDescription = null,
            Modifier.size(RemoteDimens.touchpadIcon),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            stringResource(R.string.touchpad_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Preview
@Composable
private fun ArrowsPreview() = RemoteTheme { Pad(PadMode.ARROWS, { _, _ -> true }, Modifier.fillMaxWidth().height(RemoteDimens.padMax)) }

@Preview
@Composable
private fun SwipePadPreview() = RemoteTheme { Pad(PadMode.SWIPE, { _, _ -> true }, Modifier.fillMaxWidth().height(RemoteDimens.padMax)) }
