package com.tvremote.androidtv

import com.tvremote.androidtv.proto.RemoteAppLinkLaunchRequest
import com.tvremote.androidtv.proto.RemoteConfigure
import com.tvremote.androidtv.proto.RemoteDeviceInfo
import com.tvremote.androidtv.proto.RemoteDirection
import com.tvremote.androidtv.proto.RemoteEditInfo
import com.tvremote.androidtv.proto.RemoteImeBatchEdit
import com.tvremote.androidtv.proto.RemoteImeObject
import com.tvremote.androidtv.proto.RemoteKeyInject
import com.tvremote.androidtv.proto.RemoteMessage
import com.tvremote.androidtv.proto.RemotePingResponse
import com.tvremote.androidtv.proto.RemoteSetActive
import com.tvremote.androidtv.proto.RemoteTextFieldStatus
import com.tvremote.androidtv.proto.RemoteVoiceBegin
import com.tvremote.androidtv.proto.RemoteVoiceEnd
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString

data class Volume(val level: Int, val max: Int, val muted: Boolean)

/**
 * The text box that is in use on the TV. Every report has another [counter], also when the text is the same.
 * [field] only changes when the TV moves on to another text field.
 */
data class TextBox(val counter: Int, val label: String, val text: String, val field: Int = 0)

data class AtvStatus(
    val ready: Boolean = false,
    val model: String? = null,
    val poweredOn: Boolean? = null,
    val volume: Volume? = null,
    val foregroundApp: String? = null,
    val textBox: TextBox? = null,
    val features: Int = 0,
    val lastRejected: String? = null,
) {
    val hasVoice: Boolean get() = features and VOICE != 0
}

/** In samples of 16 bits per second, one channel. */
const val VOICE_SAMPLE_RATE = 16_000

private const val VOICE = 8

enum class KeyAction { PRESS, HOLD_START, HOLD_END }

