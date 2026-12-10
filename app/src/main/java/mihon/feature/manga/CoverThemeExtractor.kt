package mihon.feature.manga

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight, dependency-free cover accent extractor and Material 3 tint synthesizer.
 */
object CoverThemeExtractor {

    /**
     * Extracts a vivid, non-neutral accent ARGB color from downscaled cover pixels.
     * Returns null if pixels are empty or overwhelmingly grayscale.
     */
    fun extractAccentArgb(pixels: IntArray): Int? {
        if (pixels.isEmpty()) return null

        // 12 hue buckets (30 deg each), weighted by saturation & mid-lightness
        val bucketWeight = FloatArray(12)
        val bucketR = FloatArray(12)
        val bucketG = FloatArray(12)
        val bucketB = FloatArray(12)

        for (argb in pixels) {
            val alpha = (argb ushr 24) and 0xFF
            if (alpha < 180) continue
            val r = ((argb ushr 16) and 0xFF) / 255f
            val g = ((argb ushr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f

            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val delta = maxC - minC
            val lightness = (maxC + minC) * 0.5f
            val saturation = if (delta == 0f) 0f else delta / (1f - kotlin.math.abs(2f * lightness - 1f))

            if (saturation < 0.22f || lightness < 0.14f || lightness > 0.88f) continue

            val hueDeg = when {
                delta == 0f -> 0f
                maxC == r -> 60f * (((g - b) / delta) % 6f)
                maxC == g -> 60f * (((b - r) / delta) + 2f)
                else -> 60f * (((r - g) / delta) + 4f)
            }.let { if (it < 0f) it + 360f else it }

            val bucket = ((hueDeg / 30f).toInt()).coerceIn(0, 11)
            val weight = saturation * (1f - kotlin.math.abs(lightness - 0.52f))
            bucketWeight[bucket] += weight
            bucketR[bucket] += r * weight
            bucketG[bucket] += g * weight
            bucketB[bucket] += b * weight
        }

        var bestIdx = -1
        var bestWeight = 0f
        for (i in 0 until 12) {
            if (bucketWeight[i] > bestWeight) {
                bestWeight = bucketWeight[i]
                bestIdx = i
            }
        }
        if (bestIdx == -1 || bestWeight <= 0.5f) return null

        val r = (bucketR[bestIdx] / bestWeight * 255f).toInt().coerceIn(0, 255)
        val g = (bucketG[bestIdx] / bestWeight * 255f).toInt().coerceIn(0, 255)
        val b = (bucketB[bestIdx] / bestWeight * 255f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Derives a readable, contrast-safe Material 3 ColorScheme tinted with [accentArgb].
     */
    fun applyAccentToScheme(base: ColorScheme, accentArgb: Int): ColorScheme {
        val raw = Color(accentArgb)
        val isDark = base.surface.luminance() < 0.5f

        val primary = if (isDark) {
            lerp(raw, Color.White, 0.35f)
        } else {
            lerp(raw, Color.Black, 0.22f)
        }
        val onPrimary = if (primary.luminance() > 0.5f) Color(0xFF101318) else Color.White
        val primaryContainer = if (isDark) {
            lerp(raw, base.surface, 0.62f)
        } else {
            lerp(raw, Color.White, 0.78f)
        }
        val onPrimaryContainer = if (isDark) {
            lerp(raw, Color.White, 0.80f)
        } else {
            lerp(raw, Color.Black, 0.65f)
        }
        val secondaryContainer = if (isDark) {
            lerp(raw, base.surfaceContainerHigh, 0.75f)
        } else {
            lerp(raw, Color.White, 0.85f)
        }
        val onSecondaryContainer = if (isDark) Color(0xFFE6E1E5) else Color(0xFF1D1B20)

        return base.copy(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            surfaceTint = primary,
        )
    }
}
