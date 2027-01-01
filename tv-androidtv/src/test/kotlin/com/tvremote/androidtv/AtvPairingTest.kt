package com.tvremote.androidtv

import com.tvremote.androidtv.proto.ConfigurationAck
import com.tvremote.androidtv.proto.Options
import com.tvremote.androidtv.proto.OuterMessage
import com.tvremote.androidtv.proto.PairingRequestAck
import com.tvremote.androidtv.proto.SecretAck
import com.tvremote.core.AtvAddress
import com.tvremote.core.AtvException
import com.tvremote.core.keyFingerprint
import java.math.BigInteger
import java.security.interfaces.RSAPublicKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class AtvPairingTest {
    private fun key(hexModulus: String) = object : RSAPublicKey {
        override fun getModulus() = BigInteger(hexModulus, 16)
        override fun getPublicExponent(): BigInteger = BigInteger.valueOf(65537)
        override fun getAlgorithm() = "RSA"
        override fun getFormat() = "X.509"
        override fun getEncoded() = ByteArray(0)
    }

    /** The code a TV holding both keys would display. */
    private fun codeFor(phone: RSAPublicKey, tv: RSAPublicKey): String =
        (0..255).map { "%02XA1B2".format(it) }.single { pairingSecret(phone, tv, it) != null }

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
    fun `a code refused by the TV is a wrong code`() = runBlocking<Unit> {
        pairingTv(OuterMessage.Status.STATUS_BAD_SECRET).use { tv ->
            AtvPairing(AtvAddress("127.0.0.1"), TestIdentity.phone.client, tv.port).use { pairing ->
                pairing.start("Test phone")
                assertFailsWith<AtvException.WrongCode> { pairing.finish(codeFor(phoneKey, tvKey)) }
            }
        }
    }
}
