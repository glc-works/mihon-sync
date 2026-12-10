package mihon.feature.migration

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class FallbackSourceResolverTest {

    @Test
    fun `matches exact and normalized chapter numbers across fallback sources`() {
        val candidates = listOf(
            FallbackSourceResolver.ChapterCandidate(1L, "Vol. 1 Ch. 10", -1.0),
            FallbackSourceResolver.ChapterCandidate(2L, "Chapter 11.5", -1.0),
            FallbackSourceResolver.ChapterCandidate(3L, "Chapter 12", 12.0),
        )

        FallbackSourceResolver.findMatchingChapter(candidates, 10.0)
            .shouldNotBeNull().chapterId shouldBe 1L

        FallbackSourceResolver.findMatchingChapter(candidates, 11.5)
            .shouldNotBeNull().chapterId shouldBe 2L

        FallbackSourceResolver.findMatchingChapter(candidates, 12.2)
            .shouldNotBeNull().chapterId shouldBe 3L

        FallbackSourceResolver.findMatchingChapter(candidates, 50.0).shouldBeNull()
    }

    @Test
    fun `selects most recently added fallback binding`() {
        val older = FallbackSourceBinding(1L, "Source A", "/a", "Title", 1000L)
        val newer = FallbackSourceBinding(2L, "Source B", "/b", "Title", 2000L)
        FallbackSourceResolver.selectPrimaryFallback(listOf(older, newer)) shouldBe newer
    }
}
