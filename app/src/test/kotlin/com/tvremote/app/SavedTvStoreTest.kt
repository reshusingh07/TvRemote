package com.tvremote.app

import androidx.datastore.core.DataStoreFactory
import com.tvremote.core.SavedTv
import com.tvremote.core.TvType
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class SavedTvStoreTest {
    private val directory = Files.createTempDirectory("tvremote").toFile()
    private val file = File(directory, "saved_tvs.pb")
    private val living = SavedTv("key-1", "R3G", "10.0.0.1")
    private val bedroom = SavedTv("key-2", "R3G", "10.0.0.2")

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    /** Every call is like a new app start: DataStore allows one instance per file at a time. */
    private fun <T> afterStart(block: suspend SavedTvStore.() -> T): T = runBlocking {
        val job = Job()
        val scope = CoroutineScope(Dispatchers.IO + job)
        try {
            SavedTvStore(DataStoreFactory.create(SavedTvListSerializer, startOver, scope = scope) { file }).block()
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun `TVs survive a restart in the order they were added, even with the same name`() {
        afterStart {
            save(living)
            save(bedroom)
        }
        assertEquals(listOf(living, bedroom), afterStart { saved.first() }.tvs)
        afterStart { save(living.copy(host = "10.0.0.9")) }
        assertEquals(listOf(living.copy(host = "10.0.0.9"), bedroom), afterStart { saved.first() }.tvs)
    }

    @Test
    fun `the last used TV survives a restart`() {
        afterStart {
            save(living)
            save(bedroom)
            use(bedroom.key)
        }
        assertEquals(bedroom.key, afterStart { saved.first() }.lastUsed)
    }

    @Test
    fun `forgetting removes only that TV`() {
        afterStart {
            save(living)
            save(bedroom)
            forget(bedroom.key)
        }
        assertEquals(listOf(living), afterStart { saved.first() }.tvs)
    }

    @Test
    fun `the user's name for a TV survives reconnecting, and an empty one brings back the TV's own`() {
        afterStart {
            save(living)
            rename(living.key, "Living Room")
            save(living.copy(host = "10.0.0.9"))
        }
        val renamed = afterStart { saved.first() }.tvs.single()
        assertEquals("Living Room", renamed.title)
        assertEquals(living.name to "10.0.0.9", renamed.name to renamed.host)
        afterStart { rename(living.key, "") }
        assertEquals("R3G", afterStart { saved.first() }.tvs.single().title)
    }

    @Test
    fun `the chosen pad is not lost when a TV is saved or forgotten`() {
        afterStart {
            useSwipePad(true)
            save(living)
            rename(living.key, "Living Room")
            forget(living.key)
        }
        assertEquals(Saved(isSwipePad = true), afterStart { saved.first() })
    }

    @Test
    fun `a file from before Apple TVs were supported loads as it was`() {
        file.writeBytes("0a120a016112035233471a0831302e302e302e311801220161".hexToByteArray())
        assertEquals(Saved(listOf(SavedTv("a", "R3G", "10.0.0.1", type = TvType.ANDROID_TV)), isSwipePad = true, lastUsed = "a"), afterStart { saved.first() })
    }

    @Test
    fun `an Apple TV keeps its kind and its latest port`() {
        val apple = SavedTv("key-3", "R3G", "10.0.0.3", type = TvType.APPLE_TV, port = 49153)
        afterStart {
            save(living)
            save(apple)
            rename(apple.key, "Kitchen")
            save(apple.copy(port = 49200))
        }
        assertEquals(listOf(living, apple.copy(label = "Kitchen", port = 49200)), afterStart { saved.first() }.tvs)
    }

    @Test
    fun `a Fire TV keeps its kind, and its latest token`() {
        val fire = SavedTv("key-4", "R3G", "10.0.0.4", type = TvType.FIRE_TV, token = "old")
        afterStart {
            save(living)
            save(fire)
            save(fire.copy(token = "new"))
        }
        assertEquals(listOf(living, fire.copy(token = "new")), afterStart { saved.first() }.tvs)
    }

    @Test
    fun `a damaged file starts over and can be used again`() {
        afterStart { save(living) }
        val intact = file.readBytes()
        for (damaged in listOf(intact.copyOf(intact.size - 3), ByteArray(40) { 0x7F })) {
            file.writeBytes(damaged)
            assertEquals(emptyList(), afterStart { saved.first() }.tvs)
            afterStart { save(bedroom) }
            assertEquals(listOf(bedroom), afterStart { saved.first() }.tvs)
        }
    }
}
