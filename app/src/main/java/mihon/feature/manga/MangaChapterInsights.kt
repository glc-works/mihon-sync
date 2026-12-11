package mihon.feature.manga

import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.ui.manga.ChapterList
import tachiyomi.domain.chapter.model.Chapter
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
data class MangaReadingProgress(
    val totalCount: Int,
    val readCount: Int,
) {
    val unreadCount: Int
        get() = (totalCount - readCount).coerceAtLeast(0)

    val fraction: Float
        get() = if (totalCount <= 0) 0f else (readCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)

    val percent: Int
        get() = (fraction * 100f).roundToInt().coerceIn(0, 100)

    val isCaughtUp: Boolean
        get() = totalCount > 0 && unreadCount == 0
}

object MangaChapterInsights {

    fun computeReadingProgress(chapters: List<Chapter>): MangaReadingProgress {
        if (chapters.isEmpty()) {
            return MangaReadingProgress(totalCount = 0, readCount = 0)
        }
        val readCount = chapters.count { it.read }
        return MangaReadingProgress(
            totalCount = chapters.size,
            readCount = readCount,
        )
    }

    /**
     * Filters [items] for quick chapter jump/search on Manga Detail.
     * When [query] is blank, preserves the list verbatim including [ChapterList.MissingCount] separators.
     * When [query] is non-blank, matches exact/prefix chapter numbers first, then chapter name and scanlator.
     */
    fun filterChapterList(items: List<ChapterList>, query: String): List<ChapterList> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return items

        val chapterItems = items.filterIsInstance<ChapterList.Item>()
        val numericQuery = parseNumericQuery(trimmed)
        val lowered = trimmed.lowercase()

        val scored = chapterItems.mapNotNull { item ->
            val score = matchScore(item.chapter, lowered, numericQuery)
            if (score > 0) item to score else null
        }

        return scored
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /**
     * Filters raw [chapters] for the In-Reader Chapter Drawer quick jump/search.
     * Preserves original order when [query] is blank.
     */
    fun filterChapters(chapters: List<Chapter>, query: String): List<Chapter> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return chapters

        val numericQuery = parseNumericQuery(trimmed)
        val lowered = trimmed.lowercase()

        return chapters.mapNotNull { chapter ->
            val score = matchScore(chapter, lowered, numericQuery)
            if (score > 0) chapter to score else null
        }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /**
     * One-tap scanlator chip helper:
     * - [selectedScanlator] == null -> "All" (clear all exclusions).
     * - Tapping the already-sole-active scanlator resets back to "All".
     * - Tapping any scanlator focuses exclusively on that scanlator by excluding the rest.
     */
    fun toggleSingleScanlator(
        availableScanlators: Set<String>,
        currentExcluded: Set<String>,
        selectedScanlator: String?,
    ): Set<String> {
        if (selectedScanlator == null || availableScanlators.isEmpty()) {
            return emptySet()
        }
        if (selectedScanlator !in availableScanlators) {
            return currentExcluded
        }
        val activeSingle = activeSingleScanlator(availableScanlators, currentExcluded)
        return if (activeSingle == selectedScanlator) {
            emptySet()
        } else {
            availableScanlators - selectedScanlator
        }
    }

    /**
     * Returns the scanlator name when exactly one scanlator from [availableScanlators] is currently active
     * (all others excluded), or null when showing "All" or a custom multi-scanlator selection.
     */
    fun activeSingleScanlator(
        availableScanlators: Set<String>,
        currentExcluded: Set<String>,
    ): String? {
        if (availableScanlators.size <= 1) return null
        val included = availableScanlators - currentExcluded
        return included.singleOrNull()
    }

    private fun parseNumericQuery(raw: String): Double? {
        val stripped = raw
            .removePrefix("#")
            .removePrefix("ch.")
            .removePrefix("ch")
            .removePrefix("chapter")
            .trim()
        return stripped.toDoubleOrNull()
    }

    private fun matchScore(chapter: Chapter, loweredQuery: String, numericQuery: Double?): Int {
        var score = 0
        if (numericQuery != null && chapter.isRecognizedNumber) {
            val chNum = chapter.chapterNumber
            if (abs(chNum - numericQuery) < 0.0001) {
                score = maxOf(score, 1000)
            } else {
                val formattedNum = formatChapterNumberForMatch(chNum)
                val formattedQuery = formatChapterNumberForMatch(numericQuery)
                if (formattedNum.startsWith(formattedQuery)) {
                    score = maxOf(score, 600)
                } else if (formattedNum.contains(formattedQuery)) {
                    score = maxOf(score, 300)
                }
            }
        }
        val nameLower = chapter.name.lowercase()
        if (nameLower.contains(loweredQuery)) {
            score = maxOf(score, if (nameLower.startsWith(loweredQuery)) 500 else 250)
        }
        val scanlatorLower = chapter.scanlator?.lowercase().orEmpty()
        if (scanlatorLower.isNotEmpty() && scanlatorLower.contains(loweredQuery)) {
            score = maxOf(score, 150)
        }
        return score
    }

    private fun formatChapterNumberForMatch(num: Double): String {
        val asLong = num.toLong()
        return if (abs(num - asLong.toDouble()) < 0.0001) {
            asLong.toString()
        } else {
            num.toString()
        }
    }
}
