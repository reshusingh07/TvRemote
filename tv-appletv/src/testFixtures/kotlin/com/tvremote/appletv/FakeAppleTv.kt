package com.tvremote.appletv

import java.io.Closeable
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** An Apple TV on localhost. Shows [codes] one after the other, and remembers paired phones until [forgetPhones]. */
class FakeAppleTv(private val codes: List<String> = listOf("0427"), seed: Byte = 7) : Closeable {
    private val server = ServerSocket(0)
    private val seed = ByteArray(KEY_BYTES) { seed }
    private val id = "5D797FD3-3538-427E-A47B-A32FC6CF3A6A".toByteArray()
    private val phones = mutableMapOf<String, ByteArray>()
    private val connections = CopyOnWriteArrayList<Connection>()
    private var shownCodes = 0

    val port: Int get() = server.localPort

    /** What a phone gets from pairing. */
    val key: String = signingKeyOf(this.seed).toHexString()

    /** Like "6 down". */
    val buttons = CopyOnWriteArrayList<String>()
    val requests = CopyOnWriteArrayList<String>()

    /** Null while no text box is in use. */
    @Volatile
    var text: String? = null
        set(value) {
            val wasOpen = field != null
            field = value
            if (wasOpen != (value != null)) connections.forEach { it.tell(if (value != null) "_tiStarted" else "_tiStopped", textContent()) }
        }

    @Volatile
    var isAwake = true
        set(value) {
            field = value
            connections.forEach { it.tell("SystemStatus", mapOf("state" to powerState())) }
        }

    /** Answered with an error, like some tvOS versions do. */
    @Volatile
    var refused = emptySet<String>()

