package com.tvremote.androidtv

import com.tvremote.androidtv.proto.Configuration
import com.tvremote.androidtv.proto.Options
import com.tvremote.androidtv.proto.OuterMessage
import com.tvremote.androidtv.proto.PairingRequest
import com.tvremote.androidtv.proto.Secret
import java.io.Closeable
import java.io.IOException
import java.math.BigInteger
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString

const val PAIRING_CODE_LENGTH = 6

/** One pairing attempt: [start] makes the TV show a code, [finish] sends it back. */
class AtvPairing(
    private val address: AtvAddress,
    private val identity: ClientIdentity,
    private val port: Int = PAIRING_PORT,
) : Closeable {
    private val plain: Socket = address.openPlain()

    @Volatile
    private var tls: SSLSocket? = null

    private val isAnswerDue = AtomicBoolean()
    private val answers = Channel<OuterMessage>(Channel.CONFLATED)
    private var listening: Job? = null

    /** Returns the TV's key when it is one of [knownKeys]. The TV then shows no code. */
    suspend fun start(clientName: String, knownKeys: Set<String> = emptySet()): String? = withContext(Dispatchers.IO) {
        val socket = plain.startTls(address, port, identity, expectedKey = null).also { tls = it }
        socket.soTimeout = REPLY_TIMEOUT_MS
        socket.startHandshake()
        socket.tvCertificate().keyFingerprint().let { if (it in knownKeys) return@withContext it }
        // The code is a checksum over both RSA keys, so without one the TV should not even show it.
        if (socket.tvCertificate().publicKey !is RSAPublicKey) throw IOException("The TV's key is not an RSA key")

        val hexCode = Options.Encoding(Options.Encoding.EncodingType.ENCODING_TYPE_HEXADECIMAL, PAIRING_CODE_LENGTH)
        socket.exchange(message(pairing_request = PairingRequest(SERVICE_NAME, clientName)))
        socket.exchange(
            message(options = Options(input_encodings = listOf(hexCode), preferred_role = Options.RoleType.ROLE_TYPE_INPUT)),
        )
        socket.exchange(message(configuration = Configuration(hexCode, Options.RoleType.ROLE_TYPE_INPUT)))
        socket.soTimeout = CODE_TIMEOUT_MS
        listening = CoroutineScope(Dispatchers.IO).launch { listen(socket) }
        null
    }

    /** Once [start] made the TV show a code: returns when that code is of no more use, also after [close]. */
    suspend fun awaitEnd() {
        listening?.join()
    }

    /** The only reader while the TV shows its code. Ends with the connection. */
    private fun listen(socket: SSLSocket) {
        try {
            while (true) {
                val message = socket.inputStream.readMessage(OuterMessage.ADAPTER)
                // Unasked, a TV only says that the pairing was cancelled there or took too long.
                if (!isAnswerDue.getAndSet(false)) throw AtvException.PairingRejected(message.status.value)
                answers.trySend(message)
            }
        } catch (e: IOException) {
            answers.close(e)
        }
    }

    /**
     * Returns the TV's key fingerprint, to be passed to [AtvSession] from now on.
     * After [AtvException.WrongCode] nothing was sent, so the same attempt can be retried.
     */
    suspend fun finish(code: String): String = withContext(Dispatchers.IO) {
        val socket = tls ?: throw IOException("Pairing was not started")
        val tvCertificate = socket.tvCertificate()
        val secret = pairingSecret(
            identity.certificate.publicKey as RSAPublicKey,
            tvCertificate.publicKey as RSAPublicKey,
            code,
        ) ?: throw AtvException.WrongCode()
        isAnswerDue.set(true)
        socket.outputStream.writeMessage(OuterMessage.ADAPTER, message(secret = Secret(secret.toByteString())))
        val answer = withTimeoutOrNull(REPLY_TIMEOUT_MS.milliseconds) { answers.receive() }
        (answer ?: throw SocketTimeoutException("The TV did not answer the code")).requireOk()
        tvCertificate.keyFingerprint()
    }

    override fun close() {
        (tls ?: plain).close()
    }

    private fun SSLSocket.tvCertificate() = session.peerCertificates.first() as X509Certificate

    private fun SSLSocket.exchange(request: OuterMessage) {
        outputStream.writeMessage(OuterMessage.ADAPTER, request)
        inputStream.readMessage(OuterMessage.ADAPTER).requireOk()
    }

    private fun OuterMessage.requireOk() = when (status) {
        OuterMessage.Status.STATUS_OK -> Unit
        OuterMessage.Status.STATUS_BAD_SECRET -> throw AtvException.WrongCode()
        else -> throw AtvException.PairingRejected(status.value)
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

        /** For a TV that loses power and can no longer say that the pairing is over. */
        const val CODE_TIMEOUT_MS = 600_000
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
