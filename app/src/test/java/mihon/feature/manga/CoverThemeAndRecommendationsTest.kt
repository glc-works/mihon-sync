package mihon.feature.manga

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CoverThemeAndRecommendationsTest {

    @Test
    fun `CoverThemeExtractor picks vivid dominant accent and ignores grayscale`() {
        val grayscale = IntArray(64) { 0xFF808080.toInt() }
        CoverThemeExtractor.extractAccentArgb(grayscale).shouldBeNull()

        val crimson = IntArray(64) { 0xFFD93848.toInt() }
        val extracted = CoverThemeExtractor.extractAccentArgb(crimson).shouldNotBeNull()
        val r = (extracted ushr 16) and 0xFF
        val g = (extracted ushr 8) and 0xFF
        val b = extracted and 0xFF
        (r > 180 && g < 100 && b < 110) shouldBe true
    }

    @Test
    fun `MangaRecommendationsService parses AniList GraphQL response cleanly`() {
        val sampleJson = """
            {
              "data": {
                "Media": {
                  "recommendations": {
                    "nodes": [
                      {
                        "rating": 42,
                        "mediaRecommendation": {
                          "id": 30002,
                          "title": { "romaji": "Berserk", "english": "Berserk", "native": "ベルセルク" },
                          "coverImage": { "large": "https://img/berserk.jpg", "medium": "https://img/berserk_m.jpg" },
                          "meanScore": 93
                        }
                      },
                      {
                        "rating": 20,
                        "mediaRecommendation": {
                          "id": 30642,
                          "title": { "romaji": "Vinland Saga", "english": null, "native": "ヴィンランド・サガ" },
                          "coverImage": { "large": null, "medium": "https://img/vinland.jpg" },
                          "meanScore": 89
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val recs = MangaRecommendationsService.parseRecommendationsResponse(sampleJson, excludeTitle = "Vagabond")
        recs shouldHaveSize 2
        recs[0].title shouldBe "Berserk"
        recs[0].coverUrl shouldBe "https://img/berserk.jpg"
        recs[0].meanScore shouldBe 93
        recs[1].title shouldBe "Vinland Saga"
        recs[1].coverUrl shouldBe "https://img/vinland.jpg"
    }
}
