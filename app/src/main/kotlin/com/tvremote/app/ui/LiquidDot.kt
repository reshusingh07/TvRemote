package com.tvremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How the dot on the touchpad moves and looks. The shares go from 0 to 1, as in the prototype they were chosen in. */
internal data class LiquidMotion(
    val smoothing: Float = 0.98f,
    val tiltDegrees: Float = 22f,
    val stretch: Float = 0.13f,
    val elasticity: Float = 0.28f,
    val trail: Float = 0.39f,
    val glow: Float = 0.64f,
    val diameter: Dp = 54.dp,
    /** Per second. From here on the dot is as tilted and stretched as it gets. */
    val fullSpeed: Dp = 900.dp,
) {
    /** In radians per second, like [returnFrequency]. */
    val followFrequency get() = 4.3f / (0.045f + smoothing * 0.18f)
    val followDamping get() = 0.98f
    val returnFrequency get() = 14.8f
    val returnDamping get() = 0.98f - elasticity * 0.72f
    val trailSeconds get() = 0.04f + trail * 0.21f
    val restDiameter get() = diameter * REST_SIZE
}

private const val REST_SIZE = 0.78f

/** How much room the edge of the pad keeps from the middle of the dot, in diameters. */
private const val MARGIN = 0.68f

private const val NANOS = 1_000_000_000f

/** After a pause the dot goes on from where it was. */
private const val LONGEST_FRAME = 0.033f

/** Short enough for the springs to move the same way at any frame rate. */
private const val LONGEST_STEP = 0.004f

private const val SPEED_UP = 18f
private const val SLOW_DOWN = 9f
private const val TURN = 19f
private const val PRESS = 15f

private const val STILL_PIXELS = 0.3f
private const val STILL_SPEED = 6f
private const val STILL_SHARE = 0.004f

private const val TRAIL_POINTS = 40
private const val TRAIL_RATE = 60f

/**
 * Where the dot is. It only gets told about the finger and tells nobody else, so it cannot delay or change a command.
 * Everything is in pixels from the middle of the pad. Only observed while drawing.
 */
internal class LiquidDot(private val scope: CoroutineScope, density: Density, val motion: LiquidMotion = LiquidMotion()) {
    private val fullSpeed = with(density) { motion.fullSpeed.toPx() }
    private val margin = with(density) { motion.diameter.toPx() } * MARGIN
    private var movement: Job? = null

    private var targetX = 0f
    private var targetY = 0f
    private var isTouched = false

    var x by mutableFloatStateOf(0f)
        private set
    var y by mutableFloatStateOf(0f)
        private set
    private var speedX = 0f
    private var speedY = 0f

    /** From 0, at rest, to 1, at full speed. Rises faster than it falls. */
    var energy by mutableFloatStateOf(0f)
        private set

    /** From 0, without a finger, to 1. */
    var pressure by mutableFloatStateOf(0f)
        private set

    /** Where it moves to, in radians. */
    var angle = 0f
        private set

    val stretch get() = 1f + motion.stretch * energy
    val tiltDegrees get() = motion.tiltDegrees * energy
    val compression get() = cos(tiltDegrees * PI.toFloat() / 180f) / stretch.pow(0.45f)
    val isMoving get() = movement?.isActive == true

    private val trailX = FloatArray(TRAIL_POINTS)
    private val trailY = FloatArray(TRAIL_POINTS)
    private val trailAge = FloatArray(TRAIL_POINTS) { Float.MAX_VALUE }
    private val trailLight = FloatArray(TRAIL_POINTS)
    private var trailNext = 0

    /** [finger] is null once it has lifted. */
    fun follow(finger: Offset?, area: IntSize) {
        isTouched = finger != null
        val middle = Offset(area.width / 2f, area.height / 2f)
        val way = if (finger == null) Offset.Zero else finger - middle
        val reachX = (middle.x - margin).coerceAtLeast(0f)
        val reachY = (middle.y - margin).coerceAtLeast(0f)
        targetX = way.x.coerceIn(-reachX, reachX)
        targetY = way.y.coerceIn(-reachY, reachY)
        if (!isMoving) movement = scope.launch { move() }
    }

    private suspend fun CoroutineScope.move() {
        if (coroutineContext.isStill) return arrive()
        var last = withFrameNanos { it }
        do {
            withFrameNanos {
                step(minOf((it - last) / NANOS, LONGEST_FRAME))
                last = it
            }
        } while (!hasArrived())
        arrive()
    }

