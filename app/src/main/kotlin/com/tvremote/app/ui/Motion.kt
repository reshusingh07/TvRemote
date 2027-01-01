package com.tvremote.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.takeOrElse
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import com.tvremote.app.R
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val PRESS_MILLIS = 80
private const val DIM_MILLIS = 250
private const val DIM_ALPHA = 0.55f
private const val RIPPLE_ALPHA = 0.16f
private const val RING_MILLIS = 1_800
private const val RINGS = 3
private const val MENU_OPEN_MILLIS = 200
private const val MENU_CLOSE_MILLIS = 150

/** "Remove animations" in the phone's settings. Most animations follow it by themselves. */
internal val CoroutineContext.isStill get() = this[MotionDurationScale]?.scaleFactor == 0f

/**
 * Lights up and shrinks what is pressed. Only the drawing shrinks: with a smaller touch area, a press near the edge
 * would cancel itself. Focus always lights up, for people who use a keyboard.
 */
internal data class PressEffect(
    private val shape: Shape,
    private val light: Color,
    private val pressedScale: Float,
    private val lightsPress: Boolean,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PressNode(interactionSource, shape, light, pressedScale, lightsPress)
}

private class PressNode(
    private val interactions: InteractionSource,
    private val shape: Shape,
    private val light: Color,
    private val pressedScale: Float,
    private val lightsPress: Boolean,
) : Modifier.Node(), DrawModifierNode {
    private val pressed = Animatable(0f)
    private var isFocused by mutableStateOf(false)

    override fun onAttach() {
        coroutineScope.launch {
            var press: Job? = null
            interactions.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> press = launch { pressed.animateTo(1f, tween(PRESS_MILLIS)) }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        val started = press
                        launch {
                            // A quick tap is over before it can be seen, so the press finishes first.
                            started?.join()
                            pressed.animateTo(0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
                        }
                    }
                    is FocusInteraction.Focus -> isFocused = true
                    is FocusInteraction.Unfocus -> isFocused = false
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val amount = pressed.value
        scale(if (coroutineScope.coroutineContext.isStill) 1f else 1f - (1f - pressedScale) * amount) {
            this@draw.drawContent()
            val glow = when {
                isFocused -> 1f
                lightsPress -> amount.coerceIn(0f, 1f)
                else -> 0f
            }
            if (glow > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), light, alpha = glow)
        }
    }
}

/** Spreads over the touchpad from a tap. Only read while drawing. */
internal class TapRipple(private val scope: CoroutineScope) {
    private val spread = Animatable(1f)
    var finger = Offset.Unspecified

    /** Where it starts: at the finger, or in the middle for a press without one. */
    var origin by mutableStateOf(Offset.Unspecified)
        private set

    fun start() {
        origin = finger
        scope.launch {
            spread.snapTo(0f)
            spread.animateTo(1f, tween(DIM_MILLIS))
        }
    }

    fun DrawScope.draw(color: Color, radius: Float) {
        val travelled = spread.value
        if (travelled < 1f) drawCircle(color, radius * travelled, origin.takeOrElse { center }, alpha = RIPPLE_ALPHA * (1f - travelled))
    }
}

@Composable
internal fun rememberTapRipple(): TapRipple {
    val scope = rememberCoroutineScope()
    return remember { TapRipple(scope) }
}

/** Only watches the finger, so it cannot delay or take away a gesture. [onFinger] gets null once it has lifted. */
@Composable
internal fun Modifier.tapRipple(ripple: TapRipple, onFinger: (finger: Offset?, area: IntSize) -> Unit): Modifier {
    val color = MaterialTheme.colorScheme.onSurface
    return pointerInput(ripple) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            ripple.finger = down.position
            onFinger(down.position, size)
            do {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id }
                if (change != null) ripple.finger = change.position
                onFinger(change?.position?.takeIf { change.pressed }, size)
            } while (change?.pressed == true)
            // By then the same touch has been handled as a tap.
            awaitPointerEvent(PointerEventPass.Final)
            ripple.finger = Offset.Unspecified
        }
    }.drawBehind { with(ripple) { draw(color, RemoteDimens.tapRipple.toPx()) } }
}

/** For keys the TV cannot hear right now. They stay usable, because a press also makes the app try to reconnect. */
@Composable
internal fun Modifier.dimmed(isDimmed: Boolean): Modifier {
    val alpha = animateFloatAsState(if (isDimmed) DIM_ALPHA else 1f, tween(DIM_MILLIS), label = "dim")
    return graphicsLayer { this.alpha = alpha.value }
}

internal fun <T> menuTween(isOpen: Boolean): TweenSpec<T> = tween(if (isOpen) MENU_OPEN_MILLIS else MENU_CLOSE_MILLIS)

/** The library's menu can only be timed through the theme. */
internal class MenuMotion(private val isOpen: Boolean) : MotionScheme by MotionScheme.standard() {
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = menuTween(isOpen)
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = menuTween(isOpen)
}

/** A TV with rings around it, which travel outwards while [isSearching]. */
@Composable
internal fun SearchRings(isSearching: Boolean, modifier: Modifier = Modifier) {
    val isMoving = isSearching && !rememberCoroutineScope().coroutineContext.isStill
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (isMoving) {
            val travelled = rememberInfiniteTransition(label = "rings")
                .animateFloat(0f, 1f, infiniteRepeatable(tween(RING_MILLIS, easing = LinearEasing)), label = "travelled")
            Rings { travelled.value }
        } else {
            Rings { 0f }
        }
        Box(
            Modifier.size(RemoteDimens.ringCore).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_tv), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun Rings(travelled: () -> Float) {
    val color = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(RemoteDimens.rings).drawBehind {
            val inner = RemoteDimens.ringCore.toPx() / 2
            val stroke = Stroke(RemoteDimens.ringStroke.toPx())
            repeat(RINGS) { ring ->
                val distance = (ring + travelled()) / RINGS
                drawCircle(color, inner + (size.minDimension / 2 - inner) * distance, alpha = (1f - distance) / 2, style = stroke)
            }
        },
    )
}

@Preview
@Composable
private fun SearchRingsPreview() = RemoteTheme { SearchRings(isSearching = true) }