    /** Error for the first step of a pairing, 3 means "wait". */
    @Volatile
    var pairingError: Int? = null

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    val connection = Connection(socket)
                    runCatching { socket.use { connection.serve() } }
                    connections -= connection
                }
            }
        }
    }

    fun remember(phone: AppleTvIdentity) {
        phones[phone.id] = signingKeyOf(phone.seed)
    }

    fun forgetPhones() = phones.clear()

    fun hangUp() = connections.forEach { it.hangUp() }

    override fun close() {
        server.close()
        hangUp()
    }

    private fun powerState() = if (isAwake) 3 else 1

    private fun textContent(): Map<String, Any?> = text?.let {
        val archive = mapOf(
            "\$top" to mapOf("sessionUUID" to Uid(1), "documentState" to Uid(2)),
            "\$objects" to listOf("\$null", SESSION, mapOf("docSt" to Uid(3)), mapOf("contextBeforeInput" to Uid(4)), it),
        )
        mapOf("_tiD" to writePlist(archive))
    }.orEmpty()

    private inner class Connection(private val socket: Socket) {
        private val channel = CompanionChannel(socket)

        fun hangUp() = socket.close()

        fun serve() {
            while (true) {
                val (type, message) = channel.read()
                val fields = (message?.get("_pd") as? ByteArray)?.let(::readTlv)
                when (type) {
                    Frame.PAIR_START -> pair()
                    Frame.VERIFY_START -> verifyPhone(checkNotNull(fields))
                    Frame.MESSAGE -> answer(checkNotNull(message))
                }
            }
        }

        private fun reply(type: Int, vararg fields: Pair<Int, ByteArray>) = channel.write(type, mapOf("_pd" to writeTlv(*fields)))

        private fun next(): Map<Int, ByteArray> = readTlv(channel.read().second?.get("_pd") as? ByteArray ?: throw IOException("Nothing to pair with"))

        private fun pair() = with(Srp) {
            pairingError?.let { return reply(Frame.PAIR_NEXT, step(2), Tlv.ERROR to byteArrayOf(it.toByte())) }
            val salt = ByteArray(16) { it.toByte() }
            val verifier = generator.modPow(codeKey(codes[shownCodes++ % codes.size], salt), prime)
            val secret = number(randomBytes(KEY_BYTES))
            val mine = multiplier.multiply(verifier).add(generator.modPow(secret, prime)).mod(prime)
            reply(Frame.PAIR_NEXT, step(2), Tlv.SALT to salt, Tlv.PUBLIC_KEY to mine.unsigned())

            val attempt = next()
            val theirs = number(attempt.required(Tlv.PUBLIC_KEY))
            val scramble = number(hash(theirs.padded(), mine.padded()))
            val sessionKey = hash(theirs.multiply(verifier.modPow(scramble, prime)).modPow(secret, prime).unsigned())
            val proof = attempt.required(Tlv.PROOF)
            if (!proof.contentEquals(clientProof(salt, theirs.unsigned(), mine.unsigned(), sessionKey))) {
                return reply(Frame.PAIR_NEXT, step(4), Tlv.ERROR to byteArrayOf(Tlv.ERROR_AUTHENTICATION.toByte()))
            }
            reply(Frame.PAIR_NEXT, step(4), Tlv.PROOF to hash(theirs.unsigned(), proof, sessionKey))

            val key = deriveKey(sessionKey, "Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info")
            val phone = readTlv(unseal(key, nonce("PS-Msg05"), next().required(Tlv.ENCRYPTED)))
            val phoneId = phone.required(Tlv.IDENTIFIER)
            val phoneKey = phone.required(Tlv.PUBLIC_KEY)
            val signed = deriveKey(sessionKey, "Pair-Setup-Controller-Sign-Salt", "Pair-Setup-Controller-Sign-Info") + phoneId + phoneKey
            check(isSignedBy(phoneKey, signed, phone.required(Tlv.SIGNATURE)))
            phones[String(phoneId)] = phoneKey
            val answer = writeTlv(Tlv.IDENTIFIER to id, Tlv.PUBLIC_KEY to signingKeyOf(seed))
            reply(Frame.PAIR_NEXT, step(6), Tlv.ENCRYPTED to seal(key, nonce("PS-Msg06"), answer))
        }

        private fun verifyPhone(hello: Map<Int, ByteArray>) {
            val mine = Agreement()
            val theirs = hello.required(Tlv.PUBLIC_KEY)
            val secret = mine.secretWith(theirs)
            val key = deriveKey(secret, "Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info")
            val proof = writeTlv(Tlv.IDENTIFIER to id, Tlv.SIGNATURE to sign(seed, mine.publicKey + id + theirs))
            reply(Frame.VERIFY_NEXT, step(2), Tlv.PUBLIC_KEY to mine.publicKey, Tlv.ENCRYPTED to seal(key, nonce("PV-Msg02"), proof))

            val phone = readTlv(unseal(key, nonce("PV-Msg03"), next().required(Tlv.ENCRYPTED)))
            val phoneId = phone.required(Tlv.IDENTIFIER)
            val known = phones[String(phoneId)]
            if (known == null || !isSignedBy(known, theirs + phoneId + mine.publicKey, phone.required(Tlv.SIGNATURE))) {
                return reply(Frame.VERIFY_NEXT, step(4), Tlv.ERROR to byteArrayOf(Tlv.ERROR_AUTHENTICATION.toByte()))
            }
            reply(Frame.VERIFY_NEXT, step(4))
            channel.encrypt(deriveKey(secret, "", "ServerEncrypt-main"), deriveKey(secret, "", "ClientEncrypt-main"))
            connections += this
        }

        fun tell(event: String, content: Map<String, Any?>) = synchronized(channel) {
            channel.write(Frame.MESSAGE, mapOf("_i" to event, "_t" to 1, "_c" to content, "_x" to 1234))
        }

        private fun answer(message: Map<*, *>) {
            val name = message["_i"] as String
            val content = message["_c"] as Map<*, *>
            requests += name
            when (name) {
                "_hidC" -> press(content["_hidC"] as Long, isDown = content["_hBtS"] == 1L)
                "_tiC" -> change(readPlist(content["_tiD"] as ByteArray) as Map<*, *>)
            }
            if (message["_t"] != 2L) return
            val result = when (name) {
                in refused -> mapOf("_em" to "No request handler", "_ec" to 58822)
                "_sessionStart" -> mapOf("_c" to mapOf("_sid" to 5555))
                "_tiStart" -> mapOf("_c" to textContent())
                "FetchAttentionState" -> mapOf("_c" to mapOf("state" to powerState()))
                else -> mapOf("_c" to emptyMap<String, Any>())
            }
            synchronized(channel) { channel.write(Frame.MESSAGE, result + mapOf("_t" to 3, "_x" to message["_x"])) }
        }

        private fun press(button: Long, isDown: Boolean) {
            buttons += "$button ${if (isDown) "down" else "up"}"
            if (button == 12L) isAwake = false
            if (button == 13L) isAwake = true
        }

        private fun change(archive: Map<*, *>) {
            val objects = archive["\$objects"] as List<*>
            fun Any?.follow(key: String) = (this as? Map<*, *>)?.get(key)?.let { if (it is Uid) objects[it.index] else it }
            val change = archive["\$top"].follow("textOperations")
            check(SESSION.contentEquals(change.follow("targetSessionUUID").follow("NS.uuidbytes") as ByteArray))
            (change.follow("textToAssert") as String?)?.let { text = it }
            (change.follow("keyboardOutput").follow("insertionText") as String?)?.let { text += it }
        }
    }

    private companion object {
        val SESSION = "0123456789abcdef".toByteArray()
    }
}

/** For tests outside this module. */
fun testIdentity(): AppleTvIdentity = AppleTvIdentity.create()
