package com.tvremote.app

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoudnessTest {
    private val loudness = Loudness()

    private fun hear(amplitude: Int, slices: Int = 1): Float {
        val sound = ByteArray(640)
        repeat(320) {
            val sample = (amplitude * sin(2 * PI * 200 * it / 16_000)).toInt()
            sound[2 * it] = sample.toByte()
            sound[2 * it + 1] = (sample shr 8).toByte()
        }
        return List(slices) { loudness.of(sound, 0, sound.size) }.last()
    }

    @Test
    fun `silence is nothing and a louder voice is more`() {
        assertEquals(0f, hear(0))
        val quiet = hear(200)
        val loud = hear(1_000)
        assertTrue(0f < quiet && quiet < loud, "$quiet, $loud")
        assertEquals(1f, hear(Short.MAX_VALUE.toInt()))
    }

    @Test
    fun `an ordinary room is quiet, also when the microphone starts with nothing`() {
        hear(0, slices = 10)
        assertEquals(0f, hear(90, slices = 5))
    }

    @Test
    fun `a steady noise stops counting, and a voice above it still does`() {
        assertTrue(hear(400) > 0f)
        assertEquals(0f, hear(400, slices = 250))
        assertTrue(hear(1_500) > 0f)
    }
}
