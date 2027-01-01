package com.tvremote.firetv

import com.tvremote.core.AtvAddress
import com.tvremote.core.AtvException
import com.tvremote.core.TvPairing
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

const val FIRE_TV_PAIRING_CODE_LENGTH = 4

private const val ANSWER_TRIES = 3
private val ANSWER_WAIT = 1.seconds

class FireTvPairing(
    address: AtvAddress,
    launcherPort: Int = LAUNCHER_PORT,
    remotePort: Int = REMOTE_PORT,
) : TvPairing {
    private val tv = FireTvApi(address, launcherPort, remotePort)

    override var token: String = ""
        private set

    override suspend fun start(clientName: String): Unit = withContext(Dispatchers.IO) {
        tv.start()
        val reply = tv.call("POST", "/v1/FireTV/pin/display", JSONObject().put("friendlyName", clientName))
        if (!reply.isOk) throw AtvException.PairingRejected(reply.status)
    }

    override suspend fun finish(code: String): String = withContext(Dispatchers.IO) {
        if (code.length != FIRE_TV_PAIRING_CODE_LENGTH || code.any { it !in '0'..'9' }) throw AtvException.WrongCode()
        token = askForToken(code)
        checkNotNull(tv.tvKey)
    }

    private suspend fun askForToken(code: String): String {
        repeat(ANSWER_TRIES) {
            val reply = tv.call("POST", "/v1/FireTV/pin/verify", JSONObject().put("pin", code))
            if (reply.status in 400..499) throw AtvException.WrongCode()
            if (!reply.isOk) throw AtvException.PairingRejected(reply.status)
            val answer = reply.json().optString("description")
            when {
                answer.isEmpty() -> throw AtvException.WrongCode()
                // Not ready yet.
                answer == "OK" -> delay(ANSWER_WAIT)
                // It becomes a header of every command.
                answer.any { it !in '!'..'~' } -> throw IOException("Invalid token")
                else -> return answer
            }
        }
        throw IOException("The TV did not finish pairing")
    }

    override fun close() = tv.close()
}
