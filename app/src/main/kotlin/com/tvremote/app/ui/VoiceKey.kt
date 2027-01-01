package com.tvremote.app.ui

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import com.tvremote.app.R
import com.tvremote.app.Voice

private const val PULSE_MILLIS = 450
private const val PULSE_ALPHA = 0.35f

@get:StringRes
internal val Voice.description
    get() = when (this) {
        Voice.OFF, Voice.FAILED -> null
        Voice.STARTING -> R.string.voice_starting
        Voice.LISTENING -> R.string.voice_listening
        Voice.PROCESSING -> R.string.voice_processing
        Voice.DONE -> R.string.voice_done
    }

@Composable
internal fun VoiceKey(voice: Voice, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.key_voice)
    val state = voice.description?.let { stringResource(it) }
    val millis = if (voice.isLit) GLOW_IN_MILLIS else GLOW_OUT_MILLIS
    val lit = animateFloatAsState(if (voice.isLit) 1f else 0f, tween(millis), label = "lit")
    val tint by animateColorAsState(if (voice.isLit) GlassColors.micIcon else MaterialTheme.colorScheme.onSurface, tween(millis), label = "tint")
    Box(
        modifier
            .micHalo { lit.value }
            .clip(CircleShape)
            .pressable(repeats = false, pressEffect(CircleShape)) {
                onClick()
                true
            }
            .semantics {
                contentDescription = label
                if (state != null) stateDescription = state
            }
            .glass(CircleShape, GlassColors.key)
            .micLight { lit.value },
    ) {
        MicrophoneIcon(tint, isPulsing = voice == Voice.STARTING)
    }
}

private fun Modifier.micLight(lit: () -> Float) = drawWithCache {
    val light = Brush.linearGradient(listOf(GlassColors.micTop, GlassColors.micBottom))
    onDrawBehind { if (lit() > 0f) drawRect(light, alpha = lit()) }
}

/** Reaches beyond the key, so it has to come before the key is clipped. */
private fun Modifier.micHalo(lit: () -> Float) = drawWithCache {
    val reach = RemoteDimens.halo.toPx()
    val halo = Brush.radialGradient(
        0f to GlassColors.micHalo,
        0.5f to GlassColors.micHalo,
        0.75f to GlassColors.micHalo.copy(alpha = GlassColors.micHalo.alpha * 0.4f),
        0.9f to GlassColors.micHalo.copy(alpha = GlassColors.micHalo.alpha * 0.08f),
        1f to GlassColors.micHalo.copy(alpha = 0f),
        center = Offset.Zero,
        radius = LIGHT_RADIUS,
    )
    onDrawBehind {
        if (lit() > 0f) drawLight(halo, center.x, center.y, size.width / 2 + reach, size.height / 2 + reach, lit())
    }
}

@Composable
private fun MicrophoneIcon(tint: Color, isPulsing: Boolean) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    val pulse = if (isPulsing) {
        rememberInfiniteTransition(label = "pulse").animateFloat(1f, PULSE_ALPHA, infiniteRepeatable(tween(PULSE_MILLIS), RepeatMode.Reverse), label = "pulse")
    } else {
        null
    }
    Icon(
        painterResource(R.drawable.ic_mic),
        contentDescription = null,
        Modifier.size(RemoteDimens.keyIcon).graphicsLayer { alpha = pulse?.value ?: 1f },
        tint = tint,
    )
}

@Composable
private fun VoiceKeyPreview(voice: Voice) = RemoteTheme { VoiceKey(voice, onClick = {}, Modifier.width(RemoteDimens.menuWidth / 2).height(RemoteDimens.keyHeight)) }

@Preview
@Composable
private fun VoiceOffPreview() = VoiceKeyPreview(Voice.OFF)

@Preview
@Composable
private fun VoiceStartingPreview() = VoiceKeyPreview(Voice.STARTING)

@Preview
@Composable
private fun VoiceListeningPreview() = VoiceKeyPreview(Voice.LISTENING)

@Preview
@Composable
private fun VoiceProcessingPreview() = VoiceKeyPreview(Voice.PROCESSING)
