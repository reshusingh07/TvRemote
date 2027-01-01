package com.tvremote.appletv

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Expected values come from other implementations: srptools, Python's cryptography and RFC 8439. */
class CryptoTest {
    private val salt = "beb25379d1a8581eb5a727673a2441ee".hexToByteArray()
    private val secret = "60975527035cf2ad1989806f0407210bc81edc04e2762a56afd529ddda2d4393".hexToByteArray()
    private val tvKey = (
        "b1cf33f44d5f3a24871419f82b22aadfe5c80102614ede6ed22ac5cb399d2a304a5e53f0c7fad0aeed291c26cc61554e218ffe0ba7e56208ab88bbfa745f62a3" +
            "e370df4c7dc72d9bb729a7c639f70c62605cf39f5fd2cc317ddbd75913f4a455bde2de62828b22dff606c6e5a4afeec79cfeb127455a44f6f31f8473d2e7b8f3" +
            "62c965d30993ff708503de072076e1ae3a12758838f089c106e6330585ccff3629703226b4c6d26b6fd47b67ece0ec70d13b5ef5402f15ed432261a7dc96d9f0" +
            "2233bbd32bcba8418d5f16ee7de11612d8ec0e3bb5e6cef5ddb16fa39d09d1be057a99ff89cdc9cecd714f847cb06aaeb32ce0b3e26a477a690bf908880eff86" +
            "ae3c9e51ba37872eee0891981392d27036a1b9265ca7999c7e04e59993f61d906af8839119a2543caddeae49cccc68e43155c49b39ef8e989d0826f67a7c2982" +
            "062e1b5c96c345e9f0a08b4c39a4891954eed6191f85ececefedac1caeb40312bf889b5b4f3490a15ca4f908bfa5e5478f8c316226aade3431397d424a400a3a"
        ).hexToByteArray()

    @Test
    fun `the code check matches another implementation, with a code that starts with zero`() {
        val srp = SrpClient("0427", salt, tvKey) { secret }
        assertEquals(
            "71f46d1d2c9ec34bdc2f84272e74d959c24c07326f1e7c5313a525fcac3c2b98",
            MessageDigest.getInstance("SHA-256").digest(srp.publicKey).toHexString(),
        )
        assertEquals(
            "f7014a3c73fe9bf279c5a6a79376050786868fff56f2f22a2a84519619a7a7236b624170a2d0a3f3af9908b016782b1dfd38fea901370df3b70c2be09f9dffa6",
            srp.sessionKey.toHexString(),
        )
        assertEquals(
            "3327d89ede3bc63410a610f1d7b376df50c9585e4fb0a2dc220e3a79e5cd7bacec3599c1e2ed093959944687ed03c035121aa170f02315db1b7c5c51d62ab742",
            srp.proof.toHexString(),
        )
        val tvProof =
            "4660a6f9db3ef134af876c1233d9bc9e3291313f7f305840a6e1a86e1077ee75656abe57bec53ddbbe1d2aa8c68111e32bbed9117c920e6b41f296fd4665c11a".hexToByteArray()
        assertTrue(srp.isProvenBy(tvProof))
        assertFalse(srp.isProvenBy(tvProof.copyOf().also { it[0] = 0 }))
    }

    @Test
    fun `numbers with leading zeros are not used, because TVs may count them differently`() {
        val secrets = mutableListOf(byteArrayOf(1), secret)
        assertEquals(Srp.size, SrpClient("0427", salt, tvKey) { secrets.removeFirst() }.publicKey.size)
        assertEquals(0, secrets.size)
    }

    @Test
    fun `a TV key that would make every code right is refused`() {
        for (key in listOf(byteArrayOf(0), with(Srp) { prime.unsigned() }, ByteArray(500) { 1 })) {
            assertFailsWith<IOException> { SrpClient("0427", salt, key) }
        }
    }

    @Test
    fun `derived keys match another implementation, also without salt`() {
        val derived = deriveKey("secret".toByteArray(), "Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info")
        assertEquals("9ba61fd9bf136fa77d322023e40aa03824f6d4d1b2524654e5342ef8ec94d468", derived.toHexString())
        assertEquals("21acb72f2b0ed448ef5bae5dc0169d07b832513078b0227e4b5c7a95a9ef6cbe", deriveKey("secret".toByteArray(), "", "ClientEncrypt-main").toHexString())
    }

    @Test
    fun `encryption matches RFC 8439 and notices any change`() {
        val key = ByteArray(32) { (0x80 + it).toByte() }
        val nonce = "070000004041424344454647".hexToByteArray()
        val header = "50515253c0c1c2c3c4c5c6c7".hexToByteArray()
        val plain = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it.".toByteArray()
        val sealed = seal(key, nonce, plain, header)
        assertEquals("d31a8d34648e60db7b86afbc53ef7ec2", sealed.copyOf(16).toHexString())
        assertEquals("1ae10b594f09e26a7e902ecbd0600691", sealed.takeLast(16).toByteArray().toHexString())
        assertContentEquals(plain, unseal(key, nonce, sealed, header))
        sealed[3] = 0
        assertFailsWith<IOException> { unseal(key, nonce, sealed, header) }
        assertEquals("0201000000000000" + "00000000", nonce(0x102).toHexString())
    }

    @Test
    fun `this phone's key survives a restart encrypted, and is only replaced when it cannot be opened anymore`() {
        val directory = Files.createTempDirectory("appletv").toFile()
        val file = File(directory, "identity")
        val key = SecretKeySpec(ByteArray(32) { 1 }, "AES")
        val first = loadIdentity(file, key)
        assertFalse(file.readBytes().toHexString().contains(first.seed.toHexString()))
        loadIdentity(file, key).let { assertEquals(first.id to first.seed.toHexString(), it.id to it.seed.toHexString()) }

        assertFailsWith<Exception> { loadIdentity(file, SecretKeySpec(ByteArray(3), "AES")) }
        assertEquals(first.id, loadIdentity(file, key).id, "kept after another failure")

        val replaced = loadIdentity(file, SecretKeySpec(ByteArray(32) { 2 }, "AES"))
        assertNotEquals(first.id, replaced.id)
        file.writeBytes(ByteArray(5))
        assertNotEquals(replaced.id, loadIdentity(file, key).id)
        directory.deleteRecursively()
    }
}
