package mihon.feature.reader

import kotlin.math.roundToInt

/**
 * Pure JVM helper for the In-Reader Quick Display & Eye-Comfort sheet.
 * Maps friendly one-tap comfort presets to existing [ReaderPreferences.colorFilter],
 * [ReaderPreferences.colorFilterValue], and [ReaderPreferences.colorFilterMode] preferences.
 */
enum class ReaderEyeComfortPreset(
    val rgbHex: Int,
    val defaultAlphaPercent: Int,
    val preferredBlendModeIndex: Int,
) {
    OFF(rgbHex = 0x000000, defaultAlphaPercent = 0, preferredBlendModeIndex = 0),
    WARM_PAPER(rgbHex = 0xF5D7A1, defaultAlphaPercent = 24, preferredBlendModeIndex = 0),
    AMBER_NIGHT(rgbHex = 0xFF9E3D, defaultAlphaPercent = 32, preferredBlendModeIndex = 0),
    SOFT_DIM(rgbHex = 0x000000, defaultAlphaPercent = 35, preferredBlendModeIndex = 0),
    CUSTOM(rgbHex = 0x000000, defaultAlphaPercent = 30, preferredBlendModeIndex = 0),
}

object ReaderDisplayPresets {

    const val MIN_INTENSITY_PERCENT = 10
    const val MAX_INTENSITY_PERCENT = 75

    fun detectPreset(
        colorFilterEnabled: Boolean,
        colorFilterValue: Int,
    ): ReaderEyeComfortPreset {
        if (!colorFilterEnabled) return ReaderEyeComfortPreset.OFF
        val rgb = colorFilterValue and 0x00FFFFFF
        return when (rgb) {
            ReaderEyeComfortPreset.WARM_PAPER.rgbHex -> ReaderEyeComfortPreset.WARM_PAPER
            ReaderEyeComfortPreset.AMBER_NIGHT.rgbHex -> ReaderEyeComfortPreset.AMBER_NIGHT
            ReaderEyeComfortPreset.SOFT_DIM.rgbHex -> ReaderEyeComfortPreset.SOFT_DIM
            else -> ReaderEyeComfortPreset.CUSTOM
        }
    }

    fun buildColorArgb(preset: ReaderEyeComfortPreset, intensityPercent: Int = preset.defaultAlphaPercent): Int {
        val clamped = intensityPercent.coerceIn(0, 100)
        val alpha = ((clamped / 100f) * 255f).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (preset.rgbHex and 0x00FFFFFF)
    }

    fun withIntensityPercent(existingArgb: Int, intensityPercent: Int): Int {
        val clamped = intensityPercent.coerceIn(MIN_INTENSITY_PERCENT, MAX_INTENSITY_PERCENT)
        val alpha = ((clamped / 100f) * 255f).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (existingArgb and 0x00FFFFFF)
    }

    fun extractIntensityPercent(argb: Int): Int {
        val alpha = (argb ushr 24) and 0xFF
        return ((alpha / 255f) * 100f).roundToInt().coerceIn(0, 100)
    }
}
