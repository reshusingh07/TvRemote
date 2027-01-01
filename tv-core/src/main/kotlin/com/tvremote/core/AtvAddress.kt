package com.tvremote.core

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.net.Socket
import javax.net.SocketFactory
import kotlin.time.Duration

/** [socketFactory] lets the caller tie the connection to one network, e.g. Wi-Fi without internet. */
data class AtvAddress(
    val host: String,
    val socketFactory: SocketFactory = SocketFactory.getDefault(),
)

fun AtvAddress.openPlain(): Socket = socketFactory.createSocket()

/** Notices a dead TV even while keys are being sent, which the TV never answers. */
fun Socket.closeWhenUnacknowledged(limit: Duration) {
    try {
        ParcelFileDescriptor.fromSocket(this)?.use {
            Os.setsockoptInt(it.fileDescriptor, OsConstants.IPPROTO_TCP, OsConstants.TCP_USER_TIMEOUT, limit.inWholeMilliseconds.toInt())
        }
    } catch (e: ErrnoException) {
        // Not vital: without it, a dead TV is noticed once the user stops pressing keys.
        Log.w("AtvTls", "No limit on unacknowledged data", e)
    }
}
