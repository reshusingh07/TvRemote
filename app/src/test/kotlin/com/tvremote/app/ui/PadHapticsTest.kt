package com.tvremote.app.ui

import android.os.VibrationEffect.Composition.PRIMITIVE_CLICK
import android.os.VibrationEffect.Composition.PRIMITIVE_TICK
import android.os.Vibrator
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowVibrator.PrimitiveEffect

@RunWith(RobolectricTestRunner::class)
class PadHapticsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val vibrator = shadowOf(context.getSystemService(Vibrator::class.java))
    private val usual = mutableListOf<HapticFeedbackType>()
    private val pad = PadHaptics(
        context,
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                usual += hapticFeedbackType
            }
        },
    )

    @Test
    fun `the pad is a fifth softer, and a refused press still feels different`() {
        vibrator.setSupportedPrimitives(listOf(PRIMITIVE_CLICK, PRIMITIVE_TICK))
        fun feel(type: HapticFeedbackType): List<PrimitiveEffect?> {
            pad.performHapticFeedback(type)
            return vibrator.primitiveSegmentsInPrimitiveEffects
        }
        assertEquals(listOf<PrimitiveEffect?>(PrimitiveEffect(PRIMITIVE_CLICK, 0.8f, 0)), feel(HapticFeedbackType.VirtualKey))
        assertEquals(listOf<PrimitiveEffect?>(PrimitiveEffect(PRIMITIVE_TICK, 0.8f, 0)), feel(HapticFeedbackType.SegmentFrequentTick))
        assertEquals(2, feel(HapticFeedbackType.Reject).size)
        assertEquals(emptyList(), usual)
    }

    @Test
    fun `a motor that cannot be scaled keeps the usual feedback`() {
        pad.performHapticFeedback(HapticFeedbackType.VirtualKey)
        assertEquals(listOf(HapticFeedbackType.VirtualKey), usual)
    }

    @Test
    @Config(sdk = [28])
    fun `an older phone keeps the usual feedback`() {
        pad.performHapticFeedback(HapticFeedbackType.VirtualKey)
        assertEquals(listOf(HapticFeedbackType.VirtualKey), usual)
    }
}