    fun step(seconds: Float) {
        if (seconds <= 0f) return
        val frequency = if (isTouched) motion.followFrequency else motion.returnFrequency
        val damping = if (isTouched) motion.followDamping else motion.returnDamping
        val steps = ceil(seconds / LONGEST_STEP).toInt()
        val time = seconds / steps
        repeat(steps) {
            speedX += ((targetX - x) * frequency - 2 * damping * speedX) * frequency * time
            speedY += ((targetY - y) * frequency - 2 * damping * speedY) * frequency * time
            x += speedX * time
            y += speedY * time
        }

        val speed = hypot(speedX, speedY) / fullSpeed
        if (speed > 0.01f) {
            val turn = atan2(speedY, speedX) - angle
            angle += atan2(sin(turn), cos(turn)) * share(seconds, TURN)
        }
        val nextEnergy = speed.coerceAtMost(1f)
        energy += (nextEnergy - energy) * share(seconds, if (nextEnergy > energy) SPEED_UP else SLOW_DOWN)
        pressure += ((if (isTouched) 1f else 0f) - pressure) * share(seconds, PRESS)

        for (i in trailAge.indices) trailAge[i] += seconds
        trailX[trailNext] = x
        trailY[trailNext] = y
        trailAge[trailNext] = 0f
        // Shorter frames leave more points, so each of them is weaker.
        trailLight[trailNext] = energy * seconds * TRAIL_RATE
        trailNext = (trailNext + 1) % TRAIL_POINTS
    }

    private fun share(seconds: Float, rate: Float) = 1f - exp(-seconds * rate)

    private fun hasArrived() = abs(targetX - x) < STILL_PIXELS && abs(targetY - y) < STILL_PIXELS &&
        abs(speedX) < STILL_SPEED && abs(speedY) < STILL_SPEED &&
        energy < STILL_SHARE && abs((if (isTouched) 1f else 0f) - pressure) < STILL_SHARE

    private fun arrive() {
        x = targetX
        y = targetY
        speedX = 0f
        speedY = 0f
        energy = 0f
        pressure = if (isTouched) 1f else 0f
        trailAge.fill(Float.MAX_VALUE)
    }

    /** From the oldest point to the newest, with its light from 0 to 1. */
    private inline fun forEachTrail(action: (x: Float, y: Float, freshness: Float, light: Float) -> Unit) {
        for (i in 0 until TRAIL_POINTS) {
            val point = (trailNext + i) % TRAIL_POINTS
            val freshness = 1f - trailAge[point] / motion.trailSeconds
            if (freshness > 0f) action(trailX[point], trailY[point], freshness, trailLight[point])
        }
    }

    fun DrawScope.draw(picture: LiquidPicture) {
        val radius = motion.diameter.toPx() / 2 * (REST_SIZE + (1f - REST_SIZE) * pressure)
        val wayX = cos(angle)
        val wayY = sin(angle)
        withTransform({ translate(center.x, center.y) }) {
            forEachTrail { trailX, trailY, freshness, light ->
                val reach = radius * (0.8f + 0.9f * freshness)
                drawLight(picture.trail, trailX, trailY, reach, reach, freshness * freshness * 0.126f * motion.trail * light, BlendMode.Screen)
            }
            val halo = radius * (2.1f + 1.3f * energy)
            drawLight(picture.mint, x, y, halo, halo, motion.glow * (0.09f + 0.17f * pressure + 0.12f * energy), BlendMode.Screen)
            val wake = radius * 1.7f
            drawLight(picture.cyan, x - wayX * radius * 0.32f, y - wayY * radius * 0.32f, wake, wake, motion.glow * 0.15f * energy, BlendMode.Screen)

            withTransform({
                translate(x, y)
                rotateRad(angle, Offset.Zero)
                scale(stretch * radius / LIGHT_RADIUS, compression * radius / LIGHT_RADIUS, Offset.Zero)
                rotateRad(-angle, Offset.Zero)
            }) { with(picture) { drawGlass(wayX * energy, wayY * energy, energy, pressure) } }
        }
    }
}

private const val SHINE_X = -0.33f
private const val SHINE_Y = -0.43f
private const val SHINE_SHIFT = 0.35f

/** What can be reused between two frames. The glass is as large as a light and gets scaled to the dot. */
internal class LiquidPicture(motion: LiquidMotion, density: Density) {
    val mint = light(LiquidColors.mint)
    val cyan = light(LiquidColors.cyan)
    val trail = light(LiquidColors.trail)
    private val shine = light(LiquidColors.shine)

    private val body = body(center = 0.19f, inner = 0.13f, outer = 0.09f, edge = 0.18f)
    private val touchedBody = body(center = 0.16f, inner = 0.08f, outer = 0.09f, edge = 0.14f)
    private val rim = rim(LiquidColors.shine.copy(alpha = 0.38f), LiquidColors.inner.copy(alpha = 0.15f), LiquidColors.outer.copy(alpha = 0.09f), LiquidColors.edge.copy(alpha = 0.38f))
    private val touchedRim = rim(LiquidColors.shine.copy(alpha = 0.32f), Color.Transparent, Color.Transparent, Color.Transparent)

