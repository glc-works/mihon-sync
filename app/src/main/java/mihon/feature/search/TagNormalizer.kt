package mihon.feature.search

import java.text.Normalizer

data class CanonicalTagRef(
    val id: String,
    val displayName: String,
)

/**
 * Normalizes raw extension/library genre labels into canonical tag IDs across English, Indonesian,
 * and common JP/KR romaji synonyms without over-merging distinct niches (e.g. Isekai vs Fantasy).
 */
object TagNormalizer {

    private val TRAILING_COUNT_REGEX = Regex("""\s*[\(\[]\s*\d[\d.,kKmM+]*\s*[\)\]]\s*$""")
    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")

    // True synonyms only — distinct niches (isekai, murim, wuxia, xianxia, manhwa, manhua, manga) stay separate.
    private val CANONICAL_DEFINITIONS: List<Pair<CanonicalTagRef, List<String>>> = listOf(
        CanonicalTagRef("action", "Action") to listOf("action", "aksi", "laga"),
        CanonicalTagRef("adventure", "Adventure") to listOf("adventure", "petualangan", "petualang"),
        CanonicalTagRef("comedy", "Comedy") to listOf("comedy", "komedi", "humor", "lucu"),
        CanonicalTagRef("drama", "Drama") to listOf("drama"),
        CanonicalTagRef("fantasy", "Fantasy") to listOf("fantasy", "fantasi"),
        CanonicalTagRef("romance", "Romance") to listOf("romance", "romansa", "romantis", "percintaan"),
        CanonicalTagRef("sci-fi", "Sci-Fi") to listOf("sci-fi", "scifi", "science-fiction", "fiksi-ilmiah"),
        CanonicalTagRef("slice-of-life", "Slice of Life") to listOf(
            "slice-of-life",
            "kehidupan-sehari-hari",
            "sehari-hari",
        ),
        CanonicalTagRef("horror", "Horror") to listOf("horror", "horor"),
        CanonicalTagRef("mystery", "Mystery") to listOf("mystery", "misteri"),
        CanonicalTagRef("psychological", "Psychological") to listOf("psychological", "psikologis", "psikologi"),
        CanonicalTagRef("supernatural", "Supernatural") to listOf("supernatural", "supranatural"),
        CanonicalTagRef("thriller", "Thriller") to listOf("thriller", "tegang"),
        CanonicalTagRef("suspense", "Suspense") to listOf("suspense"),
        CanonicalTagRef("tragedy", "Tragedy") to listOf("tragedy", "tragedi"),
        CanonicalTagRef("historical", "Historical") to listOf("historical", "history", "sejarah"),
        CanonicalTagRef("martial-arts", "Martial Arts") to listOf("martial-arts", "bela-diri", "silat"),
        CanonicalTagRef("school-life", "School Life") to listOf(
            "school-life",
            "school",
            "sekolah",
            "kehidupan-sekolah",
        ),
        CanonicalTagRef("sports", "Sports") to listOf("sports", "sport", "olahraga"),
        CanonicalTagRef("shounen", "Shounen") to listOf("shounen", "shonen"),
        CanonicalTagRef("shoujo", "Shoujo") to listOf("shoujo", "shojo"),
        CanonicalTagRef("seinen", "Seinen") to listOf("seinen"),
        CanonicalTagRef("josei", "Josei") to listOf("josei"),
        CanonicalTagRef("isekai", "Isekai") to listOf("isekai", "dunia-lain"),
        CanonicalTagRef("reincarnation", "Reincarnation") to listOf("reincarnation", "reinkarnasi"),
        CanonicalTagRef("time-travel", "Time Travel") to listOf("time-travel", "perjalanan-waktu"),
        CanonicalTagRef("magic", "Magic") to listOf("magic", "sihir"),
        CanonicalTagRef("demons", "Demons") to listOf("demons", "demon", "iblis"),
        CanonicalTagRef("vampire", "Vampire") to listOf("vampire", "vampires", "vampir"),
        CanonicalTagRef("mecha", "Mecha") to listOf("mecha", "meka", "robot"),
        CanonicalTagRef("harem", "Harem") to listOf("harem"),
        CanonicalTagRef("reverse-harem", "Reverse Harem") to listOf("reverse-harem"),
        CanonicalTagRef("ecchi", "Ecchi") to listOf("ecchi"),
        CanonicalTagRef("boys-love", "Boys' Love") to listOf("boys-love", "boy-s-love", "yaoi", "shounen-ai", "bl"),
        CanonicalTagRef("girls-love", "Girls' Love") to listOf("girls-love", "girl-s-love", "yuri", "shoujo-ai", "gl"),
        CanonicalTagRef("crime", "Crime") to listOf("crime", "kriminal", "kejahatan"),
        CanonicalTagRef("military", "Military") to listOf("military", "militer"),
        CanonicalTagRef("medical", "Medical") to listOf("medical", "medis", "kedokteran"),
        CanonicalTagRef("cooking", "Cooking") to listOf("cooking", "food", "memasak", "kuliner"),
        CanonicalTagRef("music", "Music") to listOf("music", "musik"),
        CanonicalTagRef("video-games", "Video Games") to listOf("video-games", "game", "games", "gaming"),
        CanonicalTagRef("post-apocalyptic", "Post-Apocalyptic") to listOf("post-apocalyptic", "apocalypse", "kiamat"),
        CanonicalTagRef("survival", "Survival") to listOf("survival", "bertahan-hidup"),
        CanonicalTagRef("monsters", "Monsters") to listOf("monsters", "monster"),
        CanonicalTagRef("oneshot", "Oneshot") to listOf("oneshot", "one-shot"),
        CanonicalTagRef("manhwa", "Manhwa") to listOf("manhwa"),
        CanonicalTagRef("manhua", "Manhua") to listOf("manhua"),
        CanonicalTagRef("webtoon", "Webtoon") to listOf("webtoon", "long-strip", "web-comic", "webcomic"),
        CanonicalTagRef("murim", "Murim") to listOf("murim"),
        CanonicalTagRef("wuxia", "Wuxia") to listOf("wuxia"),
        CanonicalTagRef("xianxia", "Xianxia") to listOf("xianxia"),
    )

