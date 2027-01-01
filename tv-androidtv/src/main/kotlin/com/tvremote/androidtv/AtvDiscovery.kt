package com.tvremote.androidtv

import android.content.Context
import com.tvremote.core.DiscoveredTv
import com.tvremote.core.TvType
import com.tvremote.core.searchServices
import com.tvremote.core.toTv
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Emits the TVs currently announcing the remote service. Stop collecting to stop searching.
 * [onAnswer] gets the name of a TV every time it answers, also when the list stays the same.
 */
fun discoverAndroidTvs(context: Context, onAnswer: (String) -> Unit = {}): Flow<List<DiscoveredTv>> = channelFlow {
    var found = emptyMap<String, DiscoveredTv>()
    var answering = emptyMap<String, String>()
    val lock = Any()

    fun report(change: () -> Unit) {
        synchronized(lock) {
            change()
            trySend(mergeTvs(found, answering))
        }
    }

    launch { searchServices(context, "_androidtvremote2._tcp") { it.toTv(TvType.ANDROID_TV) }.collect { tvs -> report { found = tvs.values.associateBy { it.name } } } }
    launch { searchDirectly(onAnswer) { report { answering = it } } }
}.distinctUntilChanged()

/** Android's result also knows the network, but a TV that just answered from another address has moved. */
internal fun mergeTvs(found: Map<String, DiscoveredTv>, answering: Map<String, String>): List<DiscoveredTv> =
    (found.keys + answering.keys).map { name ->
        val host = answering[name]
        found[name]?.takeIf { host == null || it.host == host } ?: DiscoveredTv(name, checkNotNull(host), null)
    }
