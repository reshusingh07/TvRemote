package com.tvremote.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.util.lerp
import com.tvremote.app.Voice
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal const val GLOW_IN_MILLIS = 250
internal const val GLOW_OUT_MILLIS = 300

/** 60 pictures per second are enough, also on a screen that can do 120. */
private const val FRAME_MILLIS = 15

/** After a pause, for example in the background, the glow goes on from where it was. */
private const val LONGEST_STEP_MILLIS = 50L

private const val ATTACK_MILLIS = 85f
private const val RELEASE_MILLIS = 250f
private const val FLOW_MILLIS = 200f

private const val CALM = 0.11f
private const val BREATH = 0.045f
private const val WORKING = 0.35f
private const val WORKING_BREATH = 0.09f

internal val Voice.isLit get() = this == Voice.STARTING || this == Voice.LISTENING || this == Voice.PROCESSING

/** Where the glow is in its movement. Only [time] and [presence] are observed, and only while drawing. */
internal class VoiceGlow(startPresence: Float = 0f) {
    /** From 0, where nothing is drawn, to 1. */
    val presence = Animatable(startPresence)

    /** In seconds. */
    var time by mutableFloatStateOf(0f)
        private set
    var energy = CALM
        private set

    /** How far the colours have travelled. Added up, so that a new speed does not make them jump. */
    var drift = 0f
        private set

    /** From 0, where the colours sway in place, to 1, where they stream sideways. */
    var flow = 0f
        private set

    fun follow(voice: Voice, level: Float, millis: Long) {
        val calm = CALM + BREATH * sin(time * 2.3f)
        val target = when {
            voice == Voice.PROCESSING -> WORKING + WORKING_BREATH * sin(time * 3.5f)
            voice.isLit -> calm + (1f - calm) * level
            else -> 0f
        }
        energy += (target - energy) * share(millis, if (target > energy) ATTACK_MILLIS else RELEASE_MILLIS)
        flow += ((if (voice == Voice.PROCESSING) 1f else 0f) - flow) * share(millis, FLOW_MILLIS)
        drift += millis / 1_000f * (lerp(0.64f, 1.8f, flow) + 0.5f * energy)
        time += millis / 1_000f
    }

    private fun share(millis: Long, duration: Float) = 1f - exp(-millis / duration)
}

/** Runs only from the tap on the microphone until the glow has faded out. */
@Composable
internal fun rememberVoiceGlow(voice: Voice, level: () -> Float): VoiceGlow {
    val glow = remember { VoiceGlow() }
    val latestVoice by rememberUpdatedState(voice)
    val latestLevel by rememberUpdatedState(level)
    LaunchedEffect(voice.isLit) {
        if (!voice.isLit && glow.presence.value == 0f) return@LaunchedEffect
        coroutineScope {
            val movement = if (coroutineContext.isStill) null else launch {
                var last = 0L
                while (true) withInfiniteAnimationFrameMillis {
                    if (last == 0L) last = it
                    if (it - last >= FRAME_MILLIS) {
                        glow.follow(latestVoice, latestLevel(), minOf(it - last, LONGEST_STEP_MILLIS))
                        last = it
                    }
                }
            }
            glow.presence.animateTo(if (voice.isLit) 1f else 0f, tween(if (voice.isLit) GLOW_IN_MILLIS else GLOW_OUT_MILLIS))
            if (!voice.isLit) movement?.cancelAndJoin()
        }
    }
    return glow
}

private const val GLOW_HEIGHT = 0.24f
private const val LOW = 0.35f

/** Any size does, because every light is stretched to its own. */
internal const val LIGHT_RADIUS = 100f
private const val EDGE_LAYERS = 6

/** Lights along the bottom of an area of this [size]. Everything that can be reused between two frames is kept here. */
internal class GlowPicture(private val size: Size, density: Density) {
    private val lights = GlowColors.lights.map(::light)
    private val haze = light(GlowColors.haze)
    private val core = light(GlowColors.core)
    private val edgeColors = Brush.horizontalGradient(
        0f to GlowColors.edge.copy(alpha = 0f),
        0.28f to GlowColors.edge.copy(alpha = 0.2f),
        0.5f to GlowColors.core.copy(alpha = 0.58f),
        0.72f to GlowColors.edge.copy(alpha = 0.2f),
        1f to GlowColors.edge.copy(alpha = 0f),
        startX = 0f,
        endX = size.width,
    )
    private val edgeStrokes = with(density) { List(EDGE_LAYERS) { Stroke((RemoteDimens.glowEdge + RemoteDimens.glowEdgeStep * it).toPx()) } }
    private val below = with(density) { RemoteDimens.tinyGap.toPx() }
    private val edge = Path()

