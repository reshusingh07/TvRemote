package com.tvremote.core

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import java.net.Inet4Address
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val RESOLVE_LIMIT = 10.seconds

/** Android looks up one service at a time and refuses a second one, so all searches wait for each other here. */
private val resolving = Mutex()

/** Emits what currently announces [service], by the name of the announcement. [toTv] returns null for devices that are not wanted. */
fun searchServices(context: Context, service: String, toTv: suspend (NsdServiceInfo) -> DiscoveredTv?): Flow<Map<String, DiscoveredTv>> = callbackFlow {
    val nsd = context.getSystemService(NsdManager::class.java)
    // Android 12 and older drop mDNS packets without this lock.
    val multicastLock = context.applicationContext.getSystemService(WifiManager::class.java)
        .createMulticastLock("tv-discovery").apply { acquire() }
    val found = linkedMapOf<String, DiscoveredTv>()

    fun report(change: () -> Unit) {
        synchronized(found) {
            change()
            trySend(found.toMap())
        }
    }

    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            launch { nsd.resolve(info)?.let { toTv(it) }?.let { tv -> report { found[info.serviceName] = tv } } }
        }

        override fun onServiceLost(info: NsdServiceInfo) = report { found.remove(info.serviceName) }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w("ServiceSearch", "Android's search for $serviceType failed to start ($errorCode)")
        }

        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    }
    nsd.discoverServices(service, NsdManager.PROTOCOL_DNS_SD, listener)

    awaitClose {
        // Throws if the search never started.
        runCatching { nsd.stopServiceDiscovery(listener) }
        multicastLock.release()
    }
}

private suspend fun NsdManager.resolve(found: NsdServiceInfo): NsdServiceInfo? = resolving.withLock {
    // Android goes on with a lookup that nobody waits for anymore, so the next one has to wait for it too.
    withContext(NonCancellable) {
        withTimeoutOrNull(RESOLVE_LIMIT) {
            suspendCancellableCoroutine { result ->
                @Suppress("DEPRECATION")
                resolveService(found, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(info: NsdServiceInfo) = result.resume(info)
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = result.resume(null)
                })
            }
        }
    }
}

fun NsdServiceInfo.toTv(type: TvType, port: Int = 0): DiscoveredTv? {
    val addresses = if (Build.VERSION.SDK_INT >= 34) {
        hostAddresses
    } else {
        @Suppress("DEPRECATION")
        listOfNotNull(host)
    }
    val address = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull() ?: return null
    return DiscoveredTv(serviceName, address.hostAddress ?: return null, if (Build.VERSION.SDK_INT >= 33) network else null, type, port)
}
