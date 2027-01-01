package com.tvremote.appletv

import android.view.KeyEvent
import com.tvremote.core.AtvAddress
import com.tvremote.core.AtvStatus
import com.tvremote.core.KeyAction
import com.tvremote.core.TextBox
import com.tvremote.core.TvSession
import com.tvremote.core.closeWhenUnacknowledged
import com.tvremote.core.openPlain
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.random.nextInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The control connection to one paired Apple TV. [tvKey] is what [AppleTvPairing.finish] returned. */
class AppleTvSession(
    private val address: AtvAddress,
    private val port: Int,
    private val identity: AppleTvIdentity,
    private val tvKey: String,
    private val clientName: String,
    /** For debugging only. */
    private val onMessage: (String) -> Unit = {},
    private val silenceLimit: Duration = 16.seconds,
    private val statusInterval: Duration = 10.seconds,
) : TvSession {
    private val _status = MutableStateFlow(AtvStatus())
    override val status: StateFlow<AtvStatus> = _status.asStateFlow()

    /** Messages in one list are sent together or not at all, so that no key stays down. */
    @Volatile
    private var outbox: Channel<List<Map<String, Any?>>>? = null
    private val waiting = ConcurrentHashMap<Long, CompletableDeferred<Map<*, *>>>()
    private val lastId = AtomicInteger(Random.nextInt(1..0xFFFF))

    private val textLock = Any()
    private var textCounter = 0
    private var wantedText: String? = null
    private val textChanges = Channel<Unit>(Channel.CONFLATED)

    /** Only matters while the TV does not tell whether it is awake. */
    private var wasPutToSleep = false

    @Volatile
    private var lastHeardAt: Long? = null
    override val silence: Duration? get() = lastHeardAt?.let { (System.nanoTime() - it).nanoseconds }

    /** How often the TV answered when asked whether it is awake. */
    @Volatile
    override var pings = 0
        private set

    override suspend fun run(): Nothing = coroutineScope {
        val socket = address.openPlain()
        // Blocking reads ignore cancellation; closing the socket is what ends them.
        launch(Dispatchers.IO) {
            try {
                awaitCancellation()
            } finally {
                socket.close()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(address.host, port), CONNECT_TIMEOUT_MS)
                socket.soTimeout = silenceLimit.inWholeMilliseconds.toInt()
                val channel = CompanionChannel(socket)
                channel.verify(identity, tvKey)
                socket.soTimeout = 0
                socket.closeWhenUnacknowledged(silenceLimit)

                val queue = Channel<List<Map<String, Any?>>>(Channel.BUFFERED)
                this@coroutineScope.launch(Dispatchers.IO) {
                    for (messages in queue) messages.forEach { channel.write(Frame.MESSAGE, it) }
                }
                this@coroutineScope.launch { serve(queue) }
                while (true) {
                    val (type, message) = channel.read()
                    lastHeardAt = System.nanoTime()
                    if (type == Frame.MESSAGE && message != null) handle(message)
                }
            }
            error("unreachable")
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            outbox = null
            waiting.clear()
            _status.value = AtvStatus()
            currentCoroutineContext().job.cancelChildren()
        }
    }

    /** The order matters to an Apple TV. Some versions refuse the steps whose answer is not checked. */
    private suspend fun serve(queue: Channel<List<Map<String, Any?>>>) = coroutineScope {
        outbox = queue
        request("_systemInfo", systemInfo()).orFail("its name")
        request("_touchStart", mapOf("_height" to TOUCHPAD, "_tFl" to 0, "_width" to TOUCHPAD))
        request("_sessionStart", mapOf("_srvT" to "com.apple.tvremoteservices", "_sid" to Random.nextInt(1, Int.MAX_VALUE))).orFail("the session")
        _status.update { it.copy(ready = true) }
        request("TVRCSessionStart", mapOf("ProtocolVersionKey" to "1.2"))
        launch { keepTextUpToDate() }
        POWER_EVENTS.forEach { send(event("_interest", mapOf("_regEvents" to listOf(it)))) }
        while (true) {
            // Also notices a dead connection, because nothing acknowledges the question then.
            request("FetchAttentionState")?.let {
                pings++
                updatePower(it)
            }
            delay(statusInterval)
        }
    }

    private fun systemInfo(): Map<String, Any?> {
        val digits = identity.id.filter { it != '-' }.take(12)
        return mapOf(
            "_bf" to 0,
            "_cf" to 512,
            "_clFl" to 128,
            // Without it the TV does not tell when it falls asleep.
            "_i" to digits,
            "_idsID" to identity.id.toByteArray(),
            "_pubID" to digits.chunked(2).joinToString(":").uppercase(),
            "_sf" to 256,
            "_sv" to "170.18",
            "model" to "iPhone10,6",
            "name" to clientName,
        )
    }

    /** The content of the TV's answer, null when it refuses or does not answer. */
    private suspend fun request(name: String, content: Map<String, Any?> = emptyMap()): Map<*, *>? {
        val message = message(name, REQUEST, content)
        val id = message.getValue("_x") as Long
        val answer = CompletableDeferred<Map<*, *>>().also { waiting[id] = it }
        try {
            if (!send(message)) return null
            val reply = withTimeoutOrNull(REPLY_LIMIT) { answer.await() } ?: return null
            return if ("_em" in reply || "_ec" in reply) null else reply["_c"] as? Map<*, *> ?: emptyMap<Any, Any>()
        } finally {
            waiting.remove(id)
        }
    }

    private fun Map<*, *>?.orFail(what: String) = this ?: throw IOException("The TV did not accept $what")

    private fun event(name: String, content: Map<String, Any?>) = message(name, EVENT, content)

    private fun message(name: String, kind: Int, content: Map<String, Any?>) =
        mapOf("_i" to name, "_t" to kind, "_c" to content, "_x" to lastId.incrementAndGet().toLong())

    private fun send(vararg messages: Map<String, Any?>): Boolean = outbox?.trySend(messages.asList())?.isSuccess == true

    private fun handle(message: Map<*, *>) {
        // Not the content, which can be what someone typed.
        onMessage("${message["_i"] ?: "answer"} ${message["_em"] ?: message["_ec"] ?: ""}")
        when (message["_t"]) {
            RESPONSE.toLong() -> waiting.remove(message["_x"])?.complete(message)
            EVENT.toLong() -> {
                val content = message["_c"] as? Map<*, *> ?: return
                when (message["_i"]) {
                    in POWER_EVENTS -> updatePower(content)
                    "_tiStarted" -> showTextBox(content)
                    "_tiStopped" -> showTextBox(emptyMap<Any, Any>())
                }
            }
        }
    }

    private fun updatePower(content: Map<*, *>) {
        val state = content["state"] as? Long ?: return
        if (state in ASLEEP..IDLE) _status.update { it.copy(poweredOn = state != ASLEEP) }
    }

    override fun sendKey(keyCode: Int, action: KeyAction): Boolean {
        if (keyCode == KeyEvent.KEYCODE_POWER) return sendPower()
        val button = BUTTONS[keyCode] ?: return false
        return when (action) {
            KeyAction.PRESS -> send(button(button, isDown = true), button(button, isDown = false))
            KeyAction.HOLD_START -> send(button(button, isDown = true))
            KeyAction.HOLD_END -> send(button(button, isDown = false))
        }
    }

    private fun sendPower(): Boolean {
        val isAsleep = status.value.poweredOn?.not() ?: wasPutToSleep
        return send(button(if (isAsleep) WAKE else SLEEP, isDown = false)).also { if (it) wasPutToSleep = !isAsleep }
    }

    private fun button(button: Int, isDown: Boolean) = message("_hidC", REQUEST, mapOf("_hBtS" to if (isDown) 1 else 2, "_hidC" to button))

    /** Replaces everything in the text box. Of several changes in a row only the last one is sent. */
    override fun sendText(text: String): Boolean {
        if (outbox == null || status.value.textBox == null) return false
        synchronized(textLock) { wantedText = text }
        textChanges.trySend(Unit)
        return true
    }

    override suspend fun speak(sound: Flow<ByteArray>): Boolean = false

    private suspend fun keepTextUpToDate() {
        request("_tiStart")?.let(::showTextBox)
        for (change in textChanges) {
            val text = synchronized(textLock) { wantedText } ?: continue
            // Only a new text session tells which text box is in use now.
            request("_tiStop")
            val content = request("_tiStart") ?: continue
            val session = content.textSession()
            if (session == null) {
                showTextBox(content)
                continue
            }
            send(event("_tiC", mapOf("_tiV" to 1, "_tiD" to clearTextArchive(session.session))))
            if (text.isNotEmpty()) send(event("_tiC", mapOf("_tiV" to 1, "_tiD" to insertTextArchive(session.session, text))))
            synchronized(textLock) {
                // The TV does not report changes. An older text would undo what was typed since.
                if (wantedText == text) {
                    wantedText = null
                    showText(text)
                }
            }
        }
    }

    private fun showTextBox(content: Map<*, *>) = synchronized(textLock) {
        wantedText = null
        showText(content.textSession()?.text)
    }

    private fun showText(text: String?) = _status.update { it.copy(textBox = text?.let { TextBox(++textCounter, label = "", text) }) }

    private fun Map<*, *>.textSession() = (get("_tiD") as? ByteArray)?.let(::readTextSession)

    private companion object {
        const val EVENT = 1
        const val REQUEST = 2
        const val RESPONSE = 3
        const val TOUCHPAD = 1000.0
        const val SLEEP = 12
        const val WAKE = 13
        const val ASLEEP = 1L
        const val IDLE = 4L
        val REPLY_LIMIT = 5.seconds
        val POWER_EVENTS = listOf("SystemStatus", "TVSystemStatus")
        val BUTTONS = mapOf(
            KeyEvent.KEYCODE_DPAD_UP to 1,
            KeyEvent.KEYCODE_DPAD_DOWN to 2,
            KeyEvent.KEYCODE_DPAD_LEFT to 3,
            KeyEvent.KEYCODE_DPAD_RIGHT to 4,
            KeyEvent.KEYCODE_BACK to 5,
            KeyEvent.KEYCODE_DPAD_CENTER to 6,
            KeyEvent.KEYCODE_HOME to 7,
            KeyEvent.KEYCODE_VOLUME_UP to 8,
            KeyEvent.KEYCODE_VOLUME_DOWN to 9,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to 14,
        )
    }
}
