package com.tvremote.appletv

import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FormatsTest {
    private val message = mapOf("_i" to "_hidC", "_t" to 2, "_c" to mapOf("_hBtS" to 1, "_hidC" to 6), "_x" to 4660)

    @Test
    fun `packs messages like pyatv, which real Apple TVs understand`() {
        assertEquals("e4425f69455f68696443425f740a425f63e2455f6842745309a10e425f78313412", packOpack(message).toHexString())
        assertEquals(message.toString(), unpackOpack(packOpack(message)).toString())
    }

    @Test
    fun `reads the examples of the format's description`() {
        assertEquals(mapOf("a" to false, "b" to "test", "c" to "test"), unpackOpack("e3416102416244746573744163a2".hexToByteArray()))
        assertEquals(mapOf("a" to "b"), unpackOpack("ef4161416203".hexToByteArray()))
        assertEquals(listOf("a"), unpackOpack("df416103".hexToByteArray()))
        assertEquals(listOf("foo", "bar", "foo", "bar"), unpackOpack("d443666f6f43626172a0a1".hexToByteArray()))
    }

    @Test
    fun `positive numbers stay positive for an Apple TV, which reads the top bit as a minus sign`() {
        for (border in listOf(0x28, 0x80, 0xFF, 0x8000, 0xFF80, 0xFFFF, 0x10000, 0x7FFFFFFF, 0x80000000, 0xFFFFFFFF)) {
            for (number in border - 1..border + 1) assertEquals(number, unpackOpack(packOpack(number)))
        }
        assertEquals("3280ff0000", packOpack(0xFF80).toHexString())
        assertEquals(-5L, unpackOpack(packOpack(-5)))
    }

    @Test
    fun `text, bytes and collections of every length survive`() {
        for (size in listOf(0, 1, 14, 15, 32, 33, 255, 256, 300)) {
            assertEquals("x".repeat(size), unpackOpack(packOpack("x".repeat(size))))
            assertContentEquals(ByteArray(size) { 3 }, unpackOpack(packOpack(ByteArray(size) { 3 })) as ByteArray)
            assertEquals(List(size) { "item $it" }.take(200), unpackOpack(packOpack(List(size) { "item $it" }.take(200))))
        }
    }

    @Test
    fun `malformed data only ever fails as unreadable`() {
        val samples = listOf<Pair<ByteArray, (ByteArray) -> Any?>>(
            packOpack(message) to ::unpackOpack,
            writeTlv(step(1), Tlv.SALT to ByteArray(300)) to ::readTlv,
            insertTextArchive(ByteArray(16), "lofi") to ::readPlist,
        )
        val random = Random(1)
        for ((valid, read) in samples) {
            val cut = valid.indices.map(valid::copyOf)
            val damaged = List(20_000) { valid.copyOf().also { bytes -> repeat(3) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() } } }
            for (bytes in cut + damaged) {
                try {
                    read(bytes)
                } catch (e: IOException) {
                    // Expected. Anything else would crash the app.
                }
            }
        }
        packOpack(message).let { valid -> valid.indices.forEach { assertFailsWith<IOException>("cut at $it") { unpackOpack(valid.copyOf(it)) } } }
        assertFailsWith<IOException> { unpackOpack(ByteArray(10_000) { 0xD1.toByte() }) }
        assertFailsWith<IOException> { readTlv(byteArrayOf(1, 5, 0)) }
    }

    @Test
    fun `long pairing fields are split and joined again`() {
        val key = ByteArray(384) { it.toByte() }
        val written = writeTlv(step(3), Tlv.PUBLIC_KEY to key)
        assertEquals(3 + 384 + 4, written.size)
        assertContentEquals(key, readTlv(written)[Tlv.PUBLIC_KEY])
    }

    @Test
    fun `text changes name the text box and keep every letter`() {
        for (text in listOf("lofi", "टीवी 📺", "a".repeat(300))) {
            val root = readPlist(insertTextArchive("0123456789abcdef".toByteArray(), text)) as Map<*, *>
            assertEquals(text, (root["\$objects"] as List<*>)[3])
        }
    }

    @Test
    fun `only Apple TVs are found, not Macs or HomePods`() {
        assertTrue(isAppleTv(mapOf("rpMd" to "AppleTV14,1".toByteArray())))
        assertTrue(isAppleTv(mapOf("rpmd" to "AppleTV6,2".toByteArray())))
        assertFalse(isAppleTv(mapOf("rpMd" to "AudioAccessory5,1".toByteArray())))
        assertFalse(isAppleTv(mapOf("rpFl" to "0x20000".toByteArray(), "rpMd" to null)))
    }
}
