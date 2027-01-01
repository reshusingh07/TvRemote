package com.tvremote.appletv

import java.io.ByteArrayOutputStream
import java.io.IOException

/** The fields of HomeKit's pairing messages. */
internal object Tlv {
    const val METHOD = 0
    const val IDENTIFIER = 1
    const val SALT = 2
    const val PUBLIC_KEY = 3
    const val PROOF = 4
    const val ENCRYPTED = 5
    const val STEP = 6
    const val ERROR = 7
    const val SIGNATURE = 10
    const val NAME = 17

    const val ERROR_AUTHENTICATION = 2
}

private const val MAX_PART = 255

internal fun writeTlv(vararg fields: Pair<Int, ByteArray>): ByteArray = ByteArrayOutputStream().apply {
    fields.forEach { (tag, value) ->
        var start = 0
        do {
            val size = minOf(value.size - start, MAX_PART)
            write(tag)
            write(size)
            write(value, start, size)
            start += size
        } while (start < value.size)
    }
}.toByteArray()

/** A value longer than 255 bytes arrives in parts with the same tag. */
internal fun readTlv(bytes: ByteArray): Map<Int, ByteArray> {
    val fields = mutableMapOf<Int, ByteArray>()
    var at = 0
    while (at < bytes.size) {
        val end = if (at + 1 < bytes.size) at + 2 + (bytes[at + 1].toInt() and 0xFF) else Int.MAX_VALUE
        if (end > bytes.size) throw IOException("Pairing message ends too early")
        fields.merge(bytes[at].toInt() and 0xFF, bytes.copyOfRange(at + 2, end), ByteArray::plus)
        at = end
    }
    return fields
}
