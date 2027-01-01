package com.tvremote.firetv

import com.tvremote.androidtv.TestIdentity
import java.io.Closeable
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread

/** On localhost, as other projects describe a Fire TV: the remote service only listens once it was started, which wakes the TV. */
class FakeFireTv(private val pin: String = "0427", private val identity: TestIdentity = TestIdentity.fireTv) : Closeable {
    val token = "iy-oEAw"
    val key get() = identity.fingerprint
    val keys = CopyOnWriteArrayList<String>()
    val requests = CopyOnWriteArrayList<String>()

    @Volatile
    var isAwake = false

    /** Null when no text box is open. */
    @Volatile
    var text: String? = null

    @Volatile
    var hasVolume = true

    @Volatile
    var acceptsPhone = true

    /** How often the answer to a right PIN is that it is not ready. */
    @Volatile
    var unreadyAnswers = 0

    /** Answers keys with this. */
    @Volatile
    var keyStatus = 200

    @Volatile
    var hangsUp = false

    private val launcher = ServerSocket(0)
    val launcherPort get() = launcher.localPort
    val remotePort = ServerSocket(0).use { it.localPort }
    private var remote: ServerSocket? = null
    private val connections = CopyOnWriteArrayList<Socket>()

    init {
        serve(launcher) { it }
    }

    val isStarted get() = remote != null

    @Synchronized
    fun start() {
        isAwake = true
        if (remote != null) return
        val context = SSLContext.getInstance("TLS").apply { init(identity.keyManagers, null, null) }
        remote = ServerSocket(remotePort).also { server ->
            serve(server) { context.socketFactory.createSocket(it, null, it.port, true).apply { (this as javax.net.ssl.SSLSocket).useClientMode = false } }
        }
    }

    /** As after a while without a phone. */
    @Synchronized
    fun stop() {
        remote?.close()
        remote = null
        connections.forEach { it.close() }
    }

    override fun close() {
        launcher.close()
        stop()
    }

    private fun serve(server: ServerSocket, secure: (Socket) -> Socket) = thread(isDaemon = true) {
        while (!server.isClosed) {
            val plain = runCatching { server.accept() }.getOrNull() ?: break
            connections += plain
            thread(isDaemon = true) {
                plain.use { runCatching { secure(it).answer() } }
            }
        }
    }

    private fun Socket.answer() {
        val input = inputStream.buffered()
        while (true) {
            val (method, path) = input.line()?.split(' ') ?: return
            val headers = generateSequence { input.line()?.ifEmpty { null } }.associate { it.substringBefore(": ").lowercase() to it.substringAfter(": ") }
            val body = String(ByteArray(headers["content-length"]?.toInt() ?: 0) { input.read().toByte() })
            requests += "$method $path"
            val (status, answer) = if (localPort == launcherPort) launch(method, path) else control(method, path, headers, body)
            val bytes = answer.toByteArray()
            // Both ways to send a length, in turns.
            val message = if (requests.size % 2 == 0) {
                "HTTP/1.1 $status X\r\nContent-Length: ${bytes.size}\r\n\r\n".toByteArray() + bytes
            } else {
                val chunk = if (bytes.isEmpty()) ByteArray(0) else "${bytes.size.toString(16)}\r\n".toByteArray() + bytes + "\r\n".toByteArray()
                "HTTP/1.1 $status X\r\nTransfer-Encoding: chunked\r\n\r\n".toByteArray() + chunk + "0\r\n\r\n".toByteArray()
            }
            outputStream.write(message)
            outputStream.flush()
            if (hangsUp) return
        }
    }

    private fun InputStream.line(): String? {
        val line = StringBuilder()
        while (true) {
            when (val next = read()) {
                -1 -> return null
                '\n'.code -> return line.toString().trimEnd('\r')
                else -> line.append(next.toChar())
            }
        }
    }

    private fun launch(method: String, path: String): Pair<Int, String> = when {
        path != "/apps/FireTVRemote" -> 404 to ""
        method == "GET" -> 200 to "<service><name>FireTVRemote</name></service>"
        else -> {
            start()
            201 to ""
        }
    }

    private fun control(method: String, path: String, headers: Map<String, String>, body: String): Pair<Int, String> {
        fun field(name: String) = Regex("\"$name\":\"(.*?)\"").find(body)?.groupValues?.get(1)
        if (headers["x-api-key"] != "0987654321") return 403 to description("no key")
        when (path) {
            "/v1/FireTV/pin/display" -> return if (field("friendlyName").isNullOrEmpty()) 400 to "" else 200 to description("OK")
            "/v1/FireTV/pin/verify" -> return 200 to description(if (field("pin") != pin) "" else if (unreadyAnswers-- > 0) "OK" else token)
        }
        if (headers["x-client-token"] != token || !acceptsPhone) return 403 to description("Request unauthorized, missing client token")
        return when {
            path == "/v1/FireTV" -> 200 to "{\"isVolumeControlsSupported\":$hasVolume}"
            path == "/v1/FireTV/keyboard" && method == "GET" ->
                200 to (text?.let { "{\"state\":\"text\",\"text\":\"$it\"}" } ?: "{\"state\":\"hidden\"}")
            path == "/v1/FireTV/keyboard" -> {
                text = field("text")
                200 to description("OK")
            }
            "?action=" in path -> {
                val key = path.substringAfter("?action=")
                keys += listOfNotNull(key, field("keyActionType")).joinToString(" ")
                if (key == "sleep") isAwake = false
                keyStatus to description("OK")
            }
            else -> 404 to ""
        }
    }

    private fun description(text: String) = "{\"description\":\"$text\"}"
}
