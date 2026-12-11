package mihon.feature.common

import android.os.Build
import android.view.HapticFeedbackConstants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WaveDCraftAndSearchTest {

    @Test
    fun `ReducedMotionPolicy treats zero or negative animator scale as reduced motion`() {
        assertTrue(ReducedMotionPolicy.isReducedMotion(0f))
        assertTrue(ReducedMotionPolicy.isReducedMotion(-1f))
        assertFalse(ReducedMotionPolicy.isReducedMotion(0.5f))
        assertFalse(ReducedMotionPolicy.isReducedMotion(1f))
        assertFalse(ReducedMotionPolicy.isReducedMotion(2f))
    }

    @Test
    fun `MihonHapticsPolicy maps modern API 30+ constants and graceful fallbacks`() {
        assertEquals(
            HapticFeedbackConstants.CLOCK_TICK,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.CHIP_TOGGLE, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.CLOCK_TICK,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.SNAP, Build.VERSION_CODES.Q),
        )
        assertEquals(
            HapticFeedbackConstants.CONTEXT_CLICK,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.ACTION_CONFIRM, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.CONFIRM,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.SUCCESS, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.CONTEXT_CLICK,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.SUCCESS, Build.VERSION_CODES.Q),
        )
        assertEquals(
            HapticFeedbackConstants.REJECT,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.DESTRUCTIVE, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.LONG_PRESS,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.DESTRUCTIVE, Build.VERSION_CODES.Q),
        )
    }
}
