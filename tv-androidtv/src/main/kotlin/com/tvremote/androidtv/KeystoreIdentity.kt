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

/** Creates this phone's identity on first use. Slow the first time; call off the main thread. */
fun loadKeystoreIdentity(): ClientIdentity {
    val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
    if (!keyStore.containsAlias(ALIAS)) createKey()
    return ClientIdentity(
        keyStore.getKey(ALIAS, null) as PrivateKey,
        keyStore.getCertificate(ALIAS) as X509Certificate,
    )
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
