package com.tvremote.app.ui

import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.util.lerp
import com.tvremote.app.R
import com.tvremote.app.Voice
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

private const val PULSE_MILLIS = 450
private const val PULSE_ALPHA = 0.35f

/** On each side of the middle bar. */
private const val SIDE_BARS = 2
private const val WAVE_MILLIS = 1_100

/** 60 pictures per second are enough, also on a screen that can do 120. */
private const val FRAME_MILLIS = 15
private const val WAVE_BEND = 0.75f
private const val CALM_HEIGHT = 0.14f
private const val WAVE_HEIGHT = 0.4f
private const val WAVE_ALPHA = 0.55f

/** How much lower the outermost bar stays than the middle one. */
private const val TAPER = 0.4f

@get:StringRes
private val Voice.description
    get() = when (this) {
        Voice.OFF, Voice.FAILED -> null
        Voice.STARTING -> R.string.voice_starting
        Voice.LISTENING -> R.string.voice_listening
        Voice.PROCESSING -> R.string.voice_processing
        Voice.DONE -> R.string.voice_done
    }

/** The icon turns into bars that follow the voice. [level] changes all the time, so it is only read while drawing. */
@Composable
internal fun VoiceKey(voice: Voice, level: () -> Float, onClick: () -> Unit) {
    val label = stringResource(R.string.key_voice)
    val state = voice.description?.let { stringResource(it) }
    Box(
        Modifier
            .size(RemoteDimens.backKey)
            .clip(CircleShape)
            .pressable(repeats = false, pressEffect(CircleShape)) {
                onClick()
                true
            }
            .semantics {
                contentDescription = label
                if (state != null) stateDescription = state
            }
            .keySurface(CircleShape),
    ) {
        Crossfade(voice == Voice.LISTENING || voice == Voice.PROCESSING, animationSpec = tween(MORPH_MILLIS), label = "bars") { isOpen ->
            if (isOpen) VoiceBars(isWave = voice == Voice.PROCESSING, level) else MicrophoneIcon(isPulsing = voice == Voice.STARTING)
        }
    }
}

@Composable
private fun MicrophoneIcon(isPulsing: Boolean) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    val pulse = if (isPulsing) {
        rememberInfiniteTransition(label = "pulse").animateFloat(1f, PULSE_ALPHA, infiniteRepeatable(tween(PULSE_MILLIS), RepeatMode.Reverse), label = "pulse")
    } else {
        null
    }
    Icon(
        painterResource(R.drawable.ic_mic),
        contentDescription = null,
        Modifier.size(RemoteDimens.keyIcon).graphicsLayer { alpha = pulse?.value ?: 1f },
        tint = MaterialTheme.colorScheme.onSurface,
    )
}

/** Follows the voice, or runs a dimmed wave from left to right when [isWave]. */
@Composable
private fun VoiceBars(isWave: Boolean, level: () -> Float) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val latestLevel by rememberUpdatedState(level)
    val heights = remember { BarHeights(SIDE_BARS + 1, level()) }
    val wave = animateFloatAsState(if (isWave) 1f else 0f, tween(MORPH_MILLIS), label = "wave")
    var now by remember { mutableLongStateOf(0L) }
    if (!rememberCoroutineScope().coroutineContext.isStill) {
        LaunchedEffect(Unit) {
            while (true) withInfiniteAnimationFrameMillis {
                if (it - now >= FRAME_MILLIS) {
                    heights.follow(latestLevel(), if (now == 0L) 0L else it - now)
                    now = it
                }
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val turn = (now % WAVE_MILLIS).toFloat() / WAVE_MILLIS * 2 * PI.toFloat()
        val thickness = RemoteDimens.voiceBar.toPx()
        for (bar in -SIDE_BARS..SIDE_BARS) {
            val distance = abs(bar)
            val ripple = (1 + sin(turn - bar * WAVE_BEND)) / 2
            val spoken = heights[distance] * (1f - TAPER * distance / SIDE_BARS)
            val share = lerp(maxOf(CALM_HEIGHT * ripple, spoken), WAVE_HEIGHT * ripple, wave.value)
            val height = lerp(thickness, RemoteDimens.voiceBarMax.toPx(), share)
            val x = center.x + bar * RemoteDimens.voiceBarStep.toPx() - thickness / 2
            drawRoundRect(color, Offset(x, center.y - height / 2), Size(thickness, height), CornerRadius(thickness / 2), alpha = lerp(1f, WAVE_ALPHA, wave.value))
        }
    }
}

private const val STEP_MILLIS = 8
private const val STEPS_PER_BAR = 6
private const val ATTACK_MILLIS = 30f
private const val DECAY_MILLIS = 90f

/** The middle bar jumps up with the voice and sinks back slower. The others repeat it a moment later, so it travels outwards. */
internal class BarHeights(count: Int, start: Float = 0f) {
    private val recent = FloatArray((count - 1) * STEPS_PER_BAR + 1) { start }
    private var left = 0L

    operator fun get(bar: Int) = recent[bar * STEPS_PER_BAR]

    fun follow(level: Float, millis: Long) {
        left += millis
        while (left >= STEP_MILLIS) {
            left -= STEP_MILLIS
            val last = recent[0]
            recent.copyInto(recent, destinationOffset = 1, endIndex = recent.size - 1)
            recent[0] = last + (level - last) * (1 - exp(-STEP_MILLIS / if (level > last) ATTACK_MILLIS else DECAY_MILLIS))
        }
    }
}

@Composable
private fun VoiceKeyPreview(voice: Voice, level: Float = 0f) = RemoteTheme { VoiceKey(voice, { level }, onClick = {}) }

@Preview
@Composable
private fun VoiceStartingPreview() = VoiceKeyPreview(Voice.STARTING)

@Preview
@Composable
private fun VoiceListeningPreview() = VoiceKeyPreview(Voice.LISTENING)

@Preview
@Composable
private fun VoiceSpeakingPreview() = VoiceKeyPreview(Voice.LISTENING, level = 0.8f)

@Preview
@Composable
private fun VoiceProcessingPreview() = VoiceKeyPreview(Voice.PROCESSING)
