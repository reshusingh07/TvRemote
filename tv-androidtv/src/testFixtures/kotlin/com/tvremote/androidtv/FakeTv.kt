package com.tvremote.androidtv

import com.squareup.wire.ProtoAdapter
import com.tvremote.androidtv.proto.RemoteConfigure
import com.tvremote.androidtv.proto.RemoteMessage
import com.tvremote.androidtv.proto.RemoteSetActive
import com.tvremote.androidtv.proto.RemoteStart
import java.io.Closeable
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** Real TLS on localhost, asking for a client certificate like a TV does. [serve] runs once per connection. */
class FakeTv(
    private val identity: TestIdentity = TestIdentity.tv,
    acceptClient: Boolean = true,
    private val serve: Peer.() -> Unit,
) : Closeable {
    private val server = ServerSocket(0)
    val port: Int get() = server.localPort

    init {
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                if (!acceptClient) throw CertificateException("Unknown phone")
            }

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS")
        context.init(identity.keyManagers, arrayOf(trust), null)
        thread(isDaemon = true) {
            while (!server.isClosed) {
                runCatching { server.accept().use { it.serveTls(context) } }
            }
        }
    }

    /** The plain socket outlives a failed handshake for a moment, so the refusal reaches the client before the hang-up. */
    private fun Socket.serveTls(context: SSLContext) {
        val tls = context.socketFactory.createSocket(this, null, port, false) as SSLSocket
        tls.useClientMode = false
        tls.needClientAuth = true
        try {
            tls.startHandshake()
        } catch (e: SSLException) {
            Thread.sleep(300)
            throw e
        }
        Peer(tls).serve()
        tls.close()
    }

    override fun close() = server.close()

    class Peer(private val socket: SSLSocket) {
        val clientCertificate get() = socket.session.peerCertificates.first() as X509Certificate
        fun <T> read(adapter: ProtoAdapter<T>): T = socket.inputStream.readMessage(adapter)
        fun <T> write(adapter: ProtoAdapter<T>, message: T) = socket.outputStream.writeMessage(adapter, message)
    }
}

/** What a TV says until the remote may be used. */
fun FakeTv.Peer.greet() {
    write(RemoteMessage.ADAPTER, RemoteMessage(remote_configure = RemoteConfigure(features = 639)))
    read(RemoteMessage.ADAPTER)
    write(RemoteMessage.ADAPTER, RemoteMessage(remote_set_active = RemoteSetActive()))
    read(RemoteMessage.ADAPTER)
    write(RemoteMessage.ADAPTER, RemoteMessage(remote_start = RemoteStart(started = true)))
}

/** The code a TV holding both keys would display. */
fun codeFor(phone: RSAPublicKey, tv: RSAPublicKey): String =
    (0..255).map { "%02XA1B2".format(it) }.single { pairingSecret(phone, tv, it) != null }

class TestIdentity private constructor(name: String, key: List<String> = listOf("-keyalg", "RSA", "-keysize", "2048")) {
    private val password = "password".toCharArray()
    private val store: KeyStore

    init {
        val directory = Files.createTempDirectory("tvremote").toFile()
        val file = File(directory, "$name.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val process = ProcessBuilder(
            keytool, "-genkeypair", "-alias", "key", *key.toTypedArray(), "-dname", "CN=$name",
            "-storetype", "PKCS12", "-keystore", file.path, "-storepass", String(password),
        ).redirectErrorStream(true).redirectOutput(File(directory, "log")).start()
        check(process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0) { File(directory, "log").readText() }
        store = file.inputStream().use { KeyStore.getInstance("PKCS12").apply { load(it, password) } }
        directory.deleteRecursively()
    }

    val fingerprint get() = certificate.keyFingerprint()
    val certificate get() = store.getCertificate("key") as X509Certificate
    val client get() = ClientIdentity(store.getKey("key", password) as PrivateKey, certificate)
    val keyManagers
        get() = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(store, password) }.keyManagers

    companion object {
        val tv by lazy { TestIdentity("tv") }
        val phone by lazy { TestIdentity("phone") }

        /** Pairing codes are only defined for RSA keys. */
        val tvWithoutRsa by lazy { TestIdentity("tv", listOf("-keyalg", "EC", "-groupname", "secp256r1")) }
    }
}
