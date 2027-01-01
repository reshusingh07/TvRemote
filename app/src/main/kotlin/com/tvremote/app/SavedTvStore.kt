package com.tvremote.app

import android.content.Context
import androidx.core.content.edit
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStore
import com.tvremote.app.proto.SavedTvList
import com.tvremote.app.proto.SavedTvRecord
import com.tvremote.app.proto.TvKind
import com.tvremote.core.DiscoveredTv
import com.tvremote.core.SavedTv
import com.tvremote.core.TvType
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Losing the list only means pairing again, so a damaged file starts over instead of failing on every launch. */
internal val startOver = ReplaceFileCorruptionHandler { SavedTvList() }

internal val Context.savedTvFile: DataStore<SavedTvList> by dataStore(
    fileName = "saved_tvs.pb",
    serializer = SavedTvListSerializer,
    corruptionHandler = startOver,
    produceMigrations = { listOf(PocPairings(it)) },
)

internal data class Saved(
    val tvs: List<SavedTv> = emptyList(),
    val isSwipePad: Boolean = false,
    /** Key of the TV the user chose last, empty when unknown. */
    val lastUsed: String = "",
)

/** The search does not tell a TV's key, so this takes both: another TV may have the same name or an old address. */
internal fun List<SavedTv>.paired(tv: DiscoveredTv): SavedTv? = find { it.isNamedLike(tv) && it.host == tv.host }

/** TVs of different kinds in the same room are often called the same. */
internal fun SavedTv.isNamedLike(tv: DiscoveredTv): Boolean = type == tv.type && name == tv.name

internal fun List<SavedTv>.hasTwin(tv: SavedTv): Boolean = any { it.key != tv.key && it.title == tv.title }

internal class SavedTvStore(private val file: DataStore<SavedTvList>) {
    val saved: Flow<Saved> = file.data.map { list ->
        Saved(list.tvs.map { it.toTv() }, list.swipe_pad, list.last_used)
    }

    /** Adds or updates the TV. Keeps its place and the label the user gave it. */
    suspend fun save(tv: SavedTv) {
        file.updateData { list ->
            val new = SavedTvRecord(tv.key, tv.name, tv.host, tv.label, tv.type.toKind(), tv.port, tv.token)
            val isKnown = list.tvs.any { it.key == tv.key }
            list.copy(tvs = if (isKnown) list.tvs.map { if (it.key == tv.key) new.copy(label = it.label) else it } else list.tvs + new)
        }
    }

    suspend fun use(key: String) {
        file.updateData { it.copy(last_used = key) }
    }

    suspend fun rename(key: String, label: String) {
        file.updateData { list -> list.copy(tvs = list.tvs.map { if (it.key == key) it.copy(label = label) else it }) }
    }

    suspend fun forget(key: String) {
        file.updateData { list -> list.copy(tvs = list.tvs.filter { it.key != key }) }
    }

    suspend fun useSwipePad(isSwipePad: Boolean) {
        file.updateData { it.copy(swipe_pad = isSwipePad) }
    }
}

private fun SavedTvRecord.toTv() = SavedTv(key, name, host, label, kind.toType(), port, token)

private fun TvKind.toType() = when (this) {
    TvKind.ANDROID_TV -> TvType.ANDROID_TV
    TvKind.APPLE_TV -> TvType.APPLE_TV
    TvKind.FIRE_TV -> TvType.FIRE_TV
}

private fun TvType.toKind() = when (this) {
    TvType.ANDROID_TV -> TvKind.ANDROID_TV
    TvType.APPLE_TV -> TvKind.APPLE_TV
    TvType.FIRE_TV -> TvKind.FIRE_TV
}

internal object SavedTvListSerializer : Serializer<SavedTvList> {
    override val defaultValue = SavedTvList()

    override suspend fun readFrom(input: InputStream): SavedTvList {
        val bytes = input.readBytes()
        try {
            return SavedTvList.ADAPTER.decode(bytes)
        } catch (e: IOException) {
            throw CorruptionException("Saved TVs cannot be read", e)
        }
    }

    override suspend fun writeTo(t: SavedTvList, output: OutputStream) = SavedTvList.ADAPTER.encode(output, t)
}

/** shortcut: carries over pairings of the proof of concept, delete before the first release */
private class PocPairings(context: Context) : DataMigration<SavedTvList> {
    private val paired = context.getSharedPreferences("paired", Context.MODE_PRIVATE)
    private val last = context.getSharedPreferences("last", Context.MODE_PRIVATE)

    override suspend fun shouldMigrate(currentData: SavedTvList) = paired.all.isNotEmpty()

    override suspend fun migrate(currentData: SavedTvList): SavedTvList {
        val lastName = last.getString("name", null)
        val old = paired.all.map { (name, key) ->
            SavedTvRecord(key.toString(), name, if (name == lastName) last.getString("host", null).orEmpty() else "")
        }
        val known = currentData.tvs.map { it.key }
        return currentData.copy(tvs = currentData.tvs + old.filter { it.key !in known }.sortedByDescending { it.name == lastName })
    }

    override suspend fun cleanUp() {
        paired.edit(commit = true) { clear() }
        last.edit(commit = true) { clear() }
    }
}
