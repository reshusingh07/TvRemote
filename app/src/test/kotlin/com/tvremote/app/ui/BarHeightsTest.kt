package com.tvremote.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BarHeightsTest {
    private val heights = BarHeights(6)

    @Test
    fun `the voice starts in the middle and travels outwards`() {
        heights.follow(1f, 220)
        for (bar in 1..5) assertTrue(heights[bar] < heights[bar - 1], "bar $bar")
        repeat(60) { heights.follow(1f, 16) }
        for (bar in 0..5) assertEquals(1f, heights[bar], 0.01f)
    }

    @Test
    fun `it rises faster than it sinks and ends at rest`() {
        heights.follow(1f, 32)
        val risen = heights[0]
        repeat(60) { heights.follow(1f, 16) }
        heights.follow(0f, 32)
        assertTrue(risen > 1f - heights[0])
        repeat(120) { heights.follow(0f, 16) }
        for (bar in 0..5) assertEquals(0f, heights[bar], 0.01f)
    }
}
