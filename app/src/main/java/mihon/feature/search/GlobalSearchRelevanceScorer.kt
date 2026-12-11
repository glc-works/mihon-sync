package mihon.feature.search

import mihon.feature.discovery.ReadingTasteEngine

/**
 * Deterministic relevance scorer for ranking Global Search source rows so the source with the
 * closest title match to the user's query rises to the top instead of arbitrary completion order.
 */
object GlobalSearchRelevanceScorer {

    fun scoreSourceResult(query: String?, titles: List<String>): Double {
        val normQuery = ReadingTasteEngine.normalizeTitleForDedup(query.orEmpty())
        if (normQuery.isEmpty() || titles.isEmpty()) return 0.0
        val queryTokens = normQuery.split(' ').filter { it.isNotEmpty() }.toSet()
        return titles.maxOfOrNull { title -> scoreTitle(normQuery, queryTokens, title) } ?: 0.0
    }

    internal fun scoreTitle(
        normQuery: String,
        queryTokens: Set<String>,
        rawTitle: String,
    ): Double {
        val normTitle = ReadingTasteEngine.normalizeTitleForDedup(rawTitle)
        if (normTitle.isEmpty()) return 0.0
        if (normTitle == normQuery) return 1.0
        if (normTitle.startsWith(normQuery)) {
            val lengthRatio = normQuery.length.toDouble() / normTitle.length.toDouble()
            return 0.88 + (0.10 * lengthRatio)
        }
        if (normQuery in normTitle) {
            val lengthRatio = normQuery.length.toDouble() / normTitle.length.toDouble()
            return 0.78 + (0.09 * lengthRatio)
        }
        val titleTokens = normTitle.split(' ').filter { it.isNotEmpty() }.toSet()
        val tokenOverlap = if (queryTokens.isNotEmpty() && titleTokens.isNotEmpty()) {
            val inter = queryTokens.intersect(titleTokens).size.toDouble()
            val coverage = inter / queryTokens.size.toDouble()
            val jaccard = inter / queryTokens.union(titleTokens).size.toDouble()
            (coverage * 0.55) + (jaccard * 0.22)
        } else {
            0.0
        }
        val editRatio = levenshteinRatio(normQuery, normTitle) * 0.72
        return maxOf(tokenOverlap, editRatio).coerceIn(0.0, 0.77)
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
