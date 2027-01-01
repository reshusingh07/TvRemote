package com.tvremote.appletv

import com.tvremote.core.AtvAddress
import com.tvremote.core.AtvException
import com.tvremote.core.TvPairing
import com.tvremote.core.openPlain
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val APPLE_PAIRING_CODE_LENGTH = 4

internal const val CONNECT_TIMEOUT_MS = 4_000
private const val REPLY_TIMEOUT_MS = 10_000
private val WITH_CODE = "_pwTy" to 1

/** Unlike an Android TV, an Apple TV shows a new code after a wrong one. */
class AppleTvPairing(
    private val address: AtvAddress,
    private val port: Int,
    private val identity: AppleTvIdentity,
) : TvPairing {
    private var clientName = ""
    private var offer: Offer? = null

    private val lock = Any()
    private var socket: Socket? = null
    private var isClosed = false

    private class Offer(val channel: CompanionChannel, val salt: ByteArray, val tvKey: ByteArray)

    override suspend fun start(clientName: String): Unit = withContext(Dispatchers.IO) {
        this@AppleTvPairing.clientName = clientName
        val channel = CompanionChannel(connect())
        val answer = channel.exchange(Frame.PAIR_START, writeTlv(Tlv.METHOD to byteArrayOf(0), step(1)), WITH_CODE).orRejected()
        offer = Offer(channel, answer.required(Tlv.SALT), answer.required(Tlv.PUBLIC_KEY))
    }

    override suspend fun finish(code: String): String = withContext(Dispatchers.IO) {
        val (channel, salt, tvKey) = offer?.let { Triple(it.channel, it.salt, it.tvKey) } ?: throw IOException("Pairing was not started")
        if (code.length != APPLE_PAIRING_CODE_LENGTH || code.any { it !in '0'..'9' }) throw AtvException.WrongCode()
        val srp = SrpClient(code, salt, tvKey)
        val proof = channel.exchange(
            Frame.PAIR_NEXT,
            writeTlv(step(3), Tlv.PUBLIC_KEY to srp.publicKey, Tlv.PROOF to srp.proof),
            WITH_CODE,
        )
        if (proof.error == Tlv.ERROR_AUTHENTICATION) {
            start(clientName)
            throw AtvException.WrongCode()
        }
        if (!srp.isProvenBy(proof.orRejected().required(Tlv.PROOF))) throw IOException("The TV does not know the code")
        exchangeKeys(channel, srp.sessionKey).toHexString()
    }

    /** From here on only whoever knew the code can read along. */
    private fun exchangeKeys(channel: CompanionChannel, sessionKey: ByteArray): ByteArray {
        val key = deriveKey(sessionKey, "Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info")
        val id = identity.id.toByteArray()
        val publicKey = signingKeyOf(identity.seed)
        val signed = deriveKey(sessionKey, "Pair-Setup-Controller-Sign-Salt", "Pair-Setup-Controller-Sign-Info") + id + publicKey
        val mine = writeTlv(
            Tlv.IDENTIFIER to id,
            Tlv.PUBLIC_KEY to publicKey,
            Tlv.SIGNATURE to sign(identity.seed, signed),
            Tlv.NAME to packOpack(mapOf("name" to clientName)),
        )
        val answer = channel.exchange(Frame.PAIR_NEXT, writeTlv(step(5), Tlv.ENCRYPTED to seal(key, nonce("PS-Msg05"), mine)), WITH_CODE).orRejected()
        // Every connection makes the TV prove that it has the private key, so its signature here adds nothing.
        return readTlv(unseal(key, nonce("PS-Msg06"), answer.required(Tlv.ENCRYPTED))).required(Tlv.PUBLIC_KEY)
    }

    private fun connect(): Socket {
        val next = address.openPlain()
        synchronized(lock) {
            socket?.close()
            socket = next
            if (isClosed) next.close()
        }
        next.tcpNoDelay = true
        next.soTimeout = REPLY_TIMEOUT_MS
        next.connect(InetSocketAddress(address.host, port), CONNECT_TIMEOUT_MS)
        return next
    }

    private fun Map<Int, ByteArray>.orRejected() = also { answer -> answer.error?.let { throw AtvException.PairingRejected(it) } }

    override fun close() = synchronized(lock) {
        isClosed = true
        socket?.close()
        Unit
    }
}
