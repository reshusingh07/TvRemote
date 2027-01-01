package com.tvremote.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GlassTest {
    @get:Rule
    val rule = createComposeRule()

    private fun contrast(one: Color, other: Color): Float {
        val (dark, bright) = listOf(one.luminance(), other.luminance()).sorted()
        return (bright + 0.05f) / (dark + 0.05f)
    }

    /** Where the strongest light shines through the brightest part of the glass. */
    private fun Glass.brightest() = listOf(AmbientColors.mint, AmbientColors.blue, AmbientColors.violet, AmbientColors.teal)
        .map { light -> top.compositeOver(base.compositeOver(light.compositeOver(AmbientColors.background))) }
        .maxBy { it.luminance() }

    @Test
    fun `everything stays readable where the light is strongest`() {
        var icon = Color.Unspecified
        var power = Color.Unspecified
        rule.setContent {
            RemoteTheme {
                icon = MaterialTheme.colorScheme.onSurface
                power = MaterialTheme.colorScheme.error
            }
        }
        fun assertReadable(color: Color, glass: Glass, least: Float) =
            contrast(color, glass.brightest()).let { assertTrue(it >= least, "$it is less than $least") }
        assertReadable(icon, GlassColors.key, 4.5f)
        assertReadable(icon, GlassColors.home, 4.5f)
        assertReadable(GlassColors.barText, GlassColors.bar, 4.5f)
        assertReadable(power, GlassColors.key, 3f)
        assertReadable(PadColors.hint, GlassColors.pad, 3f)
        assertTrue(GlassColors.pad.brightest().luminance() < GlassColors.key.brightest().luminance())
    }

    private fun after(millis: Long): IntArray {
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(millis)
        val image = rule.onRoot().captureToImage()
        return IntArray(image.width * image.height).also { image.readPixels(it) }
    }

    @Test
    fun `the light wanders slowly, and stands still when it is held`() {
        var isMoving by mutableStateOf(true)
        rule.mainClock.autoAdvance = false
        rule.setContent { AmbientLight(isMoving, Modifier.size(180.dp, 390.dp)) }
        val start = after(100)
        assertFalse(start.contentEquals(after(5_000)))
        isMoving = false
        val held = after(100)
        assertContentEquals(held, after(5_000))
        isMoving = true
        assertFalse(held.contentEquals(after(5_000)))
    }

    private fun showScreen() {
        rule.mainClock.autoAdvance = false
        rule.setContent { RemoteTheme { ScreenSurface(ambient = Ambient.MOVING) { Box(it) } } }
    }

    @Test
    fun `the light rests when nobody touches the screen, and goes on from there at the next touch`() {
        showScreen()
        val start = after(100)
        assertFalse(start.contentEquals(after(IDLE_MILLIS / 2)))
        val resting = after(IDLE_MILLIS)
        assertContentEquals(resting, after(5_000))
        rule.onRoot().performTouchInput { click() }
        assertFalse(resting.contentEquals(after(5_000)))
        val restingAgain = after(IDLE_MILLIS)
        assertContentEquals(restingAgain, after(5_000))
    }

    @Test
    fun `a finger that stays on the screen keeps the light moving until it lifts`() {
        showScreen()
        rule.onRoot().performTouchInput { down(center) }
        val held = after(2 * IDLE_MILLIS + 500)
        assertFalse(held.contentEquals(after(3_000)))
        rule.onRoot().performTouchInput { up() }
        val resting = after(2 * IDLE_MILLIS)
        assertContentEquals(resting, after(5_000))
    }
}
