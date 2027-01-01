package com.tvremote.appletv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val PROVIDER = "AndroidKeyStore"
private const val ALIAS = "appletv-identity"
private const val CIPHER = "AES/GCM/NoPadding"
private const val IV_BYTES = 12
private const val TAG_BITS = 128

/** What Apple TVs remember this phone by. [seed] is secret: whoever has it can control them. */
class AppleTvIdentity(internal val seed: ByteArray, internal val id: String) {
    internal companion object {
        fun create() = AppleTvIdentity(randomBytes(KEY_BYTES), UUID.randomUUID().toString())
    }
}

/** Creates this phone's identity on first use. Call off the main thread. Any failure is an [IOException]. */
fun loadAppleTvIdentity(context: Context): AppleTvIdentity = try {
    // The Android Keystore cannot hold this kind of key before Android 13, so it holds the one that encrypts it.
    val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
    val key = keyStore.getKey(ALIAS, null) as SecretKey? ?: createKey()
    val file = File(context.noBackupFilesDir, "appletv_identity")
    try {
        loadIdentity(file, key)
    } catch (e: KeyPermanentlyInvalidatedException) {
        loadIdentity(file, createKey())
    }
} catch (e: GeneralSecurityException) {
    throw IOException("The Android Keystore failed", e)
} catch (e: ProviderException) {
    throw IOException("The Android Keystore failed", e)
}

/** Starts over only when [key] can never open the file. Any other failure may pass, and a new identity means pairing all TVs again. */
internal fun loadIdentity(file: File, key: SecretKey): AppleTvIdentity {
    if (file.exists()) {
        try {
            return decrypt(file.readBytes(), key)
        } catch (e: AEADBadTagException) {
            file.delete()
        }
    }
    return AppleTvIdentity.create().also { identity ->
        val unfinished = File(file.path + ".new")
        unfinished.writeBytes(encrypt(identity, key))
        Files.move(unfinished.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}

private fun encrypt(identity: AppleTvIdentity, key: SecretKey): ByteArray {
    val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
    return cipher.iv + cipher.doFinal(identity.seed + identity.id.toByteArray())
}

private fun decrypt(bytes: ByteArray, key: SecretKey): AppleTvIdentity {
    if (bytes.size <= IV_BYTES) throw AEADBadTagException("File is too short")
    val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES)) }
    val plain = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
    return AppleTvIdentity(plain.copyOf(KEY_BYTES), String(plain, KEY_BYTES, plain.size - KEY_BYTES))
}

private fun createKey(): SecretKey {
    val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
        init(spec)
        generateKey()
    }
}
