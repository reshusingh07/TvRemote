package com.tvremote.firetv

import com.tvremote.core.AtvAddress
import com.tvremote.core.PinnedTrustManager
import com.tvremote.core.keyFingerprint
import com.tvremote.core.openPlain
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

private const val CONNECT_TIMEOUT_MS = 4_000
private const val REPLY_TIMEOUT_MS = 8_000
private const val MAX_LINE = 8_192
private const val MAX_HEADERS = 100
private const val MAX_BODY = 1 shl 20

internal class Reply(val status: Int, val body: String) {
    val isOk get() = status in 200..299
}

/**
 * Keeps one connection to a web server on the TV, for one request at a time.
 * Android's own client can neither be tied to a network through an [AtvAddress] nor be closed while it waits.
 */
internal class HttpClient(
    private val address: AtvAddress,
    private val port: Int,
    private val isSecure: Boolean = false,
    tvKey: String? = null,
) : Closeable {
    /** Without one from pairing, the first connection decides which TV this is. */
    @Volatile
    var tvKey: String? = tvKey
        private set

    private val lock = Any()
    private var isClosed = false
    private var socket: Socket? = null
    private var stream: Socket? = null
    private var input: InputStream? = null

    @Synchronized
    fun request(method: String, path: String, headers: Map<String, String> = emptyMap(), body: String = ""): Reply {
        val isReused = input != null
        return try {
            exchange(method, path, headers, body)
        } catch (e: IOException) {
            hangUp()
            // A server may have hung up since the last request, which only shows now.
            if (!isReused || e is SocketTimeoutException) throw e
            try {
                exchange(method, path, headers, body)
            } catch (e: IOException) {
                hangUp()
                throw e
            }
        }
    }

    @Synchronized
    fun connect() {
        if (input == null) open()
    }

    /** From any thread. Ends a request that is waiting. */
    override fun close(): Unit = synchronized(lock) {
        isClosed = true
        socket?.close()
    }

    private fun hangUp() {
        socket?.close()
        input = null
    }

    private fun open() {
        val plain = address.openPlain()
        synchronized(lock) {
            socket = plain
            if (isClosed) plain.close()
        }
        try {
            plain.tcpNoDelay = true
            plain.soTimeout = REPLY_TIMEOUT_MS
            plain.connect(InetSocketAddress(address.host, port), CONNECT_TIMEOUT_MS)
            val next = if (isSecure) secure(plain) else plain
            stream = next
            input = next.getInputStream().buffered()
        } catch (e: IOException) {
            plain.close()
            throw e
        }
    }

    private fun secure(plain: Socket): SSLSocket {
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(PinnedTrustManager(tvKey)), null) }
        return (context.socketFactory.createSocket(plain, address.host, port, true) as SSLSocket).also {
            it.startHandshake()
            tvKey = (it.session.peerCertificates.first() as X509Certificate).keyFingerprint()
        }
    }

    private fun exchange(method: String, path: String, headers: Map<String, String>, body: String): Reply {
        connect()
        val content = body.toByteArray()
        val host = if (':' in address.host) "[${address.host}]" else address.host
        val all = mapOf("Host" to "$host:$port", "Content-Length" to "${content.size}") + headers
        val head = "$method $path HTTP/1.1\r\n" + all.entries.joinToString("") { "${it.key}: ${it.value}\r\n" } + "\r\n"
        checkNotNull(stream).getOutputStream().run {
            write(head.toByteArray() + content)
            flush()
        }
        return readReply(checkNotNull(input))
    }

    private fun readReply(input: InputStream): Reply {
        val status = input.readLine().split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("Not a web server")
        val headers = mutableMapOf<String, String>()
        var count = 0
        while (true) {
            val line = input.readLine().ifEmpty { break }
            if (++count > MAX_HEADERS) throw IOException("Too many headers")
            headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
        }
        val length = headers["content-length"]
        val body = when {
            headers["transfer-encoding"].equals("chunked", ignoreCase = true) -> input.readChunks()
            length != null -> input.readExactly(length.toIntOrNull() ?: throw IOException("Invalid length"))
            status == 204 || status == 304 -> ByteArray(0)
            else -> input.readRest().also { hangUp() }
        }
        if (headers["connection"].equals("close", ignoreCase = true)) hangUp()
        return Reply(status, String(body))
    }
}

private fun InputStream.readLine(): String {
    val line = ByteArrayOutputStream()
    while (true) {
        when (val next = read()) {
            -1 -> throw EOFException("The TV hung up")
            '\n'.code -> return line.toString("UTF-8").trimEnd('\r')
            else -> line.write(next)
        }
        if (line.size() > MAX_LINE) throw IOException("Line too long")
    }
}

private fun InputStream.readExactly(size: Int): ByteArray {
    if (size !in 0..MAX_BODY) throw IOException("Invalid length")
    val bytes = ByteArray(size)
    var at = 0
    while (at < size) {
        val count = read(bytes, at, size - at)
        if (count < 0) throw EOFException("The TV hung up")
        at += count
    }
    return bytes
}

private fun InputStream.readChunks(): ByteArray {
    val body = ByteArrayOutputStream()
    while (true) {
        val size = readLine().substringBefore(';').trim().toIntOrNull(16) ?: throw IOException("Invalid chunk")
        if (size == 0) {
            while (readLine().isNotEmpty()) Unit
            return body.toByteArray()
        }
        if (size < 0 || size > MAX_BODY - body.size()) throw IOException("Answer too long")
        body.write(readExactly(size))
        readLine()
    }
}

private fun InputStream.readRest(): ByteArray {
    val body = ByteArrayOutputStream()
    val part = ByteArray(MAX_LINE)
    while (true) {
        val count = read(part)
        if (count < 0) return body.toByteArray()
        body.write(part, 0, count)
        if (body.size() > MAX_BODY) throw IOException("Answer too long")
    }
}
