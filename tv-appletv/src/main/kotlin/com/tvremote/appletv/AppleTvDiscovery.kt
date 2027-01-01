package com.tvremote.appletv

import android.content.Context
import android.net.nsd.NsdServiceInfo
import com.tvremote.core.DiscoveredTv
import com.tvremote.core.TvType
import com.tvremote.core.searchServices
import com.tvremote.core.toTv
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Emits the Apple TVs on the network. Stop collecting to stop searching. */
fun discoverAppleTvs(context: Context): Flow<List<DiscoveredTv>> =
    searchServices(context, "_companion-link._tcp") { info -> if (isAppleTv(info.attributes)) info.toTv(TvType.APPLE_TV, info.port) else null }
        .map { it.values.toList() }
        .distinctUntilChanged()

/** Macs, iPads and HomePods announce the same service. */
internal fun isAppleTv(attributes: Map<String, ByteArray?>): Boolean =
    attributes.entries.any { (key, value) -> key.equals("rpMd", ignoreCase = true) && value != null && String(value).startsWith("AppleTV") }