/** The control connection to one paired TV. [tvKey] is the fingerprint returned by [AtvPairing.finish]. */
class AtvSession(
    private val address: AtvAddress,
    private val identity: ClientIdentity,
    private val tvKey: String,
    private val port: Int = REMOTE_PORT,
    /** For debugging only: messages can contain text from the TV's input fields. */
    private val onMessage: (String) -> Unit = {},
    /** The TV pings once nothing was exchanged for 5 seconds, so this much silence from both sides means it is gone. */
    private val silenceLimit: Duration = 16.seconds,
    /** From the first attempt to reach the TV. Its pings do not count: a TV can send those without ever being ready. */
    private val readyLimit: Duration = 8.seconds,
) {
    private val _status = MutableStateFlow(AtvStatus())
    val status: StateFlow<AtvStatus> = _status.asStateFlow()

    @Volatile
    private var outbox: Channel<RemoteMessage>? = null
    private val textField = TextFieldCounters()

    /** A TV also asks for sound whenever one of its apps records. Only what the user started may be answered. */
    @Volatile
    private var isVoiceWanted = false
    private val voiceSession = MutableStateFlow<Int?>(null)

    @Volatile
    private var lastHeardAt: Long? = null

    @Volatile
    private var lastExchangeAt = 0L

    /** Null before the first message. Normally long while keys are sent: the TV answers none and pings only when idle. */
    val silence: Duration? get() = lastHeardAt?.let { (System.nanoTime() - it).nanoseconds }

    @Volatile
    var pings = 0
        private set

    /** Connects and serves the connection until it is lost, then throws. Cancel to disconnect. */
    suspend fun run(): Nothing = coroutineScope {
        val plain = address.openPlain()
        var socket: Socket = plain
        var isTvVerified = false
        // Blocking reads ignore cancellation; closing the socket is what ends them.
        launch(Dispatchers.IO) {
            try {
                awaitCancellation()
            } finally {
                socket.close()
            }
        }
        launch { withTimeoutOrNull(readyLimit) { status.first { it.ready } } ?: throw AtvException.NotReady() }
        try {
            withContext(Dispatchers.IO) {
                val tls = plain.startTls(address, port, identity, tvKey, onVerified = { isTvVerified = true }).also { socket = it }
                tls.soTimeout = silenceLimit.inWholeMilliseconds.toInt()
                tls.startHandshake()
                tls.soTimeout = 0
                plain.closeWhenUnacknowledged(silenceLimit)
                lastExchangeAt = System.nanoTime()
                this@coroutineScope.launch { failWhenSilent() }

                val queue = Channel<RemoteMessage>(Channel.BUFFERED)
                this@coroutineScope.launch(Dispatchers.IO) {
                    for (message in queue) {
                        tls.outputStream.writeMessage(RemoteMessage.ADAPTER, message)
                        lastExchangeAt = System.nanoTime()
                    }
                }
                var hasStarted = false
                while (true) {
                    val message = tls.inputStream.readMessage(RemoteMessage.ADAPTER)
                    lastHeardAt = System.nanoTime()
                    lastExchangeAt = System.nanoTime()
                    if (message.remote_ping_request == null) onMessage(message.toString()) else pings++
                    handle(message)?.let { queue.send(it) }
                    if (message.remote_start != null && !hasStarted) {
                        hasStarted = true
                        this@coroutineScope.launch(Dispatchers.IO) {
                            delay(SETTLE_TIME)
                            outbox = queue
                            _status.update { it.copy(ready = true) }
                        }
                    }
                }
            }
            error("unreachable")
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw when {
                e.causedByWrongKey() -> AtvException.IdentityChanged(e)
                isTvVerified && e.isRefusalByTv() -> AtvException.NotPaired(e)
                else -> e
            }
        } finally {
            currentCoroutineContext().job.cancelChildren()
            outbox = null
            _status.update { AtvStatus(model = it.model) }
        }
    }

    private suspend fun failWhenSilent(): Nothing {
        while (true) {
            val left = silenceLimit - (System.nanoTime() - lastExchangeAt).nanoseconds
            if (left <= Duration.ZERO) throw SocketTimeoutException("The TV went silent")
            delay(left)
        }
    }

    /** False when not connected. Keys are never kept for later: a late key press would surprise the user. */
    fun sendKey(keyCode: Int, action: KeyAction = KeyAction.PRESS): Boolean {
        val direction = when (action) {
            KeyAction.PRESS -> RemoteDirection.SHORT
            KeyAction.HOLD_START -> RemoteDirection.START_LONG
            KeyAction.HOLD_END -> RemoteDirection.END_LONG
        }
        return send(RemoteMessage(remote_key_inject = RemoteKeyInject(keyCode, direction)))
    }

    /**
     * Types into the focused field. Whether it appends or replaces depends on the TV app.
     * Right after a delete key a real TV garbles it, so wait until [AtvStatus.textBox] shows the deletion.
     */
    fun sendText(text: String): Boolean {
        val edit = RemoteEditInfo(insert = 1, text_field_status = RemoteImeObject(text.length, text.length, text))
        return send(RemoteMessage(remote_ime_batch_edit = RemoteImeBatchEdit(textField.ime, textField.field, listOf(edit))))
    }

    /** The TV does not confirm that anything opened. */
    fun openLink(link: String): Boolean =
        // The TV answers an empty link by dropping the connection.
        link.isNotBlank() && send(RemoteMessage(remote_app_link_launch_request = RemoteAppLinkLaunchRequest(link)))

    /**
     * Opens the TV's voice search and lets it hear [sound] until it has heard enough. One at a time.
     * [sound] is only collected once the TV listens. False when it does not, or when the connection is lost meanwhile.
     */
    suspend fun speak(sound: Flow<ByteArray>): Boolean {
        isVoiceWanted = true
        try {
            if (!status.value.hasVoice || !sendKey(KEYCODE_SEARCH)) return false
            val id = withTimeoutOrNull(VOICE_START_LIMIT) { voiceSession.filterNotNull().first() } ?: return false
            send(RemoteMessage(remote_voice_begin = RemoteVoiceBegin(id, VOICE_SAMPLE_RATE, CHANNEL_IN_MONO, ENCODING_PCM_16BIT)))
            try {
                withTimeoutOrNull(SPEECH_LIMIT) {
                    sound.takeWhile { voiceSession.value == id && send(RemoteMessage(remote_voice_payload = it.toByteString())) }.collect()
                }
            } finally {
                if (voiceSession.value == id) send(RemoteMessage(remote_voice_end = RemoteVoiceEnd(id)))
            }
            return outbox != null
        } finally {
            isVoiceWanted = false
            voiceSession.value = null
        }
    }

    private fun send(message: RemoteMessage): Boolean = outbox?.trySend(message)?.isSuccess == true

    private fun handle(message: RemoteMessage): RemoteMessage? {
        textField.update(message)
        message.remote_configure?.let { configure ->
            val features = configure.features and WANTED_FEATURES
            _status.update { it.copy(model = configure.device_info?.model, features = features) }
            val device = RemoteDeviceInfo(unknown1 = 1, unknown2 = "1", package_name = "atvremote", app_version = "1.0.0")
            return RemoteMessage(remote_configure = RemoteConfigure(features, device))
        }
        if (message.remote_set_active != null) {
            return RemoteMessage(remote_set_active = RemoteSetActive(_status.value.features))
        }
        message.remote_ping_request?.let {
            return RemoteMessage(remote_ping_response = RemotePingResponse(it.val1))
        }
        message.remote_start?.let { start -> _status.update { it.copy(poweredOn = start.started) } }
        message.remote_set_volume_level?.let { volume ->
            _status.update { it.copy(volume = Volume(volume.volume_level, volume.volume_max, volume.volume_muted)) }
        }
        message.remote_ime_key_inject?.let { ime ->
            // Without a text field when the last one was closed.
            _status.update { it.copy(foregroundApp = ime.app_info?.app_package ?: it.foregroundApp, textBox = ime.text_field_status?.toTextBox()) }
        }
        message.remote_ime_show_request?.remote_text_field_status?.let { field ->
            _status.update { it.copy(textBox = field.toTextBox()) }
        }
        message.remote_voice_begin?.let {
            if (isVoiceWanted) {
                isVoiceWanted = false
                voiceSession.value = it.session_id
            }
        }
        message.remote_voice_payload?.let { voiceSession.compareAndSet(RemoteVoiceEnd.ADAPTER.decode(it).session_id, null) }
        message.remote_error?.let { error -> _status.update { it.copy(lastRejected = error.message.toString()) } }
        return null
    }

    private fun RemoteTextFieldStatus.toTextBox() = TextBox(counter_field, label, value_, textField.ime)

    private companion object {
        // Ping, keys, text input, voice, power state, volume, app links.
        const val WANTED_FEATURES = 1 or 2 or 4 or VOICE or 32 or 64 or 512
        const val KEYCODE_SEARCH = 84
        const val CHANNEL_IN_MONO = 16
        const val ENCODING_PCM_16BIT = 2

        /** A real TV ignored half of the keys sent as soon as it had started, and none of those sent 100 ms later. */
        val SETTLE_TIME = 150.milliseconds
        val VOICE_START_LIMIT = 5.seconds
        val SPEECH_LIMIT = 10.seconds
    }
}

/** The TV ignores text whose counters do not match its focused field. Batch edits are only a fallback source. */
internal class TextFieldCounters {
    @Volatile
    var ime = 0
        private set

    @Volatile
    var field = 0
        private set
    private var hasIme = false
    private var hasField = false

    fun update(message: RemoteMessage) {
        message.remote_ime_key_inject?.let {
            ime = it.app_info?.counter ?: 0
            field = it.text_field_status?.counter_field ?: 0
            hasIme = ime != 0
            hasField = field != 0
        }
        message.remote_ime_show_request?.remote_text_field_status?.let {
            field = it.counter_field
            hasField = true
        }
        message.remote_ime_batch_edit?.let {
            if (!hasIme) ime = it.ime_counter
            if (!hasField) field = it.field_counter
        }
    }
}
