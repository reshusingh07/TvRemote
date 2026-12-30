package com.tvremote.androidtv

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val SERVICE = "_androidtvremote2._tcp.local"
private const val MDNS_PORT = 5353
private const val TYPE_PTR = 12
private const val CLASS_IN = 1
private const val FIRST_WAIT_MS = 1_000L
private const val MAX_WAIT_MS = 10_000L
private const val MAX_MISSED_ROUNDS = 3
private const val RECEIVE_TIMEOUT_MS = 500
private const val MAX_PACKET_BYTES = 9_000

/**
 * Asks the local network for TVs without Android's search service, which can stay silent after a hotspot restart.
 * Reports TV name to address after every round.
 */
internal suspend fun searchDirectly(
    onAnswer: (String) -> Unit,
    onRound: (Map<String, String>) -> Unit,
): Nothing = withContext(Dispatchers.IO) {
    val hosts = mutableMapOf<String, String>()
    val missedRounds = mutableMapOf<String, Int>()
    var wait = FIRST_WAIT_MS
    while (true) {
        hosts.keys.forEach { missedRounds.merge(it, 1, Int::plus) }
        try {
            askOnce(wait) { announcement, host ->
                if (announcement.leaving) {
                    hosts -= announcement.name
                } else {
                    missedRounds[announcement.name] = 0
                    hosts[announcement.name] = host
                }
                onRound(hosts.toMap())
                if (!announcement.leaving) onAnswer(announcement.name)
            }
        } catch (e: IOException) {
            delay(wait)
        }
        hosts.keys.removeAll { missedRounds.getValue(it) >= MAX_MISSED_ROUNDS }
        onRound(hosts.toMap())
        // shortcut: asks every 10 s for as long as it runs, back off further if battery use matters
        wait = (wait * 2).coerceAtMost(MAX_WAIT_MS)
    }
    @Suppress("UNREACHABLE_CODE")
    error("unreachable")
}

/** A new socket every round picks up networks that came or went. TVs ignore questions from any other port. */
private suspend fun askOnce(listenMs: Long, onAnswer: (Announcement, String) -> Unit) = withContext(Dispatchers.IO) {
    MulticastSocket(MDNS_PORT).use { socket ->
        val group = InetSocketAddress(InetAddress.getByAddress(byteArrayOf(224.toByte(), 0, 0, 251.toByte())), MDNS_PORT)
        val query = mdnsQuery()
        for (network in NetworkInterface.getNetworkInterfaces()) {
            try {
                if (!network.isUp || network.isLoopback || !network.supportsMulticast()) continue
                socket.joinGroup(group, network)
                socket.networkInterface = network
                socket.send(DatagramPacket(query, query.size, group))
            } catch (e: IOException) {
                // One unusable network must not stop the search on the others.
                continue
            }
        }
        socket.soTimeout = RECEIVE_TIMEOUT_MS
        val packet = DatagramPacket(ByteArray(MAX_PACKET_BYTES), MAX_PACKET_BYTES)
        val end = System.nanoTime() + listenMs * 1_000_000
        while (System.nanoTime() < end) {
            ensureActive()
            packet.length = MAX_PACKET_BYTES
            try {
                socket.receive(packet)
            } catch (e: SocketTimeoutException) {
                continue
            }
            // shortcut: trusts the sender's address, read the A record if a router relays answers between networks
            val host = packet.address.hostAddress ?: continue
            parseAnnouncements(packet.data.copyOf(packet.length)).forEach { onAnswer(it, host) }
        }
    }
}

internal data class Announcement(val name: String, val leaving: Boolean)

internal fun mdnsQuery(): ByteArray = ByteArrayOutputStream().apply {
    write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
    SERVICE.split('.').forEach {
        write(it.length)
        write(it.toByteArray())
    }
    write(byteArrayOf(0, 0, TYPE_PTR.toByte(), 0, CLASS_IN.toByte()))
}.toByteArray()

/** Empty for questions, other services and malformed packets: anyone on the network can send anything here. */
internal fun parseAnnouncements(packet: ByteArray): List<Announcement> = try {
    val buffer = ByteBuffer.wrap(packet)
    buffer.short
    val isAnswer = buffer.short.toInt() and 0x8000 != 0
    val questions = buffer.unsignedShort()
    val records = buffer.unsignedShort() + buffer.unsignedShort() + buffer.unsignedShort()
    if (!isAnswer) {
        emptyList()
    } else {
        repeat(questions) {
            buffer.readName()
            buffer.int
        }
        List(records) { buffer.readAnnouncement() }.filterNotNull()
    }
} catch (e: RuntimeException) {
    emptyList()
}

private fun ByteBuffer.readAnnouncement(): Announcement? {
    val owner = readName()
    val type = unsignedShort()
    short
    val secondsToLive = int
    val end = unsignedShort() + position()
    val isTv = type == TYPE_PTR && owner.joinToString(".").equals(SERVICE, ignoreCase = true)
    val name = if (isTv) readName().first() else null
    position(end)
    return name?.let { Announcement(it, leaving = secondsToLive == 0) }
}

/** Names may end in a pointer to an earlier name. Pointers must go backwards, so a hostile packet cannot loop. */
private fun ByteBuffer.readName(): List<String> {
    val labels = mutableListOf<String>()
    var resumeAt = -1
    var earliest = position()
    while (true) {
        val length = get().toInt() and 0xFF
        when {
            length == 0 -> break
            length >= 0xC0 -> {
                val target = (length and 0x3F shl 8) or (get().toInt() and 0xFF)
                if (resumeAt < 0) resumeAt = position()
                require(target < earliest)
                earliest = target
                position(target)
            }
            else -> labels += String(ByteArray(length).also(::get))
        }
    }
    if (resumeAt >= 0) position(resumeAt)
    return labels
}

private fun ByteBuffer.unsignedShort(): Int = short.toInt() and 0xFFFF
