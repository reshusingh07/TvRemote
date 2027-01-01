package com.tvremote.core

import java.io.Closeable
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class Volume(val level: Int, val max: Int, val muted: Boolean)

/** The text box that is in use on the TV. Every report has another [counter], also when the text is the same. */
data class TextBox(val counter: Int, val label: String, val text: String)

data class AtvStatus(
    val ready: Boolean = false,
    val model: String? = null,
    val poweredOn: Boolean? = null,
    val volume: Volume? = null,
    /** False when the TV said that it cannot change the volume. */
    val hasVolume: Boolean = true,
    val foregroundApp: String? = null,
    val textBox: TextBox? = null,
    val features: Int = 0,
    val lastRejected: String? = null,
) {
    val hasVoice: Boolean get() = features and VOICE != 0

    companion object {
        const val VOICE = 8
    }
}

enum class KeyAction { PRESS, HOLD_START, HOLD_END }

/** The control connection to one paired TV. Commands return false when not connected. */
interface TvSession {
    val status: StateFlow<AtvStatus>

    /** How long ago the TV was last heard, null before the first message. */
    val silence: Duration?
    val pings: Int

    /** Connects and serves the connection until it is lost, then throws. Cancel to disconnect. */
    suspend fun run(): Nothing

    /** [keyCode] is one of Android's, whatever the TV is. */
    fun sendKey(keyCode: Int, action: KeyAction = KeyAction.PRESS): Boolean

    /** Adds to the text box of an Android TV, but replaces everything in the one of any other TV. */
    fun sendText(text: String): Boolean
    suspend fun speak(sound: Flow<ByteArray>): Boolean
}

/** One pairing attempt: [start] makes the TV show a code, [finish] sends it back. */
interface TvPairing : Closeable {
    suspend fun start(clientName: String)

    /** Returns the TV's key for [SavedTv.key]. After [AtvException.WrongCode] it can be called again. */
    suspend fun finish(code: String): String

    /** For [SavedTv.token], known after [finish]. */
    val token: String get() = ""
}
