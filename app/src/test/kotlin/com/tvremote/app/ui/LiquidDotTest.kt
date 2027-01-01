package com.tvremote.app.ui

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** One pixel is one dp here. */
@RunWith(RobolectricTestRunner::class)
class LiquidDotTest {
    @get:Rule
    val rule = createComposeRule()

    private val area = IntSize(328, 525)
    private val middle = Offset(164f, 262.5f)
    private val rates = listOf(60, 90, 120)

    private object NoFrames : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = awaitCancellation()
    }

    /** Only moves when it is told to. */
    private fun dot(scale: Float = 1f): LiquidDot {
        val motion = object : MotionDurationScale {
            override val scaleFactor = scale
        }
        return LiquidDot(CoroutineScope(Job() + Dispatchers.Unconfined + NoFrames + motion), Density(1f))
    }

    private class Moment(val x: Float, val y: Float, val tilt: Float, val stretch: Float)

    /** [finger] is where it is after some seconds, from the middle, or null while it is up. */
    private fun play(rate: Int, seconds: Float, dot: LiquidDot = dot(), finger: (Float) -> Offset?): List<Moment> =
        List((rate * seconds).toInt()) {
            dot.follow(finger((it + 1f) / rate)?.plus(middle), area)
            dot.step(1f / rate)
            Moment(dot.x, dot.y, dot.tiltDegrees, dot.stretch)
        }

    @Test
    fun `it follows and returns as in the prototype, at any frame rate`() {
        for (rate in rates) {
            val way = play(rate, 2f) { if (it <= 1f) Offset(100f, 0f) else null }
            val almostThere = (way.indexOfFirst { it.x >= 90f } + 1f) / rate
            assertEquals(0.2f, almostThere, absoluteTolerance = 0.02f, "$rate")
            assertEquals(100f, way[rate - 1].x, absoluteTolerance = 0.5f, "$rate")
            assertEquals(-1.6f, way.minOf { it.x }, absoluteTolerance = 0.4f, "$rate")
            assertEquals(0f, way.last().x, absoluteTolerance = 0.3f, "$rate")
        }
    }

    @Test
    fun `it looks the same at any frame rate while the finger moves`() {
        val (slow, middle, fast) = rates.map { rate -> play(rate, 0.5f) { Offset(300f * it, -400f * it) } }
        for (tenth in 1..5) {
            val moments = listOf(slow[6 * tenth - 1], middle[9 * tenth - 1], fast[12 * tenth - 1])
            for (moment in moments) {
                assertEquals(moments[0].x, moment.x, absoluteTolerance = 2f)
                assertEquals(moments[0].y, moment.y, absoluteTolerance = 2f)
                assertEquals(moments[0].tilt, moment.tilt, absoluteTolerance = 0.6f)
            }
        }
    }

    @Test
    fun `the faster it moves the more it tilts and stretches, up to its limits, and then it is round again`() {
        val dot = dot()
        val slow = play(120, 0.5f) { Offset(100f * it, 0f) }.maxOf { it.tilt }
        val fast = play(120, 0.5f) { Offset(260f * it, 0f) }.maxOf { it.tilt }
        assertTrue(slow in 1f..4f && fast > slow * 2, "$slow and $fast")
        val wild = play(120, 2f, dot) { Offset(if ((it * 5).toInt() % 2 == 0) 127f else -127f, 0f) }
        assertTrue(wild.maxOf { it.tilt } in 15f..22f, "${wild.maxOf { it.tilt }}")
        assertTrue(wild.maxOf { it.stretch } in 1.08f..1.13f, "${wild.maxOf { it.stretch }}")
        play(120, 1.5f, dot) { null }
        assertEquals(1f, dot.stretch, absoluteTolerance = 0.001f)
        assertEquals(1f, dot.compression, absoluteTolerance = 0.001f)
    }

    @Test
    fun `it never jumps, also when the finger turns, lifts and comes back at once`() {
        val dot = dot()
        val fingers = listOf(Offset(127f, 200f), Offset(-127f, -200f), null, Offset(127f, -200f), null, Offset(-127f, 200f))
        val way = play(120, 1.8f, dot) { fingers[(it * 20).toInt() % fingers.size] }
        for ((one, next) in way.zipWithNext()) {
            val distance = hypot(next.x - one.x, next.y - one.y)
            assertTrue(distance < 45f, "$distance in one frame")
            assertTrue(abs(next.tilt - one.tilt) < 4f, "${one.tilt} to ${next.tilt}")
        }
    }

    @Test
    fun `all of it stays on the pad when the finger leaves it`() {
        for (corner in listOf(Offset(900f, 900f), Offset(-900f, 900f), Offset(900f, -900f), Offset(-900f, -900f))) {
            val dot = dot()
            for (moment in play(60, 0.4f, dot) { corner * it } + play(60, 1f, dot) { null }) {
                val radius = 27f * moment.stretch
                assertTrue(abs(moment.x) + radius <= middle.x && abs(moment.y) + radius <= middle.y, "${moment.x}, ${moment.y}")
            }
        }
        dot().follow(Offset.Zero, IntSize(10, 10))
    }

    @Test
    fun `it stops calculating once it is still`() {
        lateinit var dot: LiquidDot
        rule.setContent { dot = rememberLiquidDot() }
        fun finger(at: Offset?) {
            rule.runOnUiThread { dot.follow(at, area) }
            rule.waitForIdle()
            assertFalse(dot.isMoving)
        }
        finger(middle + Offset(50f, -20f))
        assertEquals(50f to -20f, dot.x to dot.y)
        assertEquals(1f, dot.pressure)
        finger(null)
        assertEquals(0f to 0f, dot.x to dot.y)
        assertEquals(0f to 0f, dot.energy to dot.pressure)
    }

    @Test
    fun `without animations it is at the finger right away and keeps its shape`() {
        val dot = dot(scale = 0f)
        dot.follow(middle + Offset(50f, -20f), area)
        assertEquals(50f to -20f, dot.x to dot.y)
        assertEquals(1f, dot.stretch)
        dot.follow(null, area)
        assertEquals(0f to 0f, dot.x to dot.y)
    }
}
