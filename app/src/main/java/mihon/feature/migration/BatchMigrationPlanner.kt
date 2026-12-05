package mihon.feature.migration

import kotlinx.serialization.Serializable
import mihon.feature.chapter.ChapterNumberNormalizer
import java.text.Normalizer

@Serializable
enum class MigrationMatchConfidence {
    HIGH,
    MEDIUM,
    LOW,
    NO_MATCH,
}

data class SourceMigrationItem(
    val mangaId: Long,
    val sourceId: Long,
    val title: String,
    val author: String? = null,
    val externalAnchors: Set<String> = emptySet(),
    val latestChapterNumber: Double? = null,
)

data class TargetMigrationCandidate(
    val sourceId: Long,
    val sourceName: String,
    val url: String,
    val title: String,
    val author: String? = null,
    val externalAnchors: Set<String> = emptySet(),
    val chapterNames: List<String> = emptyList(),
)

data class ScoredMigrationCandidate(
    val candidate: TargetMigrationCandidate,
    val score: Double,
    val confidence: MigrationMatchConfidence,
    val matchedAnchor: Boolean,
    val maxNormalizedChapter: Double?,
)

data class BatchMigrationEntry(
    val sourceItem: SourceMigrationItem,
    val recommended: ScoredMigrationCandidate?,
    val alternatives: List<ScoredMigrationCandidate>,
    val confidence: MigrationMatchConfidence,
)

data class BatchMigrationPlan(
    val entries: List<BatchMigrationEntry>,
) {
    val highConfidenceCount: Int
        get() = entries.count { it.confidence == MigrationMatchConfidence.HIGH }

    val needsReviewCount: Int
        get() = entries.count {
            it.confidence == MigrationMatchConfidence.MEDIUM || it.confidence == MigrationMatchConfidence.LOW
        }

    val unmatchedCount: Int
        get() = entries.count { it.confidence == MigrationMatchConfidence.NO_MATCH }
}

/**
 * Deterministic Batch / Mass Source Migration Planner (issue #22).
 *
 * Ranks candidate target entries across fallback sources using:
 * 1. External tracker anchors (`mal`, `anilist`, `mangaupdates`, `mangadex`) — highest priority.
 * 2. Normalized title similarity (exact match + token Jaccard + Levenshtein ratio).
 * 3. Normalized author match bonus.
 * 4. Canonical chapter number coverage proximity via [ChapterNumberNormalizer].
 *
 * Produces a previewable [BatchMigrationPlan] before handing confirmed entries to `MigrateMangaUseCase`.
 */
object BatchMigrationPlanner {

    private val NON_ALNUM = Regex("""[^\p{L}\p{N}]+""")

    fun buildPlan(
        sourceItems: List<SourceMigrationItem>,
        candidatesByMangaId: Map<Long, List<TargetMigrationCandidate>>,
    ): BatchMigrationPlan {
        val entries = sourceItems.map { item ->
            val rawCandidates = candidatesByMangaId[item.mangaId]
                .orEmpty()
                .filter { it.sourceId != item.sourceId }
            val scored = rawCandidates
                .map { scoreCandidate(item, it) }
                .sortedWith(
                    compareByDescending<ScoredMigrationCandidate> { it.matchedAnchor }
                        .thenByDescending { it.score }
                        .thenByDescending { it.maxNormalizedChapter ?: Double.NEGATIVE_INFINITY },
                )
            val top = scored.firstOrNull()?.takeIf { it.confidence != MigrationMatchConfidence.NO_MATCH }
            BatchMigrationEntry(
                sourceItem = item,
                recommended = top,
                alternatives = if (top != null) scored.drop(1) else scored,
                confidence = top?.confidence ?: MigrationMatchConfidence.NO_MATCH,
            )
        }
        return BatchMigrationPlan(entries)
    }

    fun scoreCandidate(
        source: SourceMigrationItem,
        candidate: TargetMigrationCandidate,
    ): ScoredMigrationCandidate {
        val anchorMatch = source.externalAnchors.isNotEmpty() &&
            candidate.externalAnchors.any { it in source.externalAnchors }

        val srcTitle = normalizeText(source.title)
        val candTitle = normalizeText(candidate.title)
        val titleSim = when {
            srcTitle.isEmpty() || candTitle.isEmpty() -> 0.0
            srcTitle == candTitle -> 1.0
            else -> maxOf(tokenJaccard(srcTitle, candTitle), levenshteinRatio(srcTitle, candTitle))
        }

        val authorBonus = if (!source.author.isNullOrBlank() && !candidate.author.isNullOrBlank()) {
            val a1 = normalizeText(source.author)
            val a2 = normalizeText(candidate.author)
            if (a1.isNotEmpty() && a2.isNotEmpty() && (a1 == a2 || a1 in a2 || a2 in a1)) 0.12 else 0.0
        } else {
            0.0
        }

        val maxCandChapter = candidate.chapterNames
            .mapNotNull { ChapterNumberNormalizer.parse(it, mangaTitle = candidate.title).number }
            .maxOrNull()

        val chapterBonus = if (source.latestChapterNumber != null && maxCandChapter != null) {
            if (maxCandChapter >= source.latestChapterNumber) 0.08 else 0.02
        } else {
            0.0
        }

        val totalScore = if (anchorMatch) {
            (0.95 + (titleSim * 0.05)).coerceAtMost(1.0)
        } else {
            (titleSim * 0.80 + authorBonus + chapterBonus).coerceIn(0.0, 1.0)
        }

        val confidence = when {
            anchorMatch || totalScore >= 0.85 -> MigrationMatchConfidence.HIGH
            totalScore >= 0.62 -> MigrationMatchConfidence.MEDIUM
            totalScore >= 0.42 -> MigrationMatchConfidence.LOW
            else -> MigrationMatchConfidence.NO_MATCH
        }

        return ScoredMigrationCandidate(
            candidate = candidate,
            score = totalScore,
            confidence = confidence,
            matchedAnchor = anchorMatch,
            maxNormalizedChapter = maxCandChapter,
        )
    }

    internal fun normalizeText(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .lowercase()
            .replace(NON_ALNUM, " ")
            .trim()

    private fun tokenJaccard(a: String, b: String): Double {
        val setA = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val setB = b.split(' ').filter { it.isNotEmpty() }.toSet()
        if (setA.isEmpty() || setB.isEmpty()) return 0.0
        val inter = setA.intersect(setB).size.toDouble()
        val union = setA.union(setB).size.toDouble()
        return inter / union
    }

    private fun levenshteinRatio(a: String, b: String): Double {
        val maxLen = maxOf(a.length, b.length)
        if (maxLen == 0) return 1.0
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    curr[j - 1] + 1,
                    prev[j] + 1,
                    prev[j - 1] + cost,
                )
            }
            System.arraycopy(curr, 0, prev, 0, b.length + 1)
        }
        return 1.0 - (prev[b.length].toDouble() / maxLen.toDouble())
    }
}
