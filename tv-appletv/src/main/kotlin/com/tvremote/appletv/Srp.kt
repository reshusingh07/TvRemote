package com.tvremote.appletv

import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest
import org.bouncycastle.crypto.agreement.srp.SRP6StandardGroups
import org.bouncycastle.util.BigIntegers

/** SRP-6a as HomeKit uses it: both sides prove that they know the code without sending it. */
internal object Srp {
    const val USER = "Pair-Setup"
    val prime: BigInteger = SRP6StandardGroups.rfc5054_3072.n
    val generator: BigInteger = SRP6StandardGroups.rfc5054_3072.g
    val size = (prime.bitLength() + 7) / 8
    val multiplier = number(hash(prime.unsigned(), generator.padded()))

    fun hash(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-512").run {
        parts.forEach(::update)
        digest()
    }

    fun number(bytes: ByteArray) = BigInteger(1, bytes)
    fun BigInteger.unsigned(): ByteArray = BigIntegers.asUnsignedByteArray(this)
    fun BigInteger.padded(): ByteArray = BigIntegers.asUnsignedByteArray(size, this)

    fun codeKey(code: String, salt: ByteArray) = number(hash(salt, hash("$USER:$code".toByteArray())))

    fun clientProof(salt: ByteArray, clientKey: ByteArray, tvKey: ByteArray, sessionKey: ByteArray): ByteArray {
        val group = hash(prime.unsigned()).zip(hash(generator.unsigned())) { a, b -> (a.toInt() xor b.toInt()).toByte() }.toByteArray()
        return hash(group, hash(USER.toByteArray()), salt, clientKey, tvKey, sessionKey)
    }
}

internal class SrpClient(code: String, salt: ByteArray, tvKey: ByteArray, randomSecret: () -> ByteArray = { randomBytes(KEY_BYTES) }) {
    val publicKey: ByteArray
    val sessionKey: ByteArray
    val proof: ByteArray

    init {
        val theirs = Srp.number(tvKey)
        // Zero would make the secret the same for every code.
        if (tvKey.size > Srp.size || theirs.mod(Srp.prime).signum() == 0) throw IOException("Invalid key")
        val codeKey = Srp.codeKey(code, salt)
        val base = theirs.subtract(Srp.multiplier.multiply(Srp.generator.modPow(codeKey, Srp.prime))).mod(Srp.prime)
        var mine: ByteArray
        var shared: ByteArray
        do {
            val secret = Srp.number(randomSecret())
            mine = with(Srp) { generator.modPow(secret, prime).unsigned() }
            val scramble = Srp.number(Srp.hash(with(Srp) { number(mine).padded() }, with(Srp) { theirs.padded() }))
            shared = with(Srp) { base.modPow(secret.add(scramble.multiply(codeKey)), prime).unsigned() }
            // Implementations disagree on whether leading zeros count, so numbers that have any are avoided.
        } while (mine.size < Srp.size || shared.size < Srp.size)
        publicKey = mine
        sessionKey = Srp.hash(shared)
        proof = Srp.clientProof(salt, publicKey, tvKey, sessionKey)
    }

    fun isProvenBy(tvProof: ByteArray): Boolean = MessageDigest.isEqual(tvProof, Srp.hash(publicKey, proof, sessionKey))
}