    private val line = with(density) { Stroke(RemoteDimens.edge.toPx() / (motion.diameter.toPx() / 2) * LIGHT_RADIUS) }
    private val circle = Path().apply { addOval(Rect(Offset.Zero, LIGHT_RADIUS)) }

    private fun light(color: Color) = Brush.radialGradient(
        0f to color,
        0.45f to color.copy(alpha = 0.4f),
        1f to color.copy(alpha = 0f),
        center = Offset.Zero,
        radius = LIGHT_RADIUS,
    )

    private fun body(center: Float, inner: Float, outer: Float, edge: Float) = Brush.radialGradient(
        0f to LiquidColors.center.copy(alpha = center),
        0.38f to LiquidColors.inner.copy(alpha = inner),
        0.76f to LiquidColors.outer.copy(alpha = outer),
        1f to LiquidColors.edge.copy(alpha = edge),
        center = Offset.Zero,
        radius = LIGHT_RADIUS * 1.22f,
    )

    private fun rim(start: Color, second: Color, third: Color, end: Color) = Brush.linearGradient(
        0f to start,
        0.35f to second,
        0.68f to third,
        1f to end,
        start = Offset(SHINE_X, SHINE_Y * 1.9f) * LIGHT_RADIUS,
        end = Offset(-SHINE_X, -SHINE_Y * 1.9f) * LIGHT_RADIUS,
    )

    /** The light on the glass falls behind the movement, which is ([pushX], [pushY]). */
    fun DrawScope.drawGlass(pushX: Float, pushY: Float, energy: Float, pressure: Float) {
        val shineX = SHINE_X - SHINE_SHIFT * pushX
        val shineY = SHINE_Y - SHINE_SHIFT * pushY
        clipPath(circle) {
            withTransform({ translate(shineX * 0.35f * LIGHT_RADIUS, shineY * 0.35f * LIGHT_RADIUS) }) {
                drawCircle(body, LIGHT_RADIUS * 1.5f, Offset.Zero)
                drawCircle(touchedBody, LIGHT_RADIUS * 1.5f, Offset.Zero, alpha = pressure)
            }
            withTransform({
                translate(shineX * 0.7f * LIGHT_RADIUS, shineY * 0.7f * LIGHT_RADIUS)
                rotateRad(-0.5f + 0.35f * pushY, Offset.Zero)
            }) {
                drawLight(shine, 0f, 0f, 0.56f * LIGHT_RADIUS, 0.235f * LIGHT_RADIUS, 0.13f + 0.15f * pressure + 0.12f * energy)
            }
        }
        rotateRad(atan2(shineY, shineX) - atan2(SHINE_Y, SHINE_X), Offset.Zero) {
            val radius = LIGHT_RADIUS - line.width / 2
            drawCircle(rim, radius, Offset.Zero, style = line)
            drawCircle(touchedRim, radius, Offset.Zero, alpha = pressure, style = line)
        }
        val core = Offset(pushX, pushY) * (0.13f * LIGHT_RADIUS)
        val coreRadius = LIGHT_RADIUS * (0.165f + 0.014f * pressure)
        drawLight(mint, core.x, core.y, coreRadius * 2, coreRadius * 2, 0.35f * pressure)
        drawCircle(LiquidColors.core, coreRadius, core, alpha = 0.52f + 0.38f * pressure)
    }
}

@Composable
internal fun rememberLiquidDot(): LiquidDot {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    return remember(density) { LiquidDot(scope, density) }
}

internal fun Modifier.liquidDot(dot: LiquidDot) = drawWithCache {
    val picture = LiquidPicture(dot.motion, this)
    onDrawBehind { with(dot) { draw(picture) } }
}

@Composable
private fun LiquidDotPreview(fingerAt: Offset?, frames: Int = PREVIEW_FRAMES) = RemoteTheme {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dot = remember(density) {
        val side = with(density) { RemoteDimens.padMin.roundToPx() }
        LiquidDot(scope, density).apply {
            follow(fingerAt?.times(side.toFloat()), IntSize(side, side))
            repeat(frames) { step(1f / TRAIL_RATE) }
        }
    }
    Box(Modifier.size(RemoteDimens.padMin).background(AmbientColors.background).liquidDot(dot))
}

private const val PREVIEW_FRAMES = 60

@Preview
@Composable
private fun LiquidDotRestingPreview() = LiquidDotPreview(fingerAt = null)

@Preview
@Composable
private fun LiquidDotTouchedPreview() = LiquidDotPreview(fingerAt = Offset(0.5f, 0.5f))

@Preview
@Composable
private fun LiquidDotMovingPreview() = LiquidDotPreview(fingerAt = Offset(1f, 0.2f), frames = 7)
