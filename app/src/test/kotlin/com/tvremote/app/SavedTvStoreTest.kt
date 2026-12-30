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
        assertEquals(listOf(bedroom, living), afterStart { tvs.first() })
        afterStart { save(living.copy(host = "10.0.0.9")) }
        assertEquals(listOf(living.copy(host = "10.0.0.9"), bedroom), afterStart { tvs.first() })
    }

    @Test
    fun `forgetting removes only that TV`() {
        afterStart {
            save(living)
            save(bedroom)
            forget(bedroom.key)
        }
        assertEquals(listOf(living), afterStart { tvs.first() })
    }

    @Test
    fun `a damaged file starts over and can be used again`() {
        afterStart { save(living) }
        val intact = file.readBytes()
        for (damaged in listOf(intact.copyOf(intact.size - 3), ByteArray(40) { 0x7F })) {
            file.writeBytes(damaged)
            assertEquals(emptyList(), afterStart { tvs.first() })
            afterStart { save(bedroom) }
            assertEquals(listOf(bedroom), afterStart { tvs.first() })
        }
    }
}
