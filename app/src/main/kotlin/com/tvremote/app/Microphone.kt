package com.tvremote.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.tvremote.androidtv.VOICE_SAMPLE_RATE
import java.io.IOException
import kotlin.math.log10
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** 20 ms, so that the screen can move with the voice. */
private const val SLICE_BYTES = VOICE_SAMPLE_RATE / 50 * 2

/** 100 ms, so that the TV can follow while the user speaks. */
private const val PIECE_BYTES = SLICE_BYTES * 5
private const val BUFFERED_PIECES = 10

/**
 * Records for as long as it is collected. Fails with an [IOException] without the permission or a free microphone.
 * [onLevel] hears how loud the voice is, from 0 to 1, more often than there is a new piece of sound.
 */
@SuppressLint("MissingPermission")
internal fun microphone(onLevel: (Float) -> Unit): Flow<ByteArray> = flow {
    val recorder = AudioRecord(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        VOICE_SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
        PIECE_BYTES * BUFFERED_PIECES,
    )
    try {
        if (recorder.state != AudioRecord.STATE_INITIALIZED) throw IOException("No microphone")
        recorder.startRecording()
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("The microphone is taken")
        val loudness = Loudness()
        while (true) {
            val piece = ByteArray(PIECE_BYTES)
            var filled = 0
            while (filled < piece.size) {
                val size = recorder.read(piece, filled, minOf(SLICE_BYTES, piece.size - filled))
                if (size <= 0) throw IOException("The microphone stopped: $size")
                onLevel(loudness.of(piece, filled, size))
                filled += size
            }
            emit(piece)
        }
    } finally {
        recorder.release()
    }
}.flowOn(Dispatchers.IO)

/** Measured on a phone: a normal room is about 36, a voice next to it 57 to 69. */
private const val ROOM = 34f
private const val FALL = 0.1f
private const val RISE = 0.06f
private const val MARGIN = 8f
private const val SPEECH_RANGE = 26f

/** The microphone gives nothing at all for a moment after it is turned on. */
private const val EMPTY = 10f

/** In decibels above silence. Whatever stays equally loud, like a fan, slowly becomes the background and counts as quiet. */
internal class Loudness {
    private var background = ROOM

    fun of(sound: ByteArray, from: Int, size: Int): Float {
        var energy = 0.0
        for (i in from until from + size - 1 step 2) {
            val sample = (sound[i].toInt() and 0xFF) or (sound[i + 1].toInt() shl 8)
            energy += sample.toDouble() * sample
        }
        val level = (10 * log10(energy / (size / 2) + 1)).toFloat()
        if (level < EMPTY) return 0f
        background += if (level < background) (level - background) * FALL else RISE
        return ((level - background - MARGIN) / SPEECH_RANGE).coerceIn(0f, 1f)
    }
}
