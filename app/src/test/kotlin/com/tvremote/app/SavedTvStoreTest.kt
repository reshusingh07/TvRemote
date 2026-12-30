package com.tvremote.app

import androidx.datastore.core.DataStoreFactory
import com.tvremote.androidtv.SavedTv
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
    fun `TVs survive a restart, last used first, even with the same name`() {
        afterStart {
            save(living)
            save(bedroom)
        }
        assertEquals(listOf(bedroom, living), afterStart { saved.first() }.tvs)
        afterStart { save(living.copy(host = "10.0.0.9")) }
        assertEquals(listOf(living.copy(host = "10.0.0.9"), bedroom), afterStart { saved.first() }.tvs)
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
    fun `shortcuts start ready-made, keep every edit and are not lost when a TV is saved or forgotten`() {
        val first = afterStart { saved.first() }.shortcuts
        assertEquals(listOf("YouTube", "Netflix", "Prime Video"), first.map { it.name })
        afterStart {
            editShortcuts { it.moved(first[2], by = -1) }
            editShortcuts { it - first[0] }
            useSwipePad(true)
            save(living)
            rename(living.key, "Living Room")
            forget(living.key)
        }
        assertEquals(Saved(emptyList(), listOf(first[2], first[1]), isSwipePad = true), afterStart { saved.first() })
        afterStart { editShortcuts { emptyList() } }
        assertEquals(emptyList(), afterStart { saved.first() }.shortcuts)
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
