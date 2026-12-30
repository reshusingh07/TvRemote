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

internal class SavedTvStore(private val file: DataStore<SavedTvList>) {
    /** Most recently used first. */
    val tvs: Flow<List<SavedTv>> = file.data.map { list -> list.tvs.map { SavedTv(it.key, it.name, it.host) } }

    /** Adds or updates the TV and makes it the most recently used one. */
    suspend fun save(tv: SavedTv) {
        file.updateData { list ->
            SavedTvList(listOf(SavedTvRecord(tv.key, tv.name, tv.host)) + list.tvs.filter { it.key != tv.key })
        }
    }

    suspend fun forget(key: String) {
        file.updateData { list -> SavedTvList(list.tvs.filter { it.key != key }) }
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
        return SavedTvList(currentData.tvs + old.filter { it.key !in known }.sortedByDescending { it.name == lastName })
    }

    override suspend fun cleanUp() {
        paired.edit(commit = true) { clear() }
        last.edit(commit = true) { clear() }
    }
}