    private fun light(color: Color) = Brush.radialGradient(
        0f to color,
        0.24f to color.copy(alpha = 0.8f),
        0.5f to color.copy(alpha = 0.38f),
        0.78f to color.copy(alpha = 0.085f),
        1f to color.copy(alpha = 0f),
        center = Offset.Zero,
        radius = LIGHT_RADIUS,
    )

    fun DrawScope.draw(glow: VoiceGlow) {
        val presence = glow.presence.value
        if (presence == 0f) return
        val time = glow.time
        val energy = glow.energy
        val (width, bottom) = this@GlowPicture.size
        val height = bottom * GLOW_HEIGHT * lerp(LOW, 1f, presence)
        val sway = lerp(0.067f, 0.14f, glow.flow)

        for (i in lights.indices) {
            val phase = i * 1.9f
            val x = width * (0.015f + 0.97f * i / lights.lastIndex + sway * sin(glow.drift + phase))
            val y = bottom - height * (0.03f + 0.085f * energy + 0.055f * sin(time * 1.4f + phase))
            val reachX = width * (0.23f + 0.07f * sin(time * 0.8f + i) + 0.09f * energy)
            val reachY = height * (0.46f + 0.67f * energy + 0.14f * cos(time * 1.5f + phase))
            drawLight(lights[i], x, y, reachX, reachY, presence * (0.19f + 0.29f * energy), BlendMode.Screen)
            drawLight(lights[i], x, bottom + height * 0.02f, reachX * 0.75f, reachY * 0.55f, presence * (0.17f + 0.3f * energy), BlendMode.Screen)
        }

        val middle = width * (0.5f + 0.15f * sin(time * 0.9f))
        drawLight(haze, middle, bottom + height * 0.08f, width * 0.49f, height * (0.4f + 0.29f * energy), presence * (0.22f + 0.3f * energy), BlendMode.Screen)
        drawLight(core, middle, bottom + height * 0.04f, width * 0.31f, height * (0.15f + 0.1f * energy), presence * (0.33f + 0.28f * energy), BlendMode.Screen)

        val top = bottom - height * (0.075f + 0.11f * energy)
        val end = bottom + below
        edge.rewind()
        edge.moveTo(0f, end)
        edge.cubicTo(width * 0.26f, end, middle - width * 0.16f, top, middle, top)
        edge.cubicTo(middle + width * 0.16f, top, width * 0.75f, end, width, end)
        for (i in edgeStrokes.indices) {
            drawPath(edge, edgeColors, presence * 0.14f / (1f + 0.45f * i), edgeStrokes[i], blendMode = BlendMode.Screen)
        }
    }
}

/** [light] is a gradient around zero that ends at [LIGHT_RADIUS]. */
internal fun DrawScope.drawLight(
    light: Brush,
    x: Float,
    y: Float,
    reachX: Float,
    reachY: Float,
    alpha: Float = 1f,
    blendMode: BlendMode = BlendMode.SrcOver,
) = withTransform({
    translate(x, y)
    scale(reachX / LIGHT_RADIUS, reachY / LIGHT_RADIUS, Offset.Zero)
}) {
    drawRect(light, Offset(-LIGHT_RADIUS, -LIGHT_RADIUS), Size(2 * LIGHT_RADIUS, 2 * LIGHT_RADIUS), alpha, blendMode = blendMode)
}

@Composable
private fun GlowPreview(voice: Voice, level: Float = 0f) = RemoteTheme {
    val glow = remember { VoiceGlow(startPresence = 1f).apply { repeat(PREVIEW_FRAMES) { follow(voice, level, FRAME_MILLIS.toLong()) } } }
    Box(
        Modifier
            .size(RemoteDimens.dpadMax)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clipToBounds()
            .drawWithCache {
                val picture = GlowPicture(size, this)
                onDrawBehind { with(picture) { draw(glow) } }
            },
    )
}

private const val PREVIEW_FRAMES = 60

@Preview
@Composable
private fun GlowListeningPreview() = GlowPreview(Voice.LISTENING)

@Preview
@Composable
private fun GlowSpeakingPreview() = GlowPreview(Voice.LISTENING, level = 0.8f)

@Preview
@Composable
private fun GlowProcessingPreview() = GlowPreview(Voice.PROCESSING)
