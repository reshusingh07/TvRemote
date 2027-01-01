package com.tvremote.firetv

import android.content.Context
import com.tvremote.core.AtvAddress
import com.tvremote.core.DiscoveredTv
import com.tvremote.core.TvType
import com.tvremote.core.searchServices
import com.tvremote.core.toTv
import java.io.IOException
import javax.net.SocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Emits the Fire TVs on the network. Stop collecting to stop searching. */
fun discoverFireTvs(context: Context): Flow<List<DiscoveredTv>> =
    searchServices(context, "_amzn-wplay._tcp") { info ->
        info.toTv(TvType.FIRE_TV)?.copy(name = fireTvName(info.attributes))
            ?.takeIf { isFireTv(AtvAddress(it.host, it.network?.socketFactory ?: SocketFactory.getDefault())) }
    }
        .map { found -> found.values.distinctBy { it.host } }
        .distinctUntilChanged()

/** The announcement itself is only named with an id. */
internal fun fireTvName(attributes: Map<String, ByteArray?>): String =
    attributes["n"]?.let { String(it) }?.trim().orEmpty().ifEmpty { "Fire TV" }

/** Phones with Amazon's apps announce the same service. */
internal suspend fun isFireTv(address: AtvAddress, launcherPort: Int = LAUNCHER_PORT): Boolean = withContext(Dispatchers.IO) {
    try {
        FireTvApi(address, launcherPort, REMOTE_PORT).use { it.isThere() }
    } catch (e: IOException) {
        false
    }
}
