package com.tvremote.app.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.tvremote.app.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VoiceGlowTest {
    @get:Rule
    val rule = createComposeRule()

    private val glow = VoiceGlow()

    private fun follow(millis: Int, voice: Voice = Voice.LISTENING, level: Float = 0f) = repeat(millis / 10) { glow.follow(voice, level, 10) }

    @Test
    fun `it rises faster than it sinks and breathes again in silence`() {
        val calm = glow.energy
        follow(150, level = 1f)
        val risen = glow.energy - calm
        follow(2_000, level = 1f)
        val loud = glow.energy
        assertEquals(1f, loud, 0.01f)
        follow(150)
        assertTrue(risen > loud - glow.energy, "$risen, ${loud - glow.energy}")
        follow(3_000)
        assertEquals(calm, glow.energy, 0.06f)
    }

    @Test
    fun `the colours do not jump when processing starts`() {
        follow(5_000, level = 0.5f)
        val before = glow.drift
        follow(10, Voice.PROCESSING)
        assertEquals(before, glow.drift, 0.02f)
        follow(2_000, Voice.PROCESSING)
        assertEquals(1f, glow.flow, 0.01f)
    }

    @Test
    fun `the pad only glows while the voice is on, whichever way it ends`() {
        var voice by mutableStateOf(Voice.OFF)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            RemoteTheme { Pad(PadMode.SWIPE, { _, _ -> true }, { _, _ -> true }, Modifier.size(200.dp, 300.dp), voice = voice, voiceLevel = { 0.8f }) }
        }
        fun light(next: Voice, millis: Long): Float {
            voice = next
            Snapshot.sendApplyNotifications()
            rule.mainClock.advanceTimeBy(millis)
            val pixels = rule.onRoot().captureToImage().toPixelMap()
            return pixels[pixels.width / 2, pixels.height - 4].luminance()
        }
        val dark = light(Voice.OFF, 1_000)
        for (end in listOf(Voice.DONE, Voice.FAILED, Voice.OFF)) {
            assertTrue(light(Voice.STARTING, 400) > dark + 0.1f)
            assertTrue(light(Voice.LISTENING, 400) > dark + 0.1f)
            assertEquals(dark, light(end, 400), "$end")
        }
        // Tapped again before it has faded.
        light(Voice.LISTENING, 100)
        light(Voice.OFF, 50)
        assertTrue(light(Voice.LISTENING, 400) > dark + 0.1f)
        assertEquals(dark, light(Voice.OFF, 400))
    }
}