    private val synonymToRef: Map<String, CanonicalTagRef> = buildMap {
        for ((ref, aliases) in CANONICAL_DEFINITIONS) {
            put(ref.id, ref)
            for (alias in aliases) {
                put(normalizeKey(alias), ref)
            }
        }
    }

    private val knownDisplayNames: Map<String, String> =
        CANONICAL_DEFINITIONS.associate { (ref, _) -> ref.id to ref.displayName }

    private val knownSynonymsById: Map<String, Set<String>> =
        CANONICAL_DEFINITIONS.associate { (ref, aliases) ->
            ref.id to buildSet {
                add(ref.id)
                add(ref.displayName.lowercase())
                aliases.forEach { alias ->
                    add(alias.lowercase())
                    add(alias.replace('-', ' ').lowercase())
                }
            }
        }

    fun knownSynonymsFor(canonicalId: String): Set<String> =
        knownSynonymsById[canonicalId].orEmpty()

    fun normalizeKey(raw: String): String {
        val cleaned = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .replace(TRAILING_COUNT_REGEX, "")
            .trim()
            .lowercase()
            .replace("&", " and ")
            .replace("'", "")
            .replace("’", "")
        return NON_ALNUM_REGEX.replace(cleaned, "-").trim('-')
    }

    fun canonicalize(raw: String): CanonicalTagRef? {
        val key = normalizeKey(raw)
        if (key.isEmpty()) return null
        synonymToRef[key]?.let { return it }
        return CanonicalTagRef(
            id = key,
            displayName = cleanDisplayLabel(raw),
        )
    }

    fun displayNameFor(canonicalId: String, observedLabels: Collection<String>): String {
        knownDisplayNames[canonicalId]?.let { return it }
        return observedLabels
            .map(::cleanDisplayLabel)
            .filter { it.isNotBlank() }
            .maxByOrNull { label ->
                // Prefer mixed-case labels over all-lowercase / all-uppercase labels.
                val hasUpper = label.any { it.isUpperCase() }
                val hasLower = label.any { it.isLowerCase() }
                (if (hasUpper && hasLower) 100 else 0) - label.length
            }
            ?: canonicalId.split('-').joinToString(" ") { part ->
                part.replaceFirstChar { it.uppercase() }
            }
    }

    /**
     * Formats a canonical tag and its locally observed aliases into a valid [mihon.domain.library.model.search.QueryNode]
     * genre expression (e.g. `genre:"Sci-Fi"` or `(genre:"Sci-Fi" OR genre:"Science Fiction")`).
     */
    fun toLibraryQueryExpression(
        observedAliases: Collection<String>,
        exclude: Boolean = false,
    ): String {
        val unique = observedAliases
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
        if (unique.isEmpty()) return ""
        val terms = unique.map { alias ->
            val escaped = alias.replace("\"", "")
            if (escaped.any { it.isWhitespace() || it == ',' || it == '(' || it == ')' }) {
                "genre:\"$escaped\""
            } else {
                "genre:$escaped"
            }
        }
        val prefix = if (exclude) "-" else ""
        return if (terms.size == 1) {
            "$prefix${terms.first()}"
        } else {
            "$prefix(${terms.joinToString(" OR ")})"
        }
    }

    private fun cleanDisplayLabel(raw: String): String {
        val stripped = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .replace(TRAILING_COUNT_REGEX, "")
            .trim()
        if (stripped.isEmpty()) return ""
        return if (stripped == stripped.lowercase()) {
            stripped.split(' ').joinToString(" ") { word ->
                word.replaceFirstChar { it.uppercase() }
            }
        } else {
            stripped
        }
    }
}
