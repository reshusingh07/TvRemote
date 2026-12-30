package com.tvremote.app

import android.content.Context
import androidx.core.content.edit
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStore
import com.tvremote.androidtv.SavedTv
import com.tvremote.app.proto.SavedTvList
import com.tvremote.app.proto.SavedTvRecord
import com.tvremote.app.proto.ShortcutList
import com.tvremote.app.proto.ShortcutRecord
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

/** [link] is opened on the TV, which picks the app for it. */
data class Shortcut(val name: String, val link: String)

/** Each of these opened its app on a real TV. YouTube Music is missing because no link opens it. */
internal val readyShortcuts = listOf(
    Shortcut("YouTube", "https://www.youtube.com"),
    Shortcut("Netflix", "https://www.netflix.com/title"),
    Shortcut("Prime Video", "https://app.primevideo.com"),
    Shortcut("Hotstar", "https://www.hotstar.com"),
    Shortcut("Spotify", "spotify://"),
    Shortcut("Apple TV", "https://tv.apple.com"),
)

private val firstShortcuts = readyShortcuts.take(3)

internal data class Saved(
    /** Most recently used first. */
    val tvs: List<SavedTv> = emptyList(),
    val shortcuts: List<Shortcut> = firstShortcuts,
    val isSwipePad: Boolean = false,
)

private val SavedTvList.shortcutsOrFirst
    get() = shortcuts?.items?.map { Shortcut(it.name, it.link) } ?: firstShortcuts

internal class SavedTvStore(private val file: DataStore<SavedTvList>) {
    val saved: Flow<Saved> = file.data.map { list ->
        Saved(list.tvs.map { SavedTv(it.key, it.name, it.host, it.label) }, list.shortcutsOrFirst, list.swipe_pad)
    }

    /** Adds or updates the TV and makes it the most recently used one. Keeps the label the user gave it. */
    suspend fun save(tv: SavedTv) {
        file.updateData { list ->
            val (old, others) = list.tvs.partition { it.key == tv.key }
            val label = old.firstOrNull()?.label ?: tv.label
            list.copy(tvs = listOf(SavedTvRecord(tv.key, tv.name, tv.host, label)) + others)
        }
    }

    suspend fun rename(key: String, label: String) {
        file.updateData { list -> list.copy(tvs = list.tvs.map { if (it.key == key) it.copy(label = label) else it }) }
    }

    suspend fun forget(key: String) {
        file.updateData { list -> list.copy(tvs = list.tvs.filter { it.key != key }) }
    }

    suspend fun editShortcuts(edit: (List<Shortcut>) -> List<Shortcut>) {
        file.updateData { list ->
            list.copy(shortcuts = ShortcutList(edit(list.shortcutsOrFirst).map { ShortcutRecord(it.name, it.link) }))
        }
    }

    suspend fun useSwipePad(isSwipePad: Boolean) {
        file.updateData { it.copy(swipe_pad = isSwipePad) }
    }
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

internal fun List<Shortcut>.moved(shortcut: Shortcut, by: Int): List<Shortcut> {
    val from = indexOf(shortcut)
    val to = from + by
    return if (from < 0 || to !in indices) this else toMutableList().apply { add(to, removeAt(from)) }
}

/** People type "netflix.com", but the TV only opens complete links. */
internal fun completeLink(typed: String): String = typed.trim().let { if (it.isEmpty() || ':' in it) it else "https://$it" }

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
