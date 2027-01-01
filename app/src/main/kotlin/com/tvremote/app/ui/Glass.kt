package com.tvremote.app.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.delay

private const val TOP_EDGE = 1.6f
private const val BOTTOM_EDGE = 0.7f

/** A see-through surface: [base] darkens what is behind it, [top] to [bottom] is the light on it. */
internal class Glass(val base: Color, val top: Color, val bottom: Color, val edge: Color)

internal class GlassPicture(scope: CacheDrawScope, private val glass: Glass, shape: Shape, size: Size = scope.size) {
    private val edge = with(scope) { RemoteDimens.edge.toPx() }
    private val fill = shape.createOutline(size, scope.layoutDirection, scope)

    /** Smaller by half a line on each side, so that the line stays inside. */
    private val border = shape.createOutline(Size(size.width - edge, size.height - edge), scope.layoutDirection, scope)
    private val sheen = Brush.linearGradient(listOf(glass.top, glass.bottom), Offset.Zero, Offset(size.width / 2, size.height))
    private val edgeLight = Brush.verticalGradient(
        0f to glass.edge.copy(alpha = glass.edge.alpha * TOP_EDGE),
        0.4f to glass.edge,
        1f to glass.edge.copy(alpha = glass.edge.alpha * BOTTOM_EDGE),
        startY = 0f,
        endY = size.height,
    )
    private val line = Stroke(edge)

    fun DrawScope.draw(base: Color = glass.base) {
        drawOutline(fill, base)
        drawOutline(fill, sheen)
        translate(edge / 2, edge / 2) { drawOutline(border, edgeLight, style = line) }
    }
}

/** [base] replaces the one of [glass], for example while a key is lit. */
internal fun Modifier.glass(shape: Shape, glass: Glass, base: Color = glass.base) = drawWithCache {
    val picture = GlassPicture(this, glass, shape)
    onDrawBehind { with(picture) { draw(base) } }
}

internal enum class Ambient { OFF, MOVING, STILL }

/** As slow as the light is, more pictures per second would only cost battery. */
private const val STEP_MILLIS = 125L
private const val LONGEST_STEP_MILLIS = 200L

/** One light, in parts of the screen. It wanders to the right and down and back again in two [seconds]. */
private class Orb(val color: Color, val x: Float, val y: Float, val width: Float, val height: Float, val seconds: Float, val startsFar: Boolean)

private val orbs = listOf(
    Orb(AmbientColors.mint, x = 0.175f, y = 0.02f, width = 0.85f, height = 0.4f, seconds = 14f, startsFar = false),
    Orb(AmbientColors.blue, x = 1.075f, y = 0.445f, width = 0.75f, height = 0.35f, seconds = 12f, startsFar = true),
    Orb(AmbientColors.violet, x = 0.1f, y = 0.955f, width = 0.9f, height = 0.37f, seconds = 16f, startsFar = false),
    Orb(AmbientColors.teal, x = 1.035f, y = 0.82f, width = 0.73f, height = 0.3f, seconds = 11f, startsFar = true),
)

/** How far the soft rim reaches beyond a light, in parts of the screen's width and height. */
private const val RIM_X = 0.205f
private const val RIM_Y = 0.095f
private const val GROWTH = 0.16f

/** Soft lights behind everything. In a layer of its own, so that nothing else is drawn again when they move. */
@Composable
internal fun AmbientLight(isMoving: Boolean, modifier: Modifier = Modifier) {
    var seconds by remember { mutableFloatStateOf(0f) }
    if (isMoving && !rememberCoroutineScope().coroutineContext.isStill) {
        LaunchedEffect(Unit) {
            var last = 0L
            while (true) {
                withInfiniteAnimationFrameMillis {
                    if (last != 0L) seconds += minOf(it - last, LONGEST_STEP_MILLIS) / 1_000f
                    last = it
                }
                delay(STEP_MILLIS)
            }
        }
    }
    val lights = remember { orbs.map { ambientBrush(it.color) } }
    Canvas(modifier.graphicsLayer()) {
        for (i in orbs.indices) {
            val orb = orbs[i]
            val wave = (1f - cos(PI.toFloat() * seconds / orb.seconds)) / 2
            val way = if (orb.startsFar) 1f - wave else wave
            val scale = 1f + GROWTH * way
            drawLight(
                lights[i],
                size.width * (orb.x + orb.width * lerp(-0.05f, 0.14f, way)),
                size.height * (orb.y + orb.height * 0.1f * way),
                size.width * (orb.width / 2 * scale + RIM_X),
                size.height * (orb.height / 2 * scale + RIM_Y),
            )
        }
    }
}

/** Falls off like a blurred disc, without the cost of a blur. */
private fun ambientBrush(color: Color) = Brush.radialGradient(
    0f to color,
    0.35f to color.copy(alpha = color.alpha * 0.96f),
    0.5f to color.copy(alpha = color.alpha * 0.83f),
    0.68f to color.copy(alpha = color.alpha * 0.48f),
    0.84f to color.copy(alpha = color.alpha * 0.15f),
    0.93f to color.copy(alpha = color.alpha * 0.035f),
    1f to color.copy(alpha = 0f),
    center = Offset.Zero,
    radius = LIGHT_RADIUS,
)

@Preview
@Composable
private fun GlassPreview() = RemoteTheme {
    Box(Modifier.fillMaxWidth().aspectRatio(0.5f).background(AmbientColors.background)) {
        AmbientLight(isMoving = false, Modifier.fillMaxSize())
        Column(Modifier.padding(RemoteDimens.padGap), Arrangement.spacedBy(RemoteDimens.gap)) {
            for (glass in listOf(GlassColors.bar, GlassColors.key, GlassColors.home)) {
                Box(Modifier.fillMaxWidth().height(RemoteDimens.keyHeight).glass(CircleShape, glass))
            }
            Box(Modifier.fillMaxSize().glass(RoundedCornerShape(RemoteDimens.touchpadCorner), GlassColors.pad))
        }
    }
}
