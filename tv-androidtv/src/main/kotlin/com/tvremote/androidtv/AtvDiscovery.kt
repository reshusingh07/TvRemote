package com.tvremote.androidtv

import android.content.Context
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import java.net.Inet4Address
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

data class DiscoveredTv(val name: String, val host: String, val network: Network?)

/**
 * Emits the TVs currently announcing the remote service. Stop collecting to stop searching.
 * [onAnswer] gets the name of a TV every time it answers, also when the list stays the same.
 */
fun discoverAndroidTvs(context: Context, onAnswer: (String) -> Unit = {}): Flow<List<DiscoveredTv>> = callbackFlow {
    val nsd = context.getSystemService(NsdManager::class.java)
    // Android 12 and older drop mDNS packets without this lock.
    val multicastLock = context.applicationContext.getSystemService(WifiManager::class.java)
        .createMulticastLock("tv-discovery").apply { acquire() }

    val found = linkedMapOf<String, DiscoveredTv>()
    var answering = emptyMap<String, String>()
    val waiting = ArrayDeque<NsdServiceInfo>()
    var resolving = false
    val lock = Any()

    fun report(change: () -> Unit) {
        synchronized(lock) {
            change()
            trySend(mergeTvs(found, answering))
        }
    }

    // NsdManager resolves one service at a time.
    fun resolveNext() {
        val next = synchronized(lock) {
            if (resolving) return
            waiting.removeFirstOrNull()?.also { resolving = true } ?: return
        }
        @Suppress("DEPRECATION")
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onServiceResolved(info: NsdServiceInfo) = done(info.toTv())
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = done(null)

            private fun done(tv: DiscoveredTv?) {
                report {
                    resolving = false
                    if (tv != null) found[tv.name] = tv
                }
                resolveNext()
            }
        })
    }

    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            synchronized(lock) { waiting += info }
            resolveNext()
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            report { found.remove(info.serviceName) }
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w("AtvDiscovery", "Android's search failed to start ($errorCode), searching directly only")
        }

        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    }
    nsd.discoverServices("_androidtvremote2._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
    launch { searchDirectly(onAnswer) { answers -> report { answering = answers } } }

    awaitClose {
        // Throws if the search never started.
        runCatching { nsd.stopServiceDiscovery(listener) }
        multicastLock.release()
    }
}.distinctUntilChanged()

/** Android's result also knows the network, but a TV that just answered from another address has moved. */
internal fun mergeTvs(found: Map<String, DiscoveredTv>, answering: Map<String, String>): List<DiscoveredTv> =
    (found.keys + answering.keys).map { name ->
        val host = answering[name]
        found[name]?.takeIf { host == null || it.host == host } ?: DiscoveredTv(name, checkNotNull(host), null)
    }

private fun NsdServiceInfo.toTv(): DiscoveredTv? {
    val addresses = if (Build.VERSION.SDK_INT >= 34) {
        hostAddresses
    } else {
        @Suppress("DEPRECATION")
        listOfNotNull(host)
    }
    val address = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull() ?: return null
    return DiscoveredTv(serviceName, address.hostAddress ?: return null, if (Build.VERSION.SDK_INT >= 33) network else null)
}
