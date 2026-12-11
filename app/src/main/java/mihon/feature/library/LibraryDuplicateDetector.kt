package mihon.feature.library

import mihon.feature.discovery.ReadingTasteEngine

enum class DuplicateMatchReason {
    SHARED_TRACKER,
    EXACT_NORMALIZED_TITLE,
    SIMILAR_TITLE,
}

data class LibraryDuplicateCandidate(
    val mangaId: Long,
    val sourceId: Long,
    val sourceName: String,
    val title: String,
    val thumbnailUrl: String?,
    val url: String,
    val totalChapters: Int,
    val readChapters: Int,
    val maxReadChapter: Double,
    val categoryIds: List<Long>,
    val categoryNames: List<String>,
    val trackerAnchors: Set<String>,
    val trackerCount: Int,
)

data class LibraryDuplicateGroup(
    val groupKey: String,
    val reason: DuplicateMatchReason,
    val recommendedKeepId: Long,
    val items: List<LibraryDuplicateCandidate>,
)

/**
 * Pure deterministic Library duplicate detector.
 *
 * Groups visible library entries into connected components using:
 * 1. Shared tracker anchor (`trackerId:remoteId`) — catches cross-language titles (e.g. English vs Korean/Romaji).
 * 2. Exact normalized title match via [ReadingTasteEngine.normalizeTitleForDedup].
 * 3. High-similarity normalized title match (token Jaccard >= 0.85 or Levenshtein ratio >= 0.88 for titles >= 6 chars).
 */
object LibraryDuplicateDetector {

    private const val MIN_FUZZY_LENGTH = 6
    private const val JACCARD_THRESHOLD = 0.85
    private const val LEVENSHTEIN_THRESHOLD = 0.88

    fun detect(candidates: List<LibraryDuplicateCandidate>): List<LibraryDuplicateGroup> {
        if (candidates.size < 2) return emptyList()

        val n = candidates.size
        val parent = IntArray(n) { it }
        val groupReason = Array(n) { DuplicateMatchReason.SIMILAR_TITLE }

        fun find(x: Int): Int {
            var root = x
            while (parent[root] != root) {
                root = parent[root]
            }
            var curr = x
            while (parent[curr] != root) {
                val next = parent[curr]
                parent[curr] = root
                curr = next
            }
            return root
        }

        fun union(a: Int, b: Int, reason: DuplicateMatchReason) {
            val ra = find(a)
            val rb = find(b)
            val mergedReason = minOf(groupReason[ra], groupReason[rb], reason)
            if (ra != rb) {
                parent[rb] = ra
            }
            groupReason[ra] = mergedReason
        }

        // 1. Shared tracker anchor grouping (highest accuracy, cross-language safe)
        val byTrackerAnchor = HashMap<String, Int>()
        candidates.forEachIndexed { idx, candidate ->
            for (anchor in candidate.trackerAnchors) {
                if (anchor.isBlank()) continue
                val prev = byTrackerAnchor.putIfAbsent(anchor, idx)
                if (prev != null) {
                    union(prev, idx, DuplicateMatchReason.SHARED_TRACKER)
                }
            }
        }

        // 2. Exact normalized title grouping
        val normalizedTitles = candidates.map { ReadingTasteEngine.normalizeTitleForDedup(it.title) }
        val byNormTitle = HashMap<String, Int>()
        normalizedTitles.forEachIndexed { idx, norm ->
            if (norm.isNotEmpty()) {
                val prev = byNormTitle.putIfAbsent(norm, idx)
                if (prev != null) {
                    union(prev, idx, DuplicateMatchReason.EXACT_NORMALIZED_TITLE)
                }
            }
        }

        // 3. High-similarity fuzzy title grouping for distinct normalized titles
        val tokenSets = normalizedTitles.map { norm ->
            norm.split(' ').filter { it.isNotEmpty() }.toSet()
        }
        val uniqueIndices = byNormTitle.values.toList()
        for (i in 0 until uniqueIndices.size) {
            val idxA = uniqueIndices[i]
            val titleA = normalizedTitles[idxA]
            if (titleA.length < MIN_FUZZY_LENGTH) continue
            val tokensA = tokenSets[idxA]
            for (j in i + 1 until uniqueIndices.size) {
                val idxB = uniqueIndices[j]
                if (find(idxA) == find(idxB)) continue
                val titleB = normalizedTitles[idxB]
                if (titleB.length < MIN_FUZZY_LENGTH) continue
                if (hasConflictingTrailingNumber(titleA, titleB)) continue

                val maxLen = maxOf(titleA.length, titleB.length)
                val minLen = minOf(titleA.length, titleB.length)
                if (minLen.toDouble() / maxLen.toDouble() < 0.72) continue

                val jaccard = tokenJaccard(tokensA, tokenSets[idxB])
                val isSimilar = jaccard >= JACCARD_THRESHOLD ||
                    levenshteinRatio(titleA, titleB) >= LEVENSHTEIN_THRESHOLD
                if (isSimilar) {
                    union(idxA, idxB, DuplicateMatchReason.SIMILAR_TITLE)
                }
            }
        }

        // Collect components of size >= 2
        val buckets = LinkedHashMap<Int, MutableList<LibraryDuplicateCandidate>>()
        candidates.forEachIndexed { idx, candidate ->
            val root = find(idx)
            buckets.getOrPut(root) { mutableListOf() }.add(candidate)
        }

        return buckets.entries
            .filter { it.value.size >= 2 }
            .map { (root, members) ->
                val sortedMembers = members.sortedWith(
                    compareByDescending<LibraryDuplicateCandidate> { it.maxReadChapter }
                        .thenByDescending { it.readChapters }
                        .thenByDescending { it.totalChapters }
                        .thenByDescending { it.trackerCount }
                        .thenBy { it.mangaId },
                )
                val recommended = sortedMembers.first()
                LibraryDuplicateGroup(
                    groupKey = sortedMembers.map { it.mangaId }.sorted().joinToString("-"),
                    reason = groupReason[root],
                    recommendedKeepId = recommended.mangaId,
                    items = sortedMembers,
                )
            }
            .sortedWith(
                compareBy<LibraryDuplicateGroup> { it.reason.ordinal }
                    .thenByDescending { it.items.size }
                    .thenBy { it.items.first().title.lowercase() },
            )
    }

    /**
     * Prevents false-positive merging of distinct numbered sequels such as "Title 2" vs "Title 3"
     * or "Part 1" vs "Part 2".
     */
    internal fun hasConflictingTrailingNumber(a: String, b: String): Boolean {
        val lastA = a.substringAfterLast(' ')
        val lastB = b.substringAfterLast(' ')
        val numA = lastA.toIntOrNull()
        val numB = lastB.toIntOrNull()
        return numA != null && numB != null && numA != numB
    }

    private fun tokenJaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.intersect(b).size.toDouble()
        val union = a.union(b).size.toDouble()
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
