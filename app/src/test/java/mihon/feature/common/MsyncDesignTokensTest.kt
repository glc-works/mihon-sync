package mihon.feature.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MsyncDesignTokensTest {

    @Test
    fun `radiusScaleDp enforces strictly increasing 4-step Material 3 scale`() {
        assertEquals(listOf(8, 12, 16, 20), MsyncDesignTokens.radiusScaleDp)
        val scale = MsyncDesignTokens.radiusScaleDp
        for (i in 0 until scale.lastIndex) {
            assertTrue(scale[i] < scale[i + 1], "Scale must be strictly increasing")
        }
    }

    @Test
    fun `token dp values match numeric contract`() {
        assertEquals(8f, MsyncDesignTokens.RadiusThumb.value)
        assertEquals(12f, MsyncDesignTokens.RadiusSubCard.value)
        assertEquals(16f, MsyncDesignTokens.RadiusCard.value)
        assertEquals(20f, MsyncDesignTokens.RadiusHeroCard.value)
        assertEquals(16f, MsyncDesignTokens.ScreenHorizontalPadding.value)
        assertEquals(14f, MsyncDesignTokens.CardContentPadding.value)
        assertEquals(12f, MsyncDesignTokens.CardSpacing.value)
        assertEquals(1f, MsyncDesignTokens.CardTonalElevation.value)
    }
}
