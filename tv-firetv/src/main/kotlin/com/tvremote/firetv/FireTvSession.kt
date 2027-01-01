package com.tvremote.firetv

import android.view.KeyEvent
import com.tvremote.core.AtvAddress
import com.tvremote.core.AtvException
import com.tvremote.core.AtvStatus
import com.tvremote.core.KeyAction
import com.tvremote.core.TextBox
import com.tvremote.core.TvSession
import java.io.IOException
import java.net.ConnectException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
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
import org.json.JSONObject

/**
 * A Fire TV answers single requests and reports nothing by itself. Connecting does not wake it: only a command does,
 * or opening the app and every reconnect would turn the TV on.
 */
class FireTvSession(
    private val address: AtvAddress,
    private val token: String,
    private val tvKey: String,
    private val launcherPort: Int = LAUNCHER_PORT,
    private val remotePort: Int = REMOTE_PORT,
    private val checkInterval: Duration = 10.seconds,
    private val textInterval: Duration = 1.seconds,
    private val onMessage: (String) -> Unit = {},
) : TvSession {
    private val _status = MutableStateFlow(AtvStatus())
    override val status: StateFlow<AtvStatus> = _status.asStateFlow()

    private class Command(val canExpire: Boolean, val run: suspend (FireTvApi) -> Unit) {
        val since = TimeSource.Monotonic.markNow()
    }

    @Volatile
    private var commands: Channel<Command>? = null

    /** Whether the remote service answered last time. Only then is it asked anything without a command. */
    @Volatile
    private var isStarted = false
    private var knowsVolume = false

    private val textLock = Any()
    private var textCounter = 0
    private var typedAt: TimeSource.Monotonic.ValueTimeMark? = null

    @Volatile
    private var lastHeard: TimeSource.Monotonic.ValueTimeMark? = null
    override val silence: Duration? get() = lastHeard?.elapsedNow()

    @Volatile
    override var pings = 0
        private set

    override suspend fun run(): Nothing = coroutineScope {
        val tv = FireTvApi(address, launcherPort, remotePort, tvKey, token)
        // Blocking reads ignore cancellation; closing the socket is what ends them.
        launch(Dispatchers.IO) {
            try {
                awaitCancellation()
            } finally {
                tv.close()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                check(tv)
                askForVolume(tv)
                val queue = Channel<Command>(Channel.BUFFERED)
                commands = queue
                _status.update { it.copy(ready = true) }
                launch {
                    for (command in queue) {
                        // Starting the service takes seconds. What was pressed meanwhile would all arrive at once.
                        if (!command.canExpire || command.since.elapsedNow() < EXPIRY) command.run(tv)
                    }
                }
                launch { followTextBox(tv) }
                while (true) {
                    delay(checkInterval)
                    check(tv)
                    pings++
                }
            }
            error("unreachable")
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            commands = null
            isStarted = false
            _status.value = AtvStatus()
            currentCoroutineContext().job.cancelChildren()
        }
    }

    private fun check(tv: FireTvApi) {
        if (!tv.isThere()) throw IOException("No Fire TV answers")
        lastHeard = TimeSource.Monotonic.markNow()
    }

    private fun FireTvApi.ask(method: String, path: String, body: JSONObject? = null): Reply {
        val reply = call(method, path, body)
        isStarted = true
        lastHeard = TimeSource.Monotonic.markNow()
        if (reply.status == 401 || reply.status == 403) throw AtvException.NotPaired(IOException("Status ${reply.status}"))
        // Some versions answer a key with an error and still press it.
        if (!reply.isOk) onMessage("${path.substringAfter("/v1/")} ${reply.status}")
        return reply
    }

    private suspend fun FireTvApi.command(path: String, body: JSONObject? = null): Reply {
        val reply = try {
            ask("POST", path, body)
        } catch (e: ConnectException) {
            start()
            ask("POST", path, body)
        }
        showAwake()
        return reply
    }

    /** Null when the service does not answer, which is no reason to start it or to end the connection. */
    private fun FireTvApi.peek(path: String): Reply? = try {
        ask("GET", path)
    } catch (e: AtvException) {
        throw e
    } catch (e: IOException) {
        isStarted = false
        null
    }

    private fun askForVolume(tv: FireTvApi) {
        val reply = tv.peek("/v1/FireTV") ?: return
        knowsVolume = true
        if (reply.isOk) _status.update { it.copy(hasVolume = reply.jsonOrEmpty().optBoolean("isVolumeControlsSupported", true)) }
    }

    /** It never tells whether the screen is on, so null is as good as on. */
    private fun showAwake() = _status.update { it.copy(poweredOn = null) }

    override fun sendKey(keyCode: Int, action: KeyAction): Boolean {
        if (keyCode == KeyEvent.KEYCODE_POWER) return send(canExpire = true) { it.switchPower() }
        val path = PATHS[keyCode] ?: return false
        return when (action) {
            KeyAction.PRESS -> send(canExpire = true) { it.command(path) }
            KeyAction.HOLD_START -> send(canExpire = true) { it.command(path, KEY_DOWN) }
            KeyAction.HOLD_END -> send(canExpire = false) { it.command(path, KEY_UP) }
        }
    }

    private suspend fun FireTvApi.switchPower() {
        if (status.value.poweredOn == false) {
            start()
            return showAwake()
        }
        try {
            ask("POST", "/v1/FireTV?action=sleep")
            _status.update { it.copy(poweredOn = false, textBox = null) }
        } catch (e: ConnectException) {
            // Most likely it was asleep. This wakes it, and then it must not be sent back to sleep.
            start()
        }
    }

    override fun sendText(text: String): Boolean {
        if (status.value.textBox == null) return false
        return send(canExpire = false) { tv ->
            synchronized(textLock) { typedAt = TimeSource.Monotonic.markNow() }
            if (tv.command("/v1/FireTV/keyboard", JSONObject().put("text", text)).isOk) synchronized(textLock) { showText(text) }
        }
    }

    override suspend fun speak(sound: Flow<ByteArray>): Boolean = false

    private fun send(canExpire: Boolean, run: suspend (FireTvApi) -> Unit): Boolean =
        commands?.trySend(Command(canExpire, run))?.isSuccess == true

    private suspend fun followTextBox(tv: FireTvApi) {
        while (true) {
            delay(textInterval)
            if (!isStarted || status.value.poweredOn == false) continue
            if (!knowsVolume) askForVolume(tv)
            val reply = tv.peek("/v1/FireTV/keyboard") ?: continue
            if (reply.status == 404) return
            if (!reply.isOk) continue
            val box = reply.jsonOrEmpty()
            val text = if (box.optString("state") in CLOSED) null else box.optString("text")
            synchronized(textLock) {
                // Right after typing it may still report the older text, which would undo what was typed.
                val isSettled = typedAt?.let { it.elapsedNow() > SETTLE } != false
                if ((isSettled || text == null) && text != status.value.textBox?.text) showText(text)
            }
        }
    }

    private fun showText(text: String?) = _status.update { it.copy(textBox = text?.let { TextBox(++textCounter, label = "", text) }) }

    private fun Reply.jsonOrEmpty() = try {
        json()
    } catch (e: IOException) {
        JSONObject()
    }

    private companion object {
        val EXPIRY = 2.seconds
        val SETTLE = 2.seconds
        val CLOSED = setOf("", "hidden")
        val KEY_DOWN get() = JSONObject().put("keyActionType", "keyDown")
        val KEY_UP get() = JSONObject().put("keyActionType", "keyUp")

        /** Also the Go key of the keyboard on the TV. */
        const val PLAY = "/v1/media?action=play"
        val PATHS = mapOf(
            KeyEvent.KEYCODE_DPAD_UP to "dpad_up",
            KeyEvent.KEYCODE_DPAD_DOWN to "dpad_down",
            KeyEvent.KEYCODE_DPAD_LEFT to "dpad_left",
            KeyEvent.KEYCODE_DPAD_RIGHT to "dpad_right",
            KeyEvent.KEYCODE_DPAD_CENTER to "select",
            KeyEvent.KEYCODE_BACK to "back",
            KeyEvent.KEYCODE_HOME to "home",
            KeyEvent.KEYCODE_MENU to "menu",
            KeyEvent.KEYCODE_VOLUME_UP to "volume_up",
            KeyEvent.KEYCODE_VOLUME_DOWN to "volume_down",
        ).mapValues { "/v1/FireTV?action=${it.value}" } +
            mapOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to PLAY, KeyEvent.KEYCODE_ENTER to PLAY)
    }
}
