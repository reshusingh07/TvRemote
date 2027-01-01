package com.tvremote.appletv

import java.io.IOException
import java.security.SecureRandom
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.math.ec.rfc7748.X25519
import org.bouncycastle.math.ec.rfc8032.Ed25519

internal const val KEY_BYTES = 32
private const val TAG_BITS = 128
private const val NONCE_BYTES = 12

internal fun randomBytes(size: Int) = ByteArray(size).also(SecureRandom()::nextBytes)

internal fun deriveKey(secret: ByteArray, salt: String, info: String): ByteArray = ByteArray(KEY_BYTES).also {
    val generator = HKDFBytesGenerator(SHA512Digest())
    generator.init(HKDFParameters(secret, salt.toByteArray(), info.toByteArray()))
    generator.generateBytes(it, 0, it.size)
}

/** ChaCha20-Poly1305. The result ends with a tag of 16 bytes, which also covers [header]. */
internal fun seal(key: ByteArray, nonce: ByteArray, plain: ByteArray, header: ByteArray = ByteArray(0)) = chaCha(true, key, nonce, plain, header)

/** Throws an [IOException] when anything was changed on the way, or the key is another one. */
internal fun unseal(key: ByteArray, nonce: ByteArray, sealed: ByteArray, header: ByteArray = ByteArray(0)) = chaCha(false, key, nonce, sealed, header)

private fun chaCha(isSealing: Boolean, key: ByteArray, nonce: ByteArray, input: ByteArray, header: ByteArray): ByteArray = try {
    val cipher = ChaCha20Poly1305()
    cipher.init(isSealing, AEADParameters(KeyParameter(key), TAG_BITS, nonce, header))
    val output = ByteArray(cipher.getOutputSize(input.size))
    val size = cipher.processBytes(input, 0, input.size, output, 0)
    cipher.doFinal(output, size)
    output
} catch (e: InvalidCipherTextException) {
    throw IOException("Message cannot be decrypted", e)
}

/** Messages of a pairing each have a fixed name, which goes at the end. */
internal fun nonce(name: String): ByteArray = ByteArray(NONCE_BYTES - name.length) + name.toByteArray()

/** Messages of a session are counted, lowest byte first. */
internal fun nonce(count: Long): ByteArray = ByteArray(NONCE_BYTES) { if (it < Long.SIZE_BYTES) (count shr (8 * it)).toByte() else 0 }

internal fun signingKeyOf(seed: ByteArray) = ByteArray(Ed25519.PUBLIC_KEY_SIZE).also { Ed25519.generatePublicKey(seed, 0, it, 0) }

internal fun sign(seed: ByteArray, message: ByteArray) =
    ByteArray(Ed25519.SIGNATURE_SIZE).also { Ed25519.sign(seed, 0, message, 0, message.size, it, 0) }

internal fun isSignedBy(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean =
    publicKey.size == Ed25519.PUBLIC_KEY_SIZE && signature.size == Ed25519.SIGNATURE_SIZE &&
        Ed25519.verify(signature, 0, publicKey, 0, message, 0, message.size)

/** A key pair for one connection. Both sides get the same secret from their own private and the other's public key. */
internal class Agreement {
    private val privateKey = randomBytes(X25519.SCALAR_SIZE)
    val publicKey = ByteArray(X25519.POINT_SIZE).also { X25519.scalarMultBase(privateKey, 0, it, 0) }

    fun secretWith(other: ByteArray): ByteArray {
        val secret = ByteArray(X25519.POINT_SIZE)
        if (other.size != X25519.POINT_SIZE || !X25519.calculateAgreement(privateKey, 0, other, 0, secret, 0)) throw IOException("Invalid key")
        return secret
    }
}
