package com.tvremote.app.ui

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition.PRIMITIVE_CLICK
import android.os.VibrationEffect.Composition.PRIMITIVE_TICK
import android.os.Vibrator
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

internal const val PAD_STRENGTH = 0.8f
private const val REJECT_GAP_MILLIS = 80

/** Softer than the keys, because the pad is used all the time. Android cannot scale its [usual] feedback, which is left for older phones. */
internal class PadHaptics(context: Context, private val usual: HapticFeedback) : HapticFeedback {
    private val vibrator = context.getSystemService(Vibrator::class.java)

    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        if (Build.VERSION.SDK_INT < 33 || !vibrator.areAllPrimitivesSupported(PRIMITIVE_CLICK, PRIMITIVE_TICK)) {
            usual.performHapticFeedback(hapticFeedbackType)
            return
        }
        val effect = VibrationEffect.startComposition()
        effect.addPrimitive(if (hapticFeedbackType == HapticFeedbackType.SegmentFrequentTick) PRIMITIVE_TICK else PRIMITIVE_CLICK, PAD_STRENGTH)
        if (hapticFeedbackType == HapticFeedbackType.Reject) effect.addPrimitive(PRIMITIVE_CLICK, PAD_STRENGTH, REJECT_GAP_MILLIS)
        vibrator.vibrate(effect.compose(), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
    }
}
