package com.tvremote.androidtv

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class AnnouncedAddressTest {
    private val service = listOf("_androidtvremote2", "_tcp", "local")
    private val instance = listOf("R3G") + service
    private val sender = "10.0.0.1"

    private fun bytes(write: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private fun DataOutputStream.name(labels: List<String>) {
        labels.forEach {
            writeByte(it.length)
            writeBytes(it)
        }
        writeByte(0)
    }

    private fun record(owner: List<String>, type: Int, data: ByteArray) = bytes {
        name(owner)
        writeShort(type)
        writeShort(1)
        writeInt(120)
        writeShort(data.size)
        write(data)
    }

    private val pointer = record(service, 12, bytes { name(instance) })

    private fun target(host: String) = record(instance, 33, bytes {
        repeat(2) { writeShort(0) }
        writeShort(6466)
        name(listOf(host, "local"))
    })

    private fun address(host: String, ip: String) =
        record(listOf(host, "local"), 1, ip.split('.').map { it.toInt().toByte() }.toByteArray())

    private fun hostIn(vararg records: ByteArray): String {
        val header = bytes { listOf(0, 0x8400, 0, records.size, 0, 0).forEach(::writeShort) }
        return parseAnnouncements(records.fold(header, ByteArray::plus)).single().hostOr(sender)
    }

    @Test
    fun `the address the TV gives wins over the sender, in any order and next to other devices`() {
        val records = arrayOf(address("Speaker", "10.0.0.7"), address("android", "10.0.0.5"), target("Android"), pointer)
        assertEquals("10.0.0.5", hostIn(*records))
        assertEquals("10.0.0.5", hostIn(*records.reversedArray()))
    }

    @Test
    fun `of several addresses, the one that answered is used`() {
        assertEquals(sender, hostIn(pointer, target("Android"), address("Android", "10.0.0.5"), address("Android", sender)))
    }

    @Test
    fun `without a usable address the sender is used`() {
        assertEquals(sender, hostIn(pointer))
        assertEquals(sender, hostIn(pointer, target("Android"), address("Speaker", "10.0.0.7")))
        for (ip in listOf("0.0.0.0", "127.0.0.1", "169.254.1.1", "224.0.0.251")) {
            assertEquals(sender, hostIn(pointer, target("Android"), address("Android", ip)), ip)
        }
    }
}
