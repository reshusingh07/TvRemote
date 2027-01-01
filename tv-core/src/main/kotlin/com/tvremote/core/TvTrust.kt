package com.tvremote.core

import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager

fun X509Certificate.keyFingerprint(): String =
    MessageDigest.getInstance("SHA-256").digest(publicKey.encoded).joinToString("") { "%02x".format(it) }

class WrongKeyException : CertificateException("Unexpected TV key")

fun Throwable.causedByWrongKey(): Boolean =
    generateSequence(this) { it.cause }.any { it is WrongKeyException }

/** TVs sign their own certificates. [expectedKey] is the one from pairing, null only while pairing. */
class PinnedTrustManager(private val expectedKey: String?) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        if (expectedKey != null && chain.first().keyFingerprint() != expectedKey) throw WrongKeyException()
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String): Unit =
        throw CertificateException("Not a server")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
