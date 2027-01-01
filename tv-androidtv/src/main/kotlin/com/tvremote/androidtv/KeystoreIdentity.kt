package com.tvremote.androidtv

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.security.auth.x500.X500Principal

private const val PROVIDER = "AndroidKeyStore"
private const val ALIAS = "androidtv-client"

/**
 * This phone's identity, which every paired TV knows. Created on first use, but only when [mayCreate]: a new one has to be
 * paired again. Slow the first time; call off the main thread. Throws [AtvException.NoPhoneKey].
 */
fun loadKeystoreIdentity(mayCreate: Boolean): ClientIdentity = fromKeystore { keyStore ->
    if (mayCreate && !keyStore.containsAlias(ALIAS)) createKey()
}

/** Every TV has to be paired again afterwards. Throws [AtvException.NoPhoneKey]. */
fun replaceKeystoreIdentity(): ClientIdentity = fromKeystore { createKey() }

private fun fromKeystore(prepare: (KeyStore) -> Unit): ClientIdentity = try {
    val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
    prepare(keyStore)
    ClientIdentity(
        checkNotNull(keyStore.getKey(ALIAS, null)) { "No key" } as PrivateKey,
        checkNotNull(keyStore.getCertificate(ALIAS)) { "No certificate" } as X509Certificate,
    )
} catch (e: Exception) {
    // Phones fail here in many ways, and several are unchecked exceptions.
    throw AtvException.NoPhoneKey(e)
}

private fun createKey() {
    val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
        .setKeySize(2048)
        .setCertificateSubject(X500Principal("CN=TvRemote"))
        .setDigests(
            KeyProperties.DIGEST_NONE,
            KeyProperties.DIGEST_SHA256,
            KeyProperties.DIGEST_SHA384,
            KeyProperties.DIGEST_SHA512,
        )
        .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
        // Conscrypt pads TLS signatures itself: https://github.com/google/conscrypt/issues/1201
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .build()
    KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, PROVIDER).run {
        initialize(spec)
        generateKeyPair()
    }
}
