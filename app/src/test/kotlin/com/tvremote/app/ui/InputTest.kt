package com.tvremote.app.ui

import com.tvremote.app.ui.PadKey.DOWN
import com.tvremote.app.ui.PadKey.LEFT
import com.tvremote.app.ui.PadKey.RIGHT
import com.tvremote.app.ui.PadKey.UP
import com.tvremote.core.TvType
import kotlin.test.Test
import kotlin.test.assertEquals

class InputTest {
    private fun swipe(vararg moves: Pair<Float, Float>): List<PadKey> {
        val direction = SwipeDirection(turnDistance = 100f)
        return moves.mapNotNull { (dx, dy) -> direction.move(dx, dy) }
    }

    @Test
    fun `a swipe is one press, however long it is and in whatever pieces it arrives`() {
        assertEquals(listOf(RIGHT), swipe(10f to 0f))
        assertEquals(listOf(RIGHT), swipe(*Array(100) { 10f to 0f }))
        assertEquals(listOf(LEFT), swipe(-900f to 0f, -900f to 0f))
        assertEquals(listOf(DOWN), swipe(3f to 10f))
        assertEquals(listOf(UP), swipe(-3f to -10f))
    }

    @Test
    fun `a slanted swipe keeps its arrow, turning back or around a corner is a new press`() {
        assertEquals(listOf(RIGHT), swipe(*Array(100) { 10f to 9f }))
        assertEquals(listOf(RIGHT), swipe(10f to 9f, *Array(100) { 9f to 10f }))
        assertEquals(listOf(RIGHT), swipe(100f to 0f, -90f to 0f))
        assertEquals(listOf(RIGHT, LEFT), swipe(100f to 0f, -100f to 0f))
        assertEquals(listOf(RIGHT, DOWN), swipe(100f to 0f, 0f to 100f))
    }

    @Test
    fun `the pairing code keeps only the characters a TV can show`() {
        assertEquals("89C853", cleanCode("89c853"))
        assertEquals("89C853", cleanCode(" 89-C8 53xyz1"))
        assertEquals("", cleanCode("ghi"))
        assertEquals("0427", cleanCode("a0 4b2-79", TvType.APPLE_TV))
    }
}
