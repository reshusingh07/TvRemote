package com.tvremote.app.ui

import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import com.tvremote.app.R
import kotlin.math.abs
import kotlinx.coroutines.launch

internal enum class PadMode { ARROWS, SWIPE }

internal enum class PadKey(val code: Int, @StringRes val label: Int) {
    UP(KeyEvent.KEYCODE_DPAD_UP, R.string.key_up),
    DOWN(KeyEvent.KEYCODE_DPAD_DOWN, R.string.key_down),
    LEFT(KeyEvent.KEYCODE_DPAD_LEFT, R.string.key_left),
    RIGHT(KeyEvent.KEYCODE_DPAD_RIGHT, R.string.key_right),
    OK(KeyEvent.KEYCODE_DPAD_CENTER, R.string.key_ok),
}

internal const val MORPH_MILLIS = 300
private const val OK_FRACTION = 0.4f
private const val ARROW_LIGHT_ALPHA = 0.12f

/** How far the dot goes for each step of the finger. */
private const val DOT_SPEED = 0.7f
private const val HINT_BIAS = 0.393f

/** A quarter of a circle is this wide and half as high as the circle: the sine of 45 degrees. */
private const val QUARTER_WIDTH = 0.7071f
private const val QUARTER_DEGREES = 90f

/** The part of a circle that belongs to one arrow, as a shape that fills its own rectangle. */
private enum class Quarter(private val startDegrees: Float) : Shape {
    TOP(225f), LEFT(135f), RIGHT(315f), BOTTOM(45f);

    private val isWide get() = this == TOP || this == BOTTOM

    /** From a chevron that points up. */
    val chevronDegrees get() = startDegrees + QUARTER_DEGREES / 2 + QUARTER_DEGREES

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
internal fun Pad(
    mode: PadMode,
    onPress: (key: PadKey, isRepeat: Boolean) -> Boolean,
    onHold: (key: PadKey, isHeld: Boolean) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val stretch = animateFloatAsState(if (mode == PadMode.SWIPE) 1f else 0f, tween(MORPH_MILLIS), label = "stretch")
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.drawBehind {
            val amount = stretch.value
            val edge = lerp(RemoteDimens.circleEdge, RemoteDimens.edge, amount).toPx()
            val circle = size.minDimension
            val bodySize = Size(
                lerp(circle, size.width - 2 * RemoteDimens.touchpadInset.toPx(), amount) - edge,
                lerp(circle, size.height, amount) - edge,
            )
            val corner = CornerRadius(lerp(circle / 2, RemoteDimens.touchpadCorner.toPx(), amount) - edge / 2)
            val topLeft = Offset((size.width - bodySize.width) / 2, (size.height - bodySize.height) / 2)
            drawRoundRect(colors.surfaceContainer, topLeft, bodySize, corner)
            drawRoundRect(PadColors.edge, topLeft, bodySize, corner, Stroke(edge))
        },
        contentAlignment = Alignment.Center,
    ) {
        when (mode) {
            PadMode.ARROWS -> Arrows(onPress, Modifier.graphicsLayer { alpha = 1f - stretch.value })
            PadMode.SWIPE -> SwipePad(onPress, onHold, Modifier.graphicsLayer { alpha = stretch.value })
        }
    }
}

@Composable
private fun Arrows(onPress: (key: PadKey, isRepeat: Boolean) -> Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val ok = stringResource(R.string.key_ok)
    Box(modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true)) {
        Arrow(PadKey.UP, Quarter.TOP, Alignment.TopCenter, onPress)
        Arrow(PadKey.LEFT, Quarter.LEFT, AbsoluteAlignment.CenterLeft, onPress)
        Arrow(PadKey.RIGHT, Quarter.RIGHT, AbsoluteAlignment.CenterRight, onPress)
        Arrow(PadKey.DOWN, Quarter.BOTTOM, Alignment.BottomCenter, onPress)
        Box(
            Modifier
                .fillMaxSize(OK_FRACTION)
                .align(Alignment.Center)
                .clip(CircleShape)
                .pressable(repeats = false, pressEffect(CircleShape)) { onPress(PadKey.OK, it) }
                .semantics { contentDescription = ok }
                .background(colors.outlineVariant)
                .border(RemoteDimens.circleEdge, PadColors.edge, CircleShape),
        )
    }
}

