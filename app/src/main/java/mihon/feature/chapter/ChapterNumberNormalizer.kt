package mihon.feature.chapter

import java.text.Normalizer

enum class ChapterKind {
    PROLOGUE,
    MAIN,
    EXTRA,
    OMAKE,
    SPECIAL,
    AFTERWORD,
    UNKNOWN,
}

/**
 * Canonical parsed chapter representation matching `msync-canon::ChapterNumberNormalizer`.
 *
 * Keeps `Extra`, `Omake`, `Prologue`, `Special`, and `Afterword` distinct from `Chapter 0.0` so
 * sort order and read-state carryover across sources never collide.
 */
data class NormalizedChapterNumber(
    val volume: Int?,
    val number: Double?,
    val isExtra: Boolean,
    val kind: ChapterKind,
) : Comparable<NormalizedChapterNumber> {

    /**
     * Canonical deduplication key for grouping duplicate scanlator uploads of the same chapter.
     * Unnumbered extras return `null` so distinct unnumbered extras are never merged together.
     */
    fun dedupKey(): String? {
        if (number == null && kind != ChapterKind.PROLOGUE) return null
        val volPart = volume?.toString() ?: "_"
        val numPart = number?.let { "%.3f".format(java.util.Locale.ROOT, it).trimEnd('0').trimEnd('.') } ?: "none"
        return "$volPart|$numPart|${if (isExtra) "extra" else "main"}|${kind.name}"
    }

    override fun compareTo(other: NormalizedChapterNumber): Int {
        // Prologue sorts before Chapter 0/1; unnumbered Afterword/Extras sort after numbered chapters.
        val thisBucket = sortBucket()
        val otherBucket = other.sortBucket()
        if (thisBucket != otherBucket) return thisBucket.compareTo(otherBucket)

        val thisNum = number
        val otherNum = other.number
        if (thisNum != null && otherNum != null && thisNum != otherNum) {
            return thisNum.compareTo(otherNum)
        }
        if (isExtra != other.isExtra) {
            // Main chapter 12 comes before 12 Extra
            return if (isExtra) 1 else -1
        }
        val thisVol = volume ?: Int.MIN_VALUE
        val otherVol = other.volume ?: Int.MIN_VALUE
        if (thisVol != otherVol) return thisVol.compareTo(otherVol)
        return kind.ordinal.compareTo(other.kind.ordinal)
    }

    private fun sortBucket(): Int = when {
        kind == ChapterKind.PROLOGUE && number == null -> 0
        number != null -> 1
        kind == ChapterKind.AFTERWORD -> 3
        else -> 2
    }
}

object ChapterNumberNormalizer {

    private val VOLUME_REGEX = Regex(
        """(?i)\b(?:vol(?:ume)?|season|jilid|tankobon|s)\.?\s*([0-9]+)\b""",
    )
    private val EXPLICIT_CHAPTER_REGEX = Regex(
        """(?i)\b(?:ch(?:ap(?:ter)?)?|ep(?:isode)?|bab|bagian|episode|act|stage|round|case|file|mission|lesson|part|turn|no|#)\.?\s*([0-9]+(?:[.,][0-9]+)?)(?:\s*[-.]?\s*([a-i])(?:\b|$))?""",
    )
    private val BARE_NUMBER_REGEX = Regex(
        """(?<![a-z0-9])([0-9]+(?:[.,][0-9]+)?)(?:\s*[-.]?\s*([a-i])(?:\b|$))?(?![0-9])""",
    )
    private val PART_SUFFIX_REGEX = Regex(
        """(?i)\b(?:part|pt|bagian)\.?\s*([0-9]+|i{1,3}|iv|v)\b""",
    )
    private val VERSION_TAG_REGEX = Regex("""(?i)\b(?:v|ver|version)\.?\s*[0-9]+\b""")

    private val PROLOGUE_REGEX = Regex("""(?i)\b(?:prologue|prolog|one[\s-]?shot|pilot)\b""")
    private val OMAKE_REGEX = Regex("""(?i)\b(?:omake)\b""")
    private val AFTERWORD_REGEX = Regex("""(?i)\b(?:afterword|epilogue|epilog|postscript)\b""")
    private val SPECIAL_REGEX = Regex("""(?i)\b(?:special|spesial|side[\s-]?story|interlude|intermission)\b""")
    private val EXTRA_REGEX = Regex("""(?i)\b(?:extra|bonus|tambahan|ex\b)""")

