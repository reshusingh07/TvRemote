package com.tvremote.appletv

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val MAX_DEPTH = 16
private const val END = 0x03
private const val ENDLESS = 0xF

/**
 * Apple's compact message format: null, Boolean, Int, Long, Double, String, ByteArray, List and Map with String keys.
 * Described in https://pyatv.dev/documentation/protocols/#opack
 */
internal fun packOpack(value: Any?): ByteArray = OpackWriter().apply { write(value) }.toByteArray()

/** Whole numbers come back as Long. Throws an [IOException] for anything malformed. */
internal fun unpackOpack(bytes: ByteArray): Any? = try {
    OpackReader(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)).read(depth = 0)
} catch (e: BufferUnderflowException) {
    throw IOException("Message ends too early", e)
}

/** Encoded bytes as text, because arrays do not compare by content. */
private fun ByteArray.asKey() = String(this, Charsets.ISO_8859_1)

private class OpackWriter {
    private val out = ByteArrayOutputStream()

    /** Anything longer than a byte is written once, and then referred to by its index. */
    private val written = linkedMapOf<String, Int>()

    fun toByteArray(): ByteArray = out.toByteArray()

    fun write(value: Any?) {
        when (value) {
            null -> out.write(0x04)
            true -> out.write(0x01)
            false -> out.write(0x02)
            is Int -> writeOnce(number(value.toLong()))
            is Long -> writeOnce(number(value))
            is Double -> writeOnce(byteArrayOf(0x36) + littleEndian(value.toRawBits(), 8))
            is String -> writeOnce(value.toByteArray().let { sized(it, short = 0x40, long = 0x61) })
            is ByteArray -> writeOnce(sized(value, short = 0x70, long = 0x91))
            is List<*> -> writeCollection(0xD0, value.size) { value.forEach(::write) }
            is Map<*, *> -> writeCollection(0xE0, value.size) {
                value.forEach { (key, item) ->
                    write(key)
                    write(item)
                }
            }
            else -> throw IllegalArgumentException("Cannot be sent: ${value.javaClass}")
        }
    }

    private fun writeCollection(type: Int, size: Int, writeItems: () -> Unit) {
        out.write(type or minOf(size, ENDLESS))
        writeItems()
        if (size >= ENDLESS) out.write(END)
    }

    private fun writeOnce(encoded: ByteArray) {
        val index = written[encoded.asKey()]
        when {
            index == null -> {
                if (encoded.size > 1) written[encoded.asKey()] = written.size
                out.write(encoded)
            }
            index <= 0x20 -> out.write(0xA0 + index)
            index <= 0xFF -> {
                out.write(0xC1)
                out.write(index)
            }
            else -> throw IllegalArgumentException("Too many values for one message")
        }
    }

    /** An Apple TV reads the top bit as a minus sign, so a positive number needs room for it. */
    private fun number(value: Long): ByteArray = when (value) {
        -1L -> byteArrayOf(0x07)
        in 0..0x27 -> byteArrayOf((value + 8).toByte())
        in Byte.MIN_VALUE..Byte.MAX_VALUE -> byteArrayOf(0x30) + littleEndian(value, 1)
        in Short.MIN_VALUE..Short.MAX_VALUE -> byteArrayOf(0x31) + littleEndian(value, 2)
        in Int.MIN_VALUE..Int.MAX_VALUE -> byteArrayOf(0x32) + littleEndian(value, 4)
        else -> byteArrayOf(0x33) + littleEndian(value, 8)
    }

    private fun sized(bytes: ByteArray, short: Int, long: Int): ByteArray = when {
        bytes.size <= 0x20 -> byteArrayOf((short + bytes.size).toByte())
        bytes.size <= 0xFF -> byteArrayOf(long.toByte()) + littleEndian(bytes.size.toLong(), 1)
        bytes.size <= 0xFFFF -> byteArrayOf((long + 1).toByte()) + littleEndian(bytes.size.toLong(), 2)
        else -> throw IllegalArgumentException("Too long for one message")
    } + bytes

    private fun littleEndian(value: Long, size: Int) = ByteArray(size) { (value shr (8 * it)).toByte() }
}

private class OpackReader(private val buffer: ByteBuffer) {
    private val read = linkedSetOf<String>()
    private val values = mutableListOf<Any?>()

    fun read(depth: Int): Any? {
        if (depth > MAX_DEPTH) throw IOException("Message is nested too deeply")
        val start = buffer.position()
        val type = buffer.get().toInt() and 0xFF
        val value: Any? = when (type) {
            0x01 -> return true
            0x02 -> return false
            0x04 -> return null
            0x05 -> bytes(16)
            0x06 -> buffer.long
            0x07 -> return -1L
            in 0x08..0x2F -> return type - 8L
            0x30 -> buffer.get().toLong()
            0x31 -> buffer.short.toLong()
            0x32 -> buffer.int.toLong()
            0x33 -> buffer.long
            0x35 -> buffer.float.toDouble()
            0x36 -> buffer.double
            in 0x40..0x60 -> String(bytes(type - 0x40))
            in 0x61..0x64 -> String(bytes(unsigned(type - 0x60)))
            in 0x70..0x90 -> bytes(type - 0x70)
            0x91 -> bytes(unsigned(1))
            0x92 -> bytes(unsigned(2))
            0x93 -> bytes(unsigned(4))
            in 0xA0..0xC0 -> return referred(type - 0xA0)
            in 0xC1..0xC4 -> return referred(unsigned(type - 0xC0))
            in 0xD0..0xDF -> return items(type and ENDLESS) { read(depth + 1) }
            in 0xE0..0xEF -> return items(type and ENDLESS) { read(depth + 1) to read(depth + 1) }.toMap()
            else -> throw IOException("Unknown type $type")
        }
        val encoded = ByteArray(buffer.position() - start)
        buffer.duplicate().apply { position(start) }.get(encoded)
        if (encoded.size > 1 && read.add(encoded.asKey())) values += value
        return value
    }

    private fun referred(index: Int): Any? = if (index in values.indices) values[index] else throw IOException("No value $index")

    private fun <T> items(count: Int, readItem: () -> T): List<T> = buildList {
        if (count < ENDLESS) {
            repeat(count) { add(readItem()) }
        } else {
            while (buffer.get(buffer.position().also { if (!buffer.hasRemaining()) throw BufferUnderflowException() }).toInt() != END) add(readItem())
            buffer.get()
        }
    }

    private fun unsigned(size: Int): Int {
        var value = 0L
        repeat(size) { value = value or ((buffer.get().toLong() and 0xFF) shl (8 * it)) }
        if (value > buffer.capacity()) throw IOException("Invalid length")
        return value.toInt()
    }

    private fun bytes(size: Int): ByteArray {
        if (size > buffer.remaining()) throw BufferUnderflowException()
        return ByteArray(size).also(buffer::get)
    }
}
