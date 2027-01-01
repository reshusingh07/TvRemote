package com.tvremote.androidtv

import com.tvremote.androidtv.proto.Configuration
import com.tvremote.androidtv.proto.Options
import com.tvremote.androidtv.proto.OuterMessage
import com.tvremote.androidtv.proto.PairingRequest
import com.tvremote.androidtv.proto.Secret
import com.tvremote.core.AtvAddress
import com.tvremote.core.AtvException
import com.tvremote.core.TvPairing
import com.tvremote.core.keyFingerprint
import com.tvremote.core.openPlain
import java.io.IOException
import java.math.BigInteger
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString

const val PAIRING_CODE_LENGTH = 6

class AtvPairing(
    private val address: AtvAddress,
    private val identity: ClientIdentity,
    private val port: Int = PAIRING_PORT,
) : TvPairing {
    private val plain: Socket = address.openPlain()

    @Volatile
    private var tls: SSLSocket? = null

    override suspend fun start(clientName: String): Unit = withContext(Dispatchers.IO) {
        val socket = plain.startTls(address, port, identity, expectedKey = null).also { tls = it }
        socket.soTimeout = REPLY_TIMEOUT_MS
        socket.startHandshake()

        val hexCode = Options.Encoding(Options.Encoding.EncodingType.ENCODING_TYPE_HEXADECIMAL, PAIRING_CODE_LENGTH)
        socket.exchange(message(pairing_request = PairingRequest(SERVICE_NAME, clientName)))
        socket.exchange(
            message(options = Options(input_encodings = listOf(hexCode), preferred_role = Options.RoleType.ROLE_TYPE_INPUT)),
        )
        socket.exchange(message(configuration = Configuration(hexCode, Options.RoleType.ROLE_TYPE_INPUT)))
    }

    /**
     * Returns the TV's key fingerprint, to be passed to [AtvSession] from now on.
     * After [AtvException.WrongCode] nothing was sent, so the same attempt can be retried.
     */
    override suspend fun finish(code: String): String = withContext(Dispatchers.IO) {
        val socket = tls ?: throw IOException("Pairing was not started")
        val tvCertificate = socket.session.peerCertificates.first() as X509Certificate
        val secret = pairingSecret(
            identity.certificate.publicKey as RSAPublicKey,
            tvCertificate.publicKey as RSAPublicKey,
            code,
        ) ?: throw AtvException.WrongCode()
        socket.exchange(message(secret = Secret(secret.toByteString())))
        tvCertificate.keyFingerprint()
    }

    override fun close() {
        (tls ?: plain).close()
    }

    private fun SSLSocket.exchange(request: OuterMessage): OuterMessage {
        outputStream.writeMessage(OuterMessage.ADAPTER, request)
        val reply = inputStream.readMessage(OuterMessage.ADAPTER)
        return when (reply.status) {
            OuterMessage.Status.STATUS_OK -> reply
            OuterMessage.Status.STATUS_BAD_SECRET -> throw AtvException.WrongCode()
            else -> throw AtvException.PairingRejected(reply.status.value)
        }
    }

    private fun message(
        pairing_request: PairingRequest? = null,
        options: Options? = null,
        configuration: Configuration? = null,
        secret: Secret? = null,
    ) = OuterMessage(
        protocol_version = 2,
        status = OuterMessage.Status.STATUS_OK,
        pairing_request = pairing_request,
        options = options,
        configuration = configuration,
        secret = secret,
    )

    private companion object {
        const val SERVICE_NAME = "atvremote"
        const val REPLY_TIMEOUT_MS = 10_000
    }
}

/** Null when [code] is malformed or its first byte, a checksum over both keys, does not match. */
internal fun pairingSecret(client: RSAPublicKey, tv: RSAPublicKey, code: String): ByteArray? {
    if (code.length != PAIRING_CODE_LENGTH) return null
    val bytes = code.chunked(2).map { it.toIntOrNull(16)?.toByte() ?: return null }
    val secret = MessageDigest.getInstance("SHA-256").run {
        update(client.modulus.unsignedBytes())
        update(client.publicExponent.unsignedBytes())
        update(tv.modulus.unsignedBytes())
        update(tv.publicExponent.unsignedBytes())
        update(bytes.drop(1).toByteArray())
        digest()
    }
    return secret.takeIf { it[0] == bytes[0] }
}

private fun BigInteger.unsignedBytes(): ByteArray =
    toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
