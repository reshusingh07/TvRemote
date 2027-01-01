package com.tvremote.androidtv

import com.squareup.wire.ProtoAdapter
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val MAX_MESSAGE_BYTES = 1 shl 20

/** Every message is prefixed with its length as a variant. Written in one call so it leaves in one packet. */
internal fun <T> OutputStream.writeMessage(adapter: ProtoAdapter<T>, message: T) {
    val body = adapter.encode(message)
    val frame = ByteArrayOutputStream(body.size + 5)
    var length = body.size
    while (length >= 0x80) {
        frame.write((length and 0x7F) or 0x80)
        length = length ushr 7
    }
    frame.write(length)
    frame.write(body)
    write(frame.toByteArray())
    flush()
}

internal fun <T> InputStream.readMessage(adapter: ProtoAdapter<T>): T {
    val body = ByteArray(readLength())
    var read = 0
    while (read < body.size) {
        val count = read(body, read, body.size - read)
        if (count < 0) throw EOFException("The TV closed the connection")
        read += count
    }
    return try {
        adapter.decode(body)
    } catch (e: IllegalStateException) {
        // What Wire throws when a required field is missing or has an unknown value.
        throw IOException("The TV sent an incomplete message", e)
    }
}

private fun InputStream.readLength(): Int {
    var length = 0
    for (shift in 0..21 step 7) {
        val byte = read()
        if (byte < 0) throw EOFException("The TV closed the connection")
        length = length or ((byte and 0x7F) shl shift)
        if (byte < 0x80) {
            if (length > MAX_MESSAGE_BYTES) break
            return length
        }
    }
    throw IOException("Invalid message length")
}
