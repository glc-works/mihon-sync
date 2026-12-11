package mihon.feature.common

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

enum class MihonHapticKind {
    CHIP_TOGGLE,
    ACTION_CONFIRM,
    SUCCESS,
    DESTRUCTIVE,
    SNAP,
}

object MihonHapticsPolicy {
    fun feedbackConstant(kind: MihonHapticKind, sdkInt: Int): Int {
        return when (kind) {
            MihonHapticKind.CHIP_TOGGLE,
            MihonHapticKind.SNAP,
            -> HapticFeedbackConstants.CLOCK_TICK
            MihonHapticKind.ACTION_CONFIRM -> HapticFeedbackConstants.CONTEXT_CLICK
            MihonHapticKind.SUCCESS -> {
                if (sdkInt >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.CONFIRM
                } else {
                    HapticFeedbackConstants.CONTEXT_CLICK
                }
            }
            MihonHapticKind.DESTRUCTIVE -> {
                if (sdkInt >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.REJECT
                } else {
                    HapticFeedbackConstants.LONG_PRESS
                }
            }
        }
    }
}

@Composable
fun rememberMihonHaptics(): (MihonHapticKind) -> Unit {
    val view = LocalView.current
    return remember(view) {
        { kind ->
            val constant = MihonHapticsPolicy.feedbackConstant(kind, Build.VERSION.SDK_INT)
            view.performHapticFeedback(constant)
        }
    }
}
