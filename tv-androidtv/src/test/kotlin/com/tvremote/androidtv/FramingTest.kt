package com.tvremote.androidtv

import com.tvremote.androidtv.proto.RemoteAppLinkLaunchRequest
import com.tvremote.androidtv.proto.RemoteMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FramingTest {
    private fun link(length: Int) = RemoteMessage(remote_app_link_launch_request = RemoteAppLinkLaunchRequest("x".repeat(length)))

    @Test
    fun `messages survive one-byte reads, including a two-byte length`() {
        val bytes = ByteArrayOutputStream().apply {
            writeMessage(RemoteMessage.ADAPTER, link(3))
            writeMessage(RemoteMessage.ADAPTER, link(300))
        }.toByteArray()
        val trickle = object : FilterInputStream(ByteArrayInputStream(bytes)) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 1))
        }
        assertEquals(link(3), trickle.readMessage(RemoteMessage.ADAPTER))
        assertEquals(link(300), trickle.readMessage(RemoteMessage.ADAPTER))
        assertFailsWith<EOFException> { trickle.readMessage(RemoteMessage.ADAPTER) }
    }

    @Test
    fun `absurd length is refused before allocating`() {
        val huge = byteArrayOf(-1, -1, -1, 0x7F)
        assertFailsWith<IOException> { ByteArrayInputStream(huge).readMessage(RemoteMessage.ADAPTER) }
    }
}
