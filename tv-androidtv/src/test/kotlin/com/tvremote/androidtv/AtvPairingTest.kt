package com.tvremote.androidtv

import com.tvremote.androidtv.proto.ConfigurationAck
import com.tvremote.androidtv.proto.Options
import com.tvremote.androidtv.proto.OuterMessage
import com.tvremote.androidtv.proto.PairingRequestAck
import com.tvremote.androidtv.proto.SecretAck
import java.io.IOException
import java.math.BigInteger
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class AtvPairingTest {
    private fun key(hexModulus: String) = object : RSAPublicKey {
        override fun getModulus() = BigInteger(hexModulus, 16)
        override fun getPublicExponent(): BigInteger = BigInteger.valueOf(65537)
        override fun getAlgorithm() = "RSA"
        override fun getFormat() = "X.509"
        override fun getEncoded() = ByteArray(0)
    }

    @Test
    fun `secret matches a value computed independently with Python`() {
        val secret = pairingSecret(key("C1" + "11".repeat(7)), key("7F" + "22".repeat(7)), "C5A1B2")
        assertEquals(
            "c535f1cd7034dcf1df1f850a2a523fec9fc5bebd479626df46f8b39abfc1eaa0",
            assertNotNull(secret).joinToString("") { "%02x".format(it) },
        )
    }

    @Test
    fun `mistyped and malformed codes are caught on the phone`() {
        val phone = key("C1" + "11".repeat(7))
        val tv = key("7F" + "22".repeat(7))
        listOf("C6A1B2", "C5A1", "C5A1B2C3", "ZZA1B2", "").forEach { assertNull(pairingSecret(phone, tv, it), it) }
    }

    private fun pairingTv(finalStatus: OuterMessage.Status) = FakeTv {
        fun reply(message: OuterMessage) = write(OuterMessage.ADAPTER, message)
        val ok = OuterMessage(protocol_version = 2, status = OuterMessage.Status.STATUS_OK)
        assertEquals("atvremote", read(OuterMessage.ADAPTER).pairing_request?.service_name)
        reply(ok.copy(pairing_request_ack = PairingRequestAck()))
        assertNotNull(read(OuterMessage.ADAPTER).options)
        reply(ok.copy(options = Options()))
        assertNotNull(read(OuterMessage.ADAPTER).configuration)
        reply(ok.copy(configuration_ack = ConfigurationAck()))
        val secret = assertNotNull(read(OuterMessage.ADAPTER).secret).secret
        reply(ok.copy(status = finalStatus, secret_ack = SecretAck(secret)))
    }

    private val phoneKey = TestIdentity.phone.certificate.publicKey as RSAPublicKey
    private val tvKey = TestIdentity.tv.certificate.publicKey as RSAPublicKey

    @Test
    fun `pairing returns the TV's key and a typo can be retried`() = runBlocking {
        pairingTv(OuterMessage.Status.STATUS_OK).use { tv ->
            AtvPairing(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.port).use { pairing ->
                pairing.start("Test phone")
                assertFailsWith<AtvException.WrongCode> { pairing.finish("12345") }
                assertEquals(TestIdentity.tv.certificate.keyFingerprint(), pairing.finish(codeFor(phoneKey, tvKey)))
            }
        }
    }

    @Test
    fun `a TV with a known key is recognized before it shows a code`() = runBlocking {
        val asked = CompletableDeferred<Boolean>()
        FakeTv { asked.complete(runCatching { read(OuterMessage.ADAPTER) }.isSuccess) }.use { tv ->
            AtvPairing(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.port).use { pairing ->
                assertEquals(TestIdentity.tv.fingerprint, pairing.start("Test phone", setOf("other", TestIdentity.tv.fingerprint)))
            }
            assertEquals(false, withTimeout(5.seconds) { asked.await() })
        }
    }

    private fun assertCannotStart(tv: FakeTv) = runBlocking<Unit> {
        tv.use {
            AtvPairing(AtvAddress("127.0.0.1"), TestIdentity.phone.client, it.port).use { pairing ->
                assertFailsWith<IOException> { pairing.start("Test phone") }
            }
        }
    }

    @Test
    fun `a reply without a status is a failure the app can report`() = assertCannotStart(
        FakeTv {
            read(OuterMessage.ADAPTER)
            // Without any fields, so without the required status too.
            write(ConfigurationAck.ADAPTER, ConfigurationAck())
            read(OuterMessage.ADAPTER)
        },
    )

    @Test
    fun `a TV key that is not RSA is refused before the TV shows a code`() {
        var wasAsked = false
        assertCannotStart(
            FakeTv(TestIdentity.tvWithoutRsa) {
                read(OuterMessage.ADAPTER)
                wasAsked = true
            },
        )
        assertEquals(false, wasAsked)
    }

    private fun FakeTv.Peer.showCode() = repeat(3) {
        read(OuterMessage.ADAPTER)
        write(OuterMessage.ADAPTER, OuterMessage(protocol_version = 2, status = OuterMessage.Status.STATUS_OK))
    }

    private fun assertEndsBy(end: FakeTv.Peer.() -> Unit) = runBlocking<Unit> {
        val isOver = CountDownLatch(1)
        FakeTv {
            showCode()
            isOver.await()
            end()
        }.use { tv ->
            AtvPairing(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.port).use { pairing ->
                pairing.start("Test phone")
                assertNull(withTimeoutOrNull(300.milliseconds) { pairing.awaitEnd() }, "the code is still good")
                isOver.countDown()
                withTimeout(5.seconds) { pairing.awaitEnd() }
                assertFailsWith<IOException> { pairing.finish(codeFor(phoneKey, tvKey)) }
            }
        }
    }

    @Test
    fun `notices that the TV hangs up while it shows the code`() = assertEndsBy { }

    @Test
    fun `notices that the pairing is cancelled on the TV`() = assertEndsBy {
        write(OuterMessage.ADAPTER, OuterMessage(protocol_version = 2, status = OuterMessage.Status.STATUS_ERROR))
        // Stays connected, so that only the message can tell.
        runCatching { read(OuterMessage.ADAPTER) }
    }

    @Test
    fun `closing ends the wait for the TV`() = runBlocking {
        FakeTv {
            showCode()
            read(OuterMessage.ADAPTER)
        }.use { tv ->
            val pairing = AtvPairing(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.port)
            pairing.start("Test phone")
            pairing.close()
            withTimeout(5.seconds) { pairing.awaitEnd() }
        }
    }

    @Test
    fun `a code refused by the TV is a wrong code`() = runBlocking<Unit> {
        pairingTv(OuterMessage.Status.STATUS_BAD_SECRET).use { tv ->
            AtvPairing(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.port).use { pairing ->
                pairing.start("Test phone")
                assertFailsWith<AtvException.WrongCode> { pairing.finish(codeFor(phoneKey, tvKey)) }
            }
        }
    }
}
