package com.tvremote.appletv

import com.tvremote.core.AtvException
import java.io.DataInputStream
import java.io.IOException
import java.net.Socket

internal object Frame {
    const val PAIR_START = 3
    const val PAIR_NEXT = 4
    const val VERIFY_START = 5
    const val VERIFY_NEXT = 6
    const val MESSAGE = 8
}

private const val HEADER_BYTES = 4
private const val TAG_BYTES = 16
private const val MAX_FRAME_BYTES = 1 shl 20
private const val PAIRING_DATA = "_pd"

/** Apple's Companion protocol: frames of a type, a length and a packed message. Encrypted after [verify]. One reader and one writer at a time. */
internal class CompanionChannel(socket: Socket) {
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = socket.getOutputStream()
    private var outgoing: CountingKey? = null
    private var incoming: CountingKey? = null

    private class CountingKey(val key: ByteArray) {
        private var count = 0L
        fun nextNonce() = nonce(count++)
    }

    fun encrypt(outgoingKey: ByteArray, incomingKey: ByteArray) {
        outgoing = CountingKey(outgoingKey)
        incoming = CountingKey(incomingKey)
    }

    fun write(type: Int, message: Map<String, Any?>) {
        val plain = packOpack(message)
        val key = outgoing
        val header = header(type, plain.size + if (key == null) 0 else TAG_BYTES)
        output.write(header + if (key == null) plain else seal(key.key, key.nextNonce(), plain, header))
        output.flush()
    }

    /** The message is null when it could not be read, which is no reason to end the connection. */
    fun read(): Pair<Int, Map<*, *>?> {
        val header = ByteArray(HEADER_BYTES).also(input::readFully)
        val size = header.drop(1).fold(0) { size, byte -> (size shl 8) or (byte.toInt() and 0xFF) }
        if (size > MAX_FRAME_BYTES) throw IOException("Invalid message length")
        val body = ByteArray(size).also(input::readFully)
        val key = incoming
        val plain = if (key == null || size == 0) body else unseal(key.key, key.nextNonce(), body, header)
        val message = try {
            unpackOpack(plain) as? Map<*, *>
        } catch (e: IOException) {
            null
        }
        return header[0].toInt() to message
    }

    /** Sends one step of a pairing and returns the TV's answer to it. */
    fun exchange(type: Int, fields: ByteArray, extra: Pair<String, Int>? = null): Map<Int, ByteArray> {
        write(type, listOfNotNull(PAIRING_DATA to fields, extra).toMap())
        val expected = if (type == Frame.PAIR_START || type == Frame.PAIR_NEXT) Frame.PAIR_NEXT else Frame.VERIFY_NEXT
        while (true) {
            val (answerType, answer) = read()
            if (answerType == expected) return readTlv(answer?.get(PAIRING_DATA) as? ByteArray ?: throw IOException("Answer without pairing data"))
        }
    }

    private fun header(type: Int, size: Int) = byteArrayOf(type.toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte())
}

internal fun step(number: Int) = Tlv.STEP to byteArrayOf(number.toByte())

internal fun Map<Int, ByteArray>.required(tag: Int): ByteArray = get(tag) ?: throw IOException("Answer without field $tag")

/** Null when the TV accepted the step. */
internal val Map<Int, ByteArray>.error: Int? get() = get(Tlv.ERROR)?.let { it.firstOrNull()?.toInt() ?: 0 }

/** Both sides prove who they are with the keys they exchanged when pairing. [tvKey] is what [AppleTvPairing.finish] returned. */
internal fun CompanionChannel.verify(identity: AppleTvIdentity, tvKey: String) {
    val mine = Agreement()
    val hello = exchange(Frame.VERIFY_START, writeTlv(step(1), Tlv.PUBLIC_KEY to mine.publicKey), "_auTy" to 4)
    hello.error?.let { throw IOException("The TV refused the connection (error $it)") }
    val theirs = hello.required(Tlv.PUBLIC_KEY)
    val secret = mine.secretWith(theirs)
    val key = deriveKey(secret, "Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info")

    val proof = readTlv(unseal(key, nonce("PV-Msg02"), hello.required(Tlv.ENCRYPTED)))
    val signed = theirs + proof.required(Tlv.IDENTIFIER) + mine.publicKey
    if (!isSignedBy(tvKey.hexToByteArray(), signed, proof.required(Tlv.SIGNATURE))) {
        throw AtvException.IdentityChanged(IOException("Unexpected TV key"))
    }

    val id = identity.id.toByteArray()
    val answer = writeTlv(Tlv.IDENTIFIER to id, Tlv.SIGNATURE to sign(identity.seed, mine.publicKey + id + theirs))
    when (val error = exchange(Frame.VERIFY_NEXT, writeTlv(step(3), Tlv.ENCRYPTED to seal(key, nonce("PV-Msg03"), answer))).error) {
        null -> encrypt(deriveKey(secret, "", "ClientEncrypt-main"), deriveKey(secret, "", "ServerEncrypt-main"))
        Tlv.ERROR_AUTHENTICATION -> throw AtvException.NotPaired(IOException("The TV does not know this phone"))
        else -> throw IOException("The TV refused the connection (error $error)")
    }
}
