package com.aurum.app.ui.common

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * The app's haptic vocabulary, the counterpart of `Haptics.swift`. Follows the
 * system's touch-feedback setting.
 */
class Touch(private val view: View) {
    /** One notch of a dial, or a segmented choice. */
    fun tick() { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    /** One item of a row passing under the finger. */
    fun roll() {
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK)
    }

    /** A firmer notch: the neutral point, or the end of a dial. */
    fun stop() { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }

    /** A look was kept or a frame was set. */
    fun confirm() {
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
    }
}

@Composable
fun rememberTouch(): Touch {
    val view = LocalView.current
    return remember(view) { Touch(view) }
}
