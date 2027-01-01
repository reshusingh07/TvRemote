package com.tvremote.androidtv

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class DiscoveryTest {
    private val service = "_androidtvremote2._tcp.local"

    private fun DataOutputStream.name(vararg labels: String, end: () -> Unit = { writeByte(0) }) {
        labels.forEach {
            writeByte(it.toByteArray().size)
            write(it.toByteArray())
        }
        end()
    }

    private fun DataOutputStream.pointer(offset: Int) = writeShort(0xC000 or offset)

    private fun packet(records: Int, isAnswer: Boolean = true, body: DataOutputStream.() -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            writeShort(0)
            writeShort(if (isAnswer) 0x8400 else 0)
            writeShort(0)
            writeShort(records)
            writeInt(0)
            body()
        }
        return bytes.toByteArray()
    }

    /** Written like the TV does: the instance name points back at the service name, at offset 12. */
    private fun DataOutputStream.ptr(name: String, ttl: Int = 4500, type: String = service) {
        name(*type.split('.').toTypedArray())
        writeShort(12)
        writeShort(1)
        writeInt(ttl)
        writeShort(name.toByteArray().size + 3)
        name(name) { pointer(12) }
    }

    @Test
    fun `reads the TV name, also with spaces, dots and other scripts`() {
        for (name in listOf("R3G", "Living Room 2.0", "टीवी")) {
            assertEquals(listOf(Announcement(name, leaving = false)), parseAnnouncements(packet(1) { ptr(name) }))
        }
    }

    @Test
    fun `a TV saying goodbye is leaving`() {
        assertEquals(listOf(Announcement("R3G", leaving = true)), parseAnnouncements(packet(1) { ptr("R3G", ttl = 0) }))
    }

    @Test
    fun `finds the TV after records of other services`() {
        val answer = packet(2) {
            ptr("Speaker", type = "_googlecast._tcp.local")
            ptr("R3G")
        }
        assertEquals(listOf("R3G"), parseAnnouncements(answer).map { it.name })
    }

    @Test
    fun `questions, including our own, are not TVs`() {
        assertEquals(emptyList(), parseAnnouncements(mdnsQuery()))
        assertEquals(emptyList(), parseAnnouncements(packet(1, isAnswer = false) { ptr("R3G") }))
    }

    @Test
    fun `malformed packets are ignored`() {
        val valid = packet(1) { ptr("R3G") }
        valid.indices.forEach { assertEquals(emptyList(), parseAnnouncements(valid.copyOf(it)), "cut at $it") }
        assertEquals(emptyList(), parseAnnouncements(packet(1) { pointer(12) }), "pointer to itself")
        assertEquals(emptyList(), parseAnnouncements(packet(65_535) { ptr("R3G") }), "more records than data")
    }

    @Test
    fun `both searches add up, and the address that just answered wins`() {
        val found = mapOf("A" to listOf(DiscoveredTv("A", "10.0.0.1", null)), "B" to listOf(DiscoveredTv("B", "10.0.0.2", null)))
        val merged = mergeTvs(found, answering = mapOf("B" to listOf("10.0.0.9"), "C" to listOf("10.0.0.3")))
        assertEquals(listOf("A" to "10.0.0.1", "B" to "10.0.0.9", "C" to "10.0.0.3"), merged.map { it.name to it.host })
    }

    @Test
    fun `a TV that answers from IPv4 and IPv6 is one TV`() {
        val ipv6 = "fe80::1%wlan0"
        val found = mapOf("R3G" to listOf(DiscoveredTv("R3G", "10.0.0.1", null)))
        assertEquals(listOf("10.0.0.1"), mergeTvs(emptyMap(), mapOf("R3G" to listOf(ipv6, "10.0.0.1"))).map { it.host })
        assertEquals(listOf("10.0.0.1"), mergeTvs(found, mapOf("R3G" to listOf(ipv6))).map { it.host })
        assertEquals(listOf(ipv6), mergeTvs(emptyMap(), mapOf("R3G" to listOf(ipv6))).map { it.host })
    }

    @Test
    fun `two TVs with the same name are both kept, whichever search found them`() {
        val twins = listOf(DiscoveredTv("R3G", "10.0.0.1", null), DiscoveredTv("R3G", "10.0.0.2", null))
        assertEquals(twins, mergeTvs(mapOf("R3G" to twins), answering = emptyMap()))
        assertEquals(twins, mergeTvs(mapOf("R3G" to twins.take(1)), answering = mapOf("R3G" to twins.map { it.host })))
    }
}
