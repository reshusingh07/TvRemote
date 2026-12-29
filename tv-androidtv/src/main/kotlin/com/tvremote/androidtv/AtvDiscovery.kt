package com.tvremote.androidtv

import android.content.Context
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import java.io.IOException
import java.net.Inet4Address
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class DiscoveredTv(val name: String, val host: String, val network: Network?)

/** Emits the TVs currently announcing the remote service. Stop collecting to stop searching. */
fun discoverAndroidTvs(context: Context): Flow<List<DiscoveredTv>> = callbackFlow {
    val nsd = context.getSystemService(NsdManager::class.java)
    // Android 12 and older drop mDNS packets without this lock.
    val multicastLock = context.applicationContext.getSystemService(WifiManager::class.java)
        .createMulticastLock("tv-discovery").apply { acquire() }

    val found = linkedMapOf<String, DiscoveredTv>()
    val waiting = ArrayDeque<NsdServiceInfo>()
    var resolving = false
    val lock = Any()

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
                val current = synchronized(lock) {
                    resolving = false
                    if (tv != null) found[tv.name] = tv
                    found.values.toList()
                }
                trySend(current)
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
            trySend(synchronized(lock) { found.remove(info.serviceName); found.values.toList() })
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            close(IOException("TV search failed to start ($errorCode)"))
        }

        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    }
    nsd.discoverServices("_androidtvremote2._tcp", NsdManager.PROTOCOL_DNS_SD, listener)

    awaitClose {
        // Throws if the search never started.
        runCatching { nsd.stopServiceDiscovery(listener) }
        multicastLock.release()
    }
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