    private val ROMAN_MAP = mapOf("i" to 1, "ii" to 2, "iii" to 3, "iv" to 4, "v" to 5)

    fun parse(
        chapterName: String,
        sourceChapterNumber: Double? = null,
        mangaTitle: String? = null,
    ): NormalizedChapterNumber {
        val normalized = Normalizer.normalize(chapterName, Normalizer.Form.NFKC).trim()
        val trimmedTitle = mangaTitle?.trim().orEmpty()
        val cleaned = if (trimmedTitle.length >= 2) {
            val titleBoundary = Regex(
                """(?i)(?:^|(?<=[\s:\-–—/|]))${Regex.escape(trimmedTitle)}(?=$|[\s:\-–—/|])""",
            )
            titleBoundary.replace(normalized, " ").trim()
        } else {
            normalized
        }

        val kind = detectKind(cleaned)
        val isExtra = kind in setOf(
            ChapterKind.EXTRA,
            ChapterKind.OMAKE,
            ChapterKind.SPECIAL,
            ChapterKind.AFTERWORD,
        )

        val volumeMatch = VOLUME_REGEX.find(cleaned)
        val volume = volumeMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        val withoutVolume = if (volumeMatch != null) {
            cleaned.removeRange(volumeMatch.range)
        } else {
            cleaned
        }
        val withoutVersion = VERSION_TAG_REGEX.replace(withoutVolume, " ")

        val parsedFromName = extractNumber(withoutVersion)

        // Never coerce unnumbered Extra/Omake/Prologue/Afterword onto 0.0 when source gave -1.0 or 0.0.
        val resolvedNumber: Double? = when {
            parsedFromName != null -> parsedFromName
            sourceChapterNumber != null && sourceChapterNumber >= 0.0 -> {
                if (sourceChapterNumber == 0.0 && (isExtra || kind == ChapterKind.PROLOGUE)) {
                    null
                } else {
                    sourceChapterNumber
                }
            }
            else -> null
        }

        return NormalizedChapterNumber(
            volume = volume,
            number = resolvedNumber,
            isExtra = isExtra,
            kind = if (kind == ChapterKind.UNKNOWN && resolvedNumber != null) ChapterKind.MAIN else kind,
        )
    }

    private fun detectKind(text: String): ChapterKind = when {
        OMAKE_REGEX.containsMatchIn(text) -> ChapterKind.OMAKE
        AFTERWORD_REGEX.containsMatchIn(text) -> ChapterKind.AFTERWORD
        SPECIAL_REGEX.containsMatchIn(text) -> ChapterKind.SPECIAL
        EXTRA_REGEX.containsMatchIn(text) -> ChapterKind.EXTRA
        PROLOGUE_REGEX.containsMatchIn(text) -> ChapterKind.PROLOGUE
        else -> ChapterKind.UNKNOWN
    }

    private fun extractNumber(text: String): Double? {
        val match = EXPLICIT_CHAPTER_REGEX.find(text) ?: BARE_NUMBER_REGEX.find(text) ?: return null
        val numRaw = match.groupValues[1].replace(',', '.')
        val base = numRaw.toDoubleOrNull() ?: return null
        val letter = match.groupValues.getOrNull(2)?.lowercase()?.singleOrNull()
        if (letter != null && '.' !in numRaw && letter in 'a'..'i') {
            return base + ((letter - 'a' + 1) / 10.0)
        }
        // Check trailing Part / Bagian sub-chapter marker if whole number
        if ('.' !in numRaw) {
            val tail = text.substring(match.range.last + 1)
            val partMatch = PART_SUFFIX_REGEX.find(tail)
            val partRaw = partMatch?.groupValues?.getOrNull(1)?.lowercase()
            val partVal = partRaw?.toIntOrNull() ?: partRaw?.let { ROMAN_MAP[it] }
            if (partVal != null && partVal in 1..9) {
                return base + (partVal / 10.0)
            }
        }
        return base
    }
}
