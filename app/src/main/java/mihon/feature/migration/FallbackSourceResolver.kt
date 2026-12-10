package mihon.feature.migration

import mihon.feature.chapter.ChapterNumberNormalizer
import tachiyomi.domain.chapter.model.Chapter
import kotlin.math.abs

/**
 * Matches a reader's current chapter position onto a bound fallback source's chapter list
 * using canonical chapter normalization when a primary source breaks or fails Cloudflare.
 */
object FallbackSourceResolver {

    data class ChapterCandidate(
        val chapterId: Long,
        val name: String,
        val chapterNumber: Double,
    )

    fun findMatchingChapter(
        candidates: List<ChapterCandidate>,
        targetChapterNumber: Double,
    ): ChapterCandidate? {
        if (candidates.isEmpty() || targetChapterNumber < 0.0) return null

        val scored = candidates.mapNotNull { candidate ->
            val effectiveNum = if (candidate.chapterNumber >= 0.0) {
                candidate.chapterNumber
            } else {
                ChapterNumberNormalizer.parse(candidate.name).number ?: return@mapNotNull null
            }
            candidate to abs(effectiveNum - targetChapterNumber)
        }

        val exactOrNear = scored
            .filter { it.second <= 0.05 }
            .minByOrNull { it.second }
        if (exactOrNear != null) return exactOrNear.first

        // Fallback to nearest chapter within ±1.0 (e.g. split chapters 12.1 vs 12)
        return scored
            .filter { it.second <= 1.0 }
            .minByOrNull { it.second }
            ?.first
    }

    fun selectPrimaryFallback(bindings: List<FallbackSourceBinding>): FallbackSourceBinding? =
        bindings.maxByOrNull { it.addedAtMs }

    fun highestReadChapterNumber(chapters: List<Chapter>): Double? =
        chapters.asSequence()
            .filter { it.read && it.chapterNumber >= 0.0 }
            .maxOfOrNull { it.chapterNumber }
}
