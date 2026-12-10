package mihon.feature.reader

/**
 * Pure aspect-ratio and metadata heuristics for automatic webtoon (Long Strip) detection.
 */
object WebtoonDetector {

    private const val TALL_PAGE_RATIO = 2.15f
    private const val EXTREME_STRIP_RATIO = 2.8f

    private val WEBTOON_GENRE_HINTS = setOf(
        "webtoon",
        "long strip",
        "long-strip",
        "web comic",
        "webcomic",
        "vertical",
    )

    fun isWebtoonPageDimensions(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        return (height.toFloat() / width.toFloat()) >= TALL_PAGE_RATIO
    }

    /**
     * Returns true when sampled page dimensions indicate a vertical webtoon strip:
     * - Either at least 2 sampled pages have aspect ratio >= 2.15, OR
     * - Any sampled page has an unmistakably tall strip ratio >= 2.8.
     */
    fun shouldAutoSwitchToWebtoon(sampledDimensions: List<Pair<Int, Int>>): Boolean {
        if (sampledDimensions.isEmpty()) return false
        var tallCount = 0
        for ((width, height) in sampledDimensions) {
            if (width <= 0 || height <= 0) continue
            val ratio = height.toFloat() / width.toFloat()
            if (ratio >= EXTREME_STRIP_RATIO) return true
            if (ratio >= TALL_PAGE_RATIO) {
                tallCount++
                if (tallCount >= 2) return true
            }
        }
        return false
    }

    fun hasWebtoonMetadataHint(genres: List<String>?): Boolean {
        if (genres.isNullOrEmpty()) return false
        return genres.any { raw ->
            val normalized = raw.trim().lowercase()
            normalized in WEBTOON_GENRE_HINTS
        }
    }
}
