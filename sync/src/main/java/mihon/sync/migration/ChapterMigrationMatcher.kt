package mihon.sync.migration

import tachiyomi.domain.chapter.model.Chapter
import java.util.Locale

data class ChapterMigrationMatch(
    val target: Chapter,
    val source: Chapter?,
    val markReadFromMax: Boolean,
)

/**
 * Matches target source chapters back to previous source chapters during manga migration:
 * 1. Exact recognized chapter number match (preferring same scanlator when duplicates exist).
 * 2. Fallback normalized chapter name match for unnumbered/special chapters (`!isRecognizedNumber`).
 * 3. Single-chapter (oneshot) fallback or high token similarity (>= 0.85) fallback.
 */
object ChapterMigrationMatcher {

    private val NOISE_PREFIX =
        Regex("^(?:vol(?:ume)?\\.?\\s*\\d+\\s*)?(?:ch(?:apter)?|ep(?:isode)?|c)\\.?\\s*", RegexOption.IGNORE_CASE)
    private val NON_ALNUM = Regex("[^\\p{L}\\p{Nd}]+")

    fun matchChapters(
        prevChapters: List<Chapter>,
        targetChapters: List<Chapter>,
    ): List<ChapterMigrationMatch> {
        if (targetChapters.isEmpty()) return emptyList()

        val maxChapterRead = prevChapters
            .filter { it.read && it.isRecognizedNumber }
            .maxOfOrNull { it.chapterNumber }

        val prevByNumber = prevChapters
            .filter { it.isRecognizedNumber }
            .groupBy { it.chapterNumber }

        val prevByNormalizedName = prevChapters
            .mapNotNull { ch -> normalizeName(ch.name).takeIf { it.isNotEmpty() }?.let { it to ch } }
            .groupBy({ it.first }, { it.second })

        val usedPrevIds = mutableSetOf<Long>()

        return targetChapters.map { target ->
            var matched: Chapter? = null

            // 1. Primary: recognized chapter number match
            if (target.isRecognizedNumber) {
                val candidates = prevByNumber[target.chapterNumber].orEmpty()
                matched = pickBestCandidate(candidates, target, usedPrevIds)
            }

            // 2. Fallback: normalized chapter name match (essential for specials, prologues, extras, unnumbered)
            if (matched == null) {
                val normalized = normalizeName(target.name)
                if (normalized.isNotEmpty()) {
                    matched = pickBestCandidate(prevByNormalizedName[normalized].orEmpty(), target, usedPrevIds)
                }
            }

            // 3. Fallback: single-chapter / oneshot direct match
            if (matched == null && prevChapters.size == 1 && targetChapters.size == 1) {
                matched = prevChapters.first()
            }

            // 4. Fallback: high token similarity for unnumbered chapters with slightly different punctuation/titles
            if (matched == null && !target.isRecognizedNumber) {
                val targetTokens = tokenize(target.name)
                if (targetTokens.isNotEmpty()) {
                    val best = prevChapters
                        .asSequence()
                        .filter { it.id !in usedPrevIds }
                        .map { it to tokenSimilarity(targetTokens, tokenize(it.name)) }
                        .filter { it.second >= 0.85 }
                        .maxByOrNull { it.second }
                    matched = best?.first
                }
            }

            if (matched != null) {
                usedPrevIds += matched.id
            }

            val markReadFromMax = target.isRecognizedNumber &&
                maxChapterRead != null &&
                target.chapterNumber <= maxChapterRead

            ChapterMigrationMatch(
                target = target,
                source = matched,
                markReadFromMax = markReadFromMax,
            )
        }
    }

    private fun pickBestCandidate(
        candidates: List<Chapter>,
        target: Chapter,
        usedPrevIds: Set<Long>,
    ): Chapter? {
        if (candidates.isEmpty()) return null
        val unused = candidates.filter { it.id !in usedPrevIds }.ifEmpty { candidates }
        val sameScanlator = target.scanlator?.takeIf { it.isNotBlank() }?.let { scan ->
            unused.firstOrNull { it.scanlator.equals(scan, ignoreCase = true) }
        }
        if (sameScanlator != null) return sameScanlator
        // Prefer a chapter carrying progress (read, mid-chapter page, or bookmark)
        return unused.maxByOrNull { ch ->
            (if (ch.read) 4 else 0) + (if (ch.lastPageRead > 0) 2 else 0) + (if (ch.bookmark) 1 else 0)
        }
    }

    internal fun normalizeName(raw: String): String {
        val trimmed = raw.trim().lowercase(Locale.ROOT)
        val withoutPrefix = NOISE_PREFIX.replace(trimmed, "")
        return NON_ALNUM.replace(withoutPrefix, " ").trim()
    }

    private fun tokenize(raw: String): Set<String> =
        normalizeName(raw).split(' ').filter { it.isNotEmpty() }.toSet()

    private fun tokenSimilarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val overlap = a.count { it in b }
        return (2.0 * overlap) / (a.size + b.size)
    }
}
