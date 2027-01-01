package com.tvremote.firetv

import com.tvremote.core.AtvAddress
import com.tvremote.core.AtvException
import com.tvremote.core.causedByWrongKey
import java.io.Closeable
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import org.json.JSONException
import org.json.JSONObject

internal const val LAUNCHER_PORT = 8009
internal const val REMOTE_PORT = 8080

/** The same on every Fire TV. What protects the TV is the token from pairing. */
private const val API_KEY = "0987654321"
private const val REMOTE_APP = "/apps/FireTVRemote"
private val START_LIMIT = 15.seconds
private val START_CHECK = 300.milliseconds

/**
 * What Amazon's phone app talks to, not documented by Amazon. The remote service only runs after the launcher on
 * another port was asked to start it, which also turns the screen on.
 */
internal class FireTvApi(
    address: AtvAddress,
    launcherPort: Int,
    remotePort: Int,
    tvKey: String? = null,
    private val token: String = "",
) : Closeable {
    private val launcher = HttpClient(address, launcherPort)
    private val remote = HttpClient(address, remotePort, isSecure = true, tvKey)

    @Volatile
    private var isClosed = false

    val tvKey: String? get() = remote.tvKey

    /** Neither starts the remote service nor wakes the TV. */
    fun isThere(): Boolean = launcher.request("GET", REMOTE_APP).isOk

    /** Also wakes the TV when the service is running already. */
    suspend fun start() {
        launcher.request("POST", REMOTE_APP, mapOf("Content-Type" to "text/plain"))
        val start = TimeSource.Monotonic.markNow()
        while (true) {
            try {
                return remote.connect()
            } catch (e: IOException) {
                if (e.causedByWrongKey()) throw AtvException.IdentityChanged(e)
                if (isClosed || start.elapsedNow() > START_LIMIT) throw IOException("The remote service did not start", e)
            }
            delay(START_CHECK)
        }
    }

    /** Throws a [java.net.ConnectException] when the remote service is not running. */
    fun call(method: String, path: String, body: JSONObject? = null): Reply = try {
        val headers = mapOf("x-api-key" to API_KEY, "Content-Type" to "application/json; charset=utf-8")
        remote.request(method, path, if (token.isEmpty()) headers else headers + ("x-client-token" to token), body?.toString().orEmpty())
    } catch (e: IOException) {
        throw if (e.causedByWrongKey()) AtvException.IdentityChanged(e) else e
    }

    override fun close() {
        isClosed = true
        launcher.close()
        remote.close()
    }
}

internal fun Reply.json(): JSONObject = try {
    JSONObject(body)
} catch (e: JSONException) {
    throw IOException("Unexpected answer", e)
}
