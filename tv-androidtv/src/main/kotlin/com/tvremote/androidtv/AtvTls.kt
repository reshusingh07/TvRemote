package com.tvremote.androidtv

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.SocketFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import kotlin.time.Duration

const val REMOTE_PORT = 6466
const val PAIRING_PORT = 6467

/** The certificate the TV remembers this phone by. */
class ClientIdentity(val privateKey: PrivateKey, val certificate: X509Certificate)

/** [socketFactory] lets the caller tie the connection to one network, e.g. Wi-Fi without internet. */
data class AtvAddress(
    val host: String,
    val socketFactory: SocketFactory = SocketFactory.getDefault(),
)

internal fun X509Certificate.keyFingerprint(): String =
    MessageDigest.getInstance("SHA-256").digest(publicKey.encoded).joinToString("") { "%02x".format(it) }

internal fun AtvAddress.openPlain(): Socket = socketFactory.createSocket()

/**
 * [expectedKey] is null only while pairing, where the code on the screen proves the TV's key instead.
 * [onVerified] is called during the handshake, once the other side has shown the expected key.
 */
internal fun Socket.startTls(
    address: AtvAddress,
    port: Int,
    identity: ClientIdentity,
    expectedKey: String?,
    onVerified: () -> Unit = {},
): SSLSocket {
    tcpNoDelay = true
    connect(InetSocketAddress(address.host, port), CONNECT_TIMEOUT_MS)
    val context = SSLContext.getInstance("TLS")
    context.init(arrayOf(SingleKeyManager(identity)), arrayOf(PinnedTrustManager(expectedKey, onVerified)), null)
    return context.socketFactory.createSocket(this, address.host, port, true) as SSLSocket
}

/** Notices a dead TV even while keys are being sent, which the TV never answers. */
internal fun Socket.closeWhenUnacknowledged(limit: Duration) {
    try {
        ParcelFileDescriptor.fromSocket(this)?.use {
            Os.setsockoptInt(it.fileDescriptor, OsConstants.IPPROTO_TCP, OsConstants.TCP_USER_TIMEOUT, limit.inWholeMilliseconds.toInt())
        }
    } catch (e: ErrnoException) {
        // Not vital: without it, a dead TV is noticed once the user stops pressing keys.
        Log.w("AtvTls", "No limit on unacknowledged data", e)
    }
}

internal fun Throwable.causedByWrongKey(): Boolean =
    generateSequence(this) { it.cause }.any { it is WrongKeyException }

/**
 * Only a certificate alert means the TV refused this phone. A handshake cut short is also an SSLException, but can be retried.
 * Anyone at the TV's address can send an alert, so it only counts once the TV's key was verified.
 */
internal fun Throwable.isRefusalByTv(): Boolean =
    generateSequence(this) { it.cause }.any { it is SSLException && CERTIFICATE_ALERT.containsMatchIn(it.message.orEmpty()) }

internal class WrongKeyException : CertificateException("Unexpected TV key")

private const val CONNECT_TIMEOUT_MS = 4_000
private const val ALIAS = "client"
private val CERTIFICATE_ALERT = Regex("alert.*(certificate|unknown_ca|access_denied)", RegexOption.IGNORE_CASE)

private class PinnedTrustManager(private val expectedKey: String?, private val onVerified: () -> Unit) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        if (expectedKey != null && chain.first().keyFingerprint() != expectedKey) throw WrongKeyException()
        onVerified()
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String): Unit =
        throw CertificateException("Not a server")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/** Always offers the one certificate; the default manager may offer none when the TV lists accepted issuers. */
private class SingleKeyManager(private val identity: ClientIdentity) : X509ExtendedKeyManager() {
    override fun chooseClientAlias(keyType: Array<String>, issuers: Array<Principal>?, socket: Socket?) = ALIAS
    override fun getClientAliases(keyType: String, issuers: Array<Principal>?) = arrayOf(ALIAS)
    override fun getCertificateChain(alias: String) = arrayOf(identity.certificate)
    override fun getPrivateKey(alias: String) = identity.privateKey
    override fun chooseServerAlias(keyType: String, issuers: Array<Principal>?, socket: Socket?) = null
    override fun getServerAliases(keyType: String, issuers: Array<Principal>?) = null
}