private fun DrawScope.drawChevron(degrees: Float, color: Color) = rotate(degrees) {
    val reach = RemoteDimens.arrowReach.toPx()
    val chevron = Path().apply {
        moveTo(center.x - reach, center.y + reach / 2)
        lineTo(center.x, center.y - reach / 2)
        lineTo(center.x + reach, center.y + reach / 2)
    }
    drawPath(chevron, color, style = Stroke(RemoteDimens.arrowStroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Every point of the ring belongs to an arrow, so a thumb that is slightly off still hits one. */
@Composable
private fun BoxScope.Arrow(
    key: PadKey,
    quarter: Quarter,
    alignment: Alignment,
    onPress: (key: PadKey, isRepeat: Boolean) -> Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val light = colors.onSurface.copy(alpha = ARROW_LIGHT_ALPHA)
    val label = stringResource(key.label)
    Box(
        Modifier
            .fillMaxWidth(quarter.fractionOfWidth)
            .fillMaxHeight(quarter.fractionOfHeight)
            .align(alignment)
            .clip(quarter)
            .pressable(repeats = true, pressEffect(quarter, light, pressedScale = 1f)) { onPress(key, it) }
            .semantics { contentDescription = label }
            .padding(RemoteDimens.arrowInset),
        contentAlignment = alignment,
    ) {
        Box(Modifier.size(RemoteDimens.arrowIcon).drawBehind { drawChevron(quarter.chevronDegrees, colors.outlineVariant) })
    }
}

/** Decides which arrow a moving finger means. Only its first movement and a clear turn count, not how far it goes. */
internal class SwipeDirection(private val turnDistance: Float) {
    private var key: PadKey? = null
    private var x = 0f
    private var y = 0f

    /** The arrow to press for this movement, or null when the finger just carries on. */
    fun move(dx: Float, dy: Float): PadKey? {
        x += dx
        y += dy
        val along = maxOf(abs(x), abs(y))
        val across = minOf(abs(x), abs(y))
        if (key != null && along < turnDistance) return null
        val next = when {
            abs(x) >= abs(y) -> if (x > 0) PadKey.RIGHT else PadKey.LEFT
            else -> if (y > 0) PadKey.DOWN else PadKey.UP
        }
        // Without this, a slanted swipe would flip between two arrows.
        val isClear = key == null || along >= across * CLEAR_TURN
        x = 0f
        y = 0f
        if (next == key || !isClear) return null
        key = next
        return next
    }
}

private const val CLEAR_TURN = 1.5f

/** How long a resting finger waits before each further press. The last one goes on until the finger lifts. */
private val REPEAT_WAITS = longArrayOf(750, 500, 250)

/** Null once the finger is gone. Seen before the tap handling below it, so that a swipe or a hold never ends as a tap. */
private suspend fun AwaitPointerEventScope.awaitFinger(id: PointerId): PointerInputChange? =
    awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == id }

/**
 * The first movement presses an arrow at once, and resting the finger after it repeats that arrow. A finger that has
 * not moved holds OK down on the TV until it lifts. A tap is left to the click handling. [onDrag] gets the distance
 * since the finger counted as moving.
 */
private suspend fun PointerInputScope.detectSwipes(
    onPress: (key: PadKey, isRepeat: Boolean) -> Boolean,
    onHold: (key: PadKey, isHeld: Boolean) -> Boolean,
    onDrag: (Offset) -> Unit,
    onLift: () -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    fun PointerInputChange.travelled() = position - down.position
    fun PointerInputChange.hasMoved() = travelled().getDistance() > viewConfiguration.touchSlop

    var hasLifted = false
    val start = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        var change: PointerInputChange?
        do change = awaitFinger(down.id) while (change != null && change.pressed && !change.hasMoved())
        if (change?.hasMoved() != true || change.isConsumed) hasLifted = true
        change
    }
    if (hasLifted) return@awaitEachGesture

    if (start == null) {
        // In a finally, because leaving the screen must not leave the key held on the TV.
        try {
            onHold(PadKey.OK, true)
            do {
                val change = awaitFinger(down.id)
                if (change != null && (!change.pressed || change.hasMoved())) change.consume()
            } while (change?.pressed == true)
        } finally {
            onHold(PadKey.OK, false)
        }
        return@awaitEachGesture
    }

    val direction = SwipeDirection(RemoteDimens.swipeTurn.toPx())
    try {
        start.consume()
        val slack = start.travelled() * (viewConfiguration.touchSlop / start.travelled().getDistance())
        onDrag(start.travelled() - slack)
        var key = direction.move(start.travelled().x, start.travelled().y) ?: return@awaitEachGesture
        var isHeard = onPress(key, false)
        var repeats = 0
        var isDown = start.pressed
        while (isDown) {
            // A press the TV did not get ends the repeating, until the finger turns.
            val wait = if (isHeard) REPEAT_WAITS[minOf(repeats, REPEAT_WAITS.lastIndex)] else Long.MAX_VALUE
            var turn: PadKey? = null
            val hasRested = withTimeoutOrNull(wait) {
                while (isDown && turn == null) {
                    val change = awaitFinger(down.id)
                    isDown = change?.pressed == true
                    if (change == null) break
                    val moved = change.positionChangeIgnoreConsumed()
                    change.consume()
                    onDrag(change.travelled() - slack)
                    if (isDown) turn = direction.move(moved.x, moved.y)
                }
            } == null
            val turned = turn
            if (turned != null) {
                key = turned
                repeats = 0
                isHeard = onPress(key, false)
            } else if (hasRested) {
                repeats++
                isHeard = onPress(key, true)
            }
        }
    } finally {
        onLift()
    }
}

@Composable
private fun SwipePad(
    onPress: (key: PadKey, isRepeat: Boolean) -> Boolean,
    onHold: (key: PadKey, isHeld: Boolean) -> Boolean,
    modifier: Modifier,
) {
    val latestOnPress by rememberUpdatedState(onPress)
    val latestOnHold by rememberUpdatedState(onHold)
    // Swipes belong to the screen reader when it is on, so it gets the arrows as actions.
    val arrows = (PadKey.entries - PadKey.OK).map { key ->
        CustomAccessibilityAction(stringResource(key.label)) { latestOnPress(key, false) }
    }
    val description = stringResource(R.string.touchpad_description)
    val shape = RoundedCornerShape(RemoteDimens.touchpadCorner)
    val raised = MaterialTheme.colorScheme.outlineVariant
    val scope = rememberCoroutineScope()
    // Only read while drawing, so that following the finger does not recompose anything.
    val dot = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var isHintShown by remember { mutableStateOf(true) }
    Box(
        modifier
            .fillMaxSize()
            .padding(horizontal = RemoteDimens.touchpadInset)
            .clip(shape)
            .pointerInput(Unit) {
                val reach = Offset(RemoteDimens.touchpadReachX.toPx(), RemoteDimens.touchpadReachY.toPx())
                detectSwipes(
                    onPress = { key, isRepeat ->
                        isHintShown = false
                        latestOnPress(key, isRepeat)
                    },
                    onHold = { key, isHeld ->
                        isHintShown = false
                        latestOnHold(key, isHeld)
                    },
                    onDrag = {
                        val x = (it.x * DOT_SPEED).coerceIn(-reach.x, reach.x)
                        val y = (it.y * DOT_SPEED).coerceIn(-reach.y, reach.y)
                        scope.launch { dot.animateTo(Offset(x, y)) }
                    },
                    onLift = { scope.launch { dot.animateTo(Offset.Zero) } },
                )
            }
            .pressable(repeats = false, pressEffect(shape, pressedScale = 1f, lightsPress = false)) {
                isHintShown = false
                latestOnPress(PadKey.OK, it)
            }
            .semantics {
                contentDescription = description
                customActions = arrows
            }
            .drawBehind {
                val radius = RemoteDimens.touchpadDot.toPx() / 2
                val x = dot.value.x.coerceIn(radius - center.x, center.x - radius)
                val y = dot.value.y.coerceIn(radius - center.y, center.y - radius)
                drawCircle(raised, radius, center + Offset(x, y))
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (isHintShown) SwipeHint(Modifier.fillMaxHeight(0.5f).padding(top = RemoteDimens.touchpadDot / 2))
    }
}

/** Fills the space below the dot. The bias keeps the distances of the original when the pad is smaller. */
@Composable
private fun SwipeHint(modifier: Modifier) = Box(modifier, contentAlignment = BiasAlignment(0f, HINT_BIAS)) {
    Column(verticalArrangement = Arrangement.spacedBy(RemoteDimens.tinyGap), horizontalAlignment = Alignment.CenterHorizontally) {
        HintLine(R.drawable.ic_hint_swipe, R.string.touchpad_hint_swipe)
        HintLine(R.drawable.ic_hint_tap, R.string.touchpad_hint_tap)
    }
}

@Composable
private fun HintLine(@DrawableRes icon: Int, @StringRes text: Int) = Row(
    horizontalArrangement = Arrangement.spacedBy(RemoteDimens.smallGap),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(RemoteDimens.touchpadHintIcon), PadColors.hint)
    Text(stringResource(text), color = PadColors.hint, style = MaterialTheme.typography.bodyLarge)
}

@Preview
@Composable
private fun ArrowsPreview() = RemoteTheme { Pad(PadMode.ARROWS, { _, _ -> true }, { _, _ -> true }, Modifier.fillMaxWidth().height(RemoteDimens.padMax)) }

@Preview
@Composable
private fun SwipePadPreview() = RemoteTheme { Pad(PadMode.SWIPE, { _, _ -> true }, { _, _ -> true }, Modifier.fillMaxWidth().height(RemoteDimens.padMax)) }
