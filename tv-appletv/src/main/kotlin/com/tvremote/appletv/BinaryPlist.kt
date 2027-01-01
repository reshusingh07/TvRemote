package com.tvremote.appletv

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

private val MAGIC = "bplist00".toByteArray()
private const val TRAILER_BYTES = 32
private const val MAX_DEPTH = 32

/** Refers to another object of an archive. */
internal data class Uid(val index: Int)

/** Writes Int, String, ByteArray, [Uid], List and Map with String keys. Android has no writer of its own. */
internal fun writePlist(root: Any): ByteArray {
    val encoded = mutableListOf<() -> ByteArray>()
    var referenceSize = 1

    fun number(value: Int, size: Int) = ByteArray(size) { (value shr (8 * (size - 1 - it))).toByte() }
    fun marker(type: Int, count: Int) =
        if (count < 0xF) byteArrayOf((type or count).toByte()) else byteArrayOf((type or 0xF).toByte(), 0x12) + number(count, 4)

    fun add(value: Any?): Int {
        val index = encoded.size
        encoded += { ByteArray(0) }
        encoded[index] = when (value) {
            is Int -> ({ byteArrayOf(0x12) + number(value, 4) })
            is String -> if (value.all { it.code < 0x80 }) {
                { marker(0x50, value.length) + value.toByteArray(Charsets.US_ASCII) }
            } else {
                { marker(0x60, value.length) + value.toByteArray(Charsets.UTF_16BE) }
            }
            is ByteArray -> ({ marker(0x40, value.size) + value })
            is Uid -> ({ byteArrayOf(0x80.toByte(), value.index.toByte()) })
            is List<*> -> {
                val items = value.map(::add);
                { items.fold(marker(0xA0, items.size)) { bytes, item -> bytes + number(item, referenceSize) } }
            }
            is Map<*, *> -> {
                val references = value.keys.map(::add) + value.values.map(::add);
                { references.fold(marker(0xD0, value.size)) { bytes, item -> bytes + number(item, referenceSize) } }
            }
            else -> throw IllegalArgumentException("Cannot be written: $value")
        }
        return index
    }

    add(root)
    if (encoded.size > 0xFF) referenceSize = 2
    return ByteArrayOutputStream().apply {
        write(MAGIC)
        val offsets = encoded.map { object_ -> size().also { write(object_()) } }
        val table = size()
        offsets.forEach { write(number(it, 4)) }
        write(byteArrayOf(0, 0, 0, 0, 0, 0, 4, referenceSize.toByte()))
        write(ByteBuffer.allocate(24).putLong(encoded.size.toLong()).putLong(0).putLong(table.toLong()).array())
    }.toByteArray()
}

/** Whole numbers come back as Long, dates and fractions as null. Throws an [IOException] for anything malformed. */
internal fun readPlist(bytes: ByteArray): Any? = try {
    PlistReader(bytes).readRoot()
} catch (e: RuntimeException) {
    throw IOException("Invalid property list", e)
}

private class PlistReader(private val bytes: ByteArray) {
    private val offsetSize = bytes[bytes.size - TRAILER_BYTES + 6].toInt()
    private val referenceSize = bytes[bytes.size - TRAILER_BYTES + 7].toInt()
    private val table = number(bytes.size - 8, 8).toInt()

    /** Read once each, so that a small file cannot unfold into a huge one. */
    private val objects = mutableMapOf<Int, Any?>()

    fun readRoot(): Any? {
        require(bytes.copyOf(MAGIC.size).contentEquals(MAGIC))
        return read(number(bytes.size - 16, 8).toInt(), depth = 0)
    }

    private fun read(index: Int, depth: Int): Any? {
        require(depth <= MAX_DEPTH)
        if (index in objects) return objects[index]
        return readAt(number(table + index * offsetSize, offsetSize).toInt(), depth).also { objects[index] = it }
    }

    private fun readAt(offset: Int, depth: Int): Any? {
        val marker = bytes[offset].toInt() and 0xFF
        val low = marker and 0xF
        when (marker shr 4) {
            0x0 -> return when (marker) {
                0x08 -> false
                0x09 -> true
                else -> null
            }
            0x1 -> return number(offset + 1, 1 shl low)
            0x8 -> return Uid(number(offset + 1, low + 1).toInt())
        }
        var start = offset + 1
        var count = low
        if (low == 0xF) {
            val size = 1 shl (bytes[start].toInt() and 0xF)
            count = number(start + 1, size).toInt()
            start += 1 + size
        }
        require(count in 0..bytes.size)
        fun item(position: Int) = read(number(start + position * referenceSize, referenceSize).toInt(), depth + 1)
        return when (marker shr 4) {
            0x4 -> bytes.copyOfRange(start, checkedEnd(start + count))
            0x5 -> String(bytes, start, count, Charsets.US_ASCII)
            0x6 -> String(bytes, start, count * 2, Charsets.UTF_16BE)
            0xA, 0xC -> List(count, ::item)
            0xD -> (0 until count).associate { item(it) to item(count + it) }
            else -> null
        }
    }

    private fun checkedEnd(end: Int) = end.also { require(it <= bytes.size) }

    private fun number(start: Int, size: Int): Long {
        require(size in 1..16)
        return (start until start + size).fold(0L) { value, at -> (value shl 8) or (bytes[at].toLong() and 0xFF) }
    }
}
