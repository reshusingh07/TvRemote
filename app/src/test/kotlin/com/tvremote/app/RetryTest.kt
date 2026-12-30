package com.tvremote.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

class RetryTest {
    @Test
    fun `every other try goes without the network handle until trying again cannot help`() = runBlocking {
        val tries = mutableListOf<Boolean>()
        retryWithAndWithoutNetwork(delayMs = 0) { useNetwork ->
            tries += useNetwork
            tries.size < 4
        }
        assertEquals(listOf(true, false, true, false), tries)
    }
}
