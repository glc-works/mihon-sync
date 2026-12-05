package mihon.feature.chapter

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.chapter.model.Chapter

@Serializable
data class ChapterDeduplicationConfig(
    val globalAutoDeduplicate: Boolean = false,
    val globalPreferredScanlators: List<String> = emptyList(),
    val perMangaAutoDeduplicate: Map<Long, Boolean> = emptyMap(),
    val perMangaPreferredScanlator: Map<Long, String> = emptyMap(),
)

/**
 * Stores global and per-manga preferred scanlator & chapter deduplication settings.
 */
@Inject
@SingleIn(AppScope::class)
class ChapterDeduplicationPreferences(
    preferenceStore: PreferenceStore,
    private val json: Json,
) {
    private val configPref = preferenceStore.getString(PREF_KEY, "")

    @Synchronized
    fun getConfig(): ChapterDeduplicationConfig {
        val raw = configPref.get()
        if (raw.isBlank()) return ChapterDeduplicationConfig()
        return runCatching { json.decodeFromString(ChapterDeduplicationConfig.serializer(), raw) }
            .getOrDefault(ChapterDeduplicationConfig())
    }

    @Synchronized
    fun setGlobalAutoDeduplicate(enabled: Boolean) {
        save(getConfig().copy(globalAutoDeduplicate = enabled))
    }

    @Synchronized
    fun setGlobalPreferredScanlators(scanlators: List<String>) {
        val cleaned = scanlators.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        save(getConfig().copy(globalPreferredScanlators = cleaned))
    }

    @Synchronized
    fun setMangaAutoDeduplicate(mangaId: Long, enabled: Boolean?) {
        val current = getConfig()
        val updated = current.perMangaAutoDeduplicate.toMutableMap()
        if (enabled == null) updated.remove(mangaId) else updated[mangaId] = enabled
        save(current.copy(perMangaAutoDeduplicate = updated))
    }

    @Synchronized
    fun setMangaPreferredScanlator(mangaId: Long, scanlator: String?) {
        val current = getConfig()
        val updated = current.perMangaPreferredScanlator.toMutableMap()
        val clean = scanlator?.trim().orEmpty()
        if (clean.isEmpty()) updated.remove(mangaId) else updated[mangaId] = clean
        save(current.copy(perMangaPreferredScanlator = updated))
    }

    fun isDeduplicationEnabledFor(mangaId: Long): Boolean {
        val cfg = getConfig()
        return cfg.perMangaAutoDeduplicate[mangaId] ?: cfg.globalAutoDeduplicate
    }

    fun preferredScanlatorsFor(mangaId: Long): List<String> {
        val cfg = getConfig()
        val mangaPref = cfg.perMangaPreferredScanlator[mangaId]
        return buildList {
            if (!mangaPref.isNullOrBlank()) add(mangaPref)
            cfg.globalPreferredScanlators.forEach { if (it !in this) add(it) }
        }
    }

    private fun save(config: ChapterDeduplicationConfig) {
        configPref.set(json.encodeToString(ChapterDeduplicationConfig.serializer(), config))
    }

    companion object {
        private const val PREF_KEY = "fork_chapter_deduplication_config_v1"
    }
}

/**
 * Collapses duplicate chapter uploads across multiple scanlator groups using [ChapterNumberNormalizer].
 *
 * When enabled:
 * - Chapters sharing the same canonical `(volume, number, isExtra, kind)` key collapse to a single winner.
 * - Preferred scanlators (per-manga first, then global priority order) win whenever available.
 * - If a chapter is only uploaded by a non-preferred group, it is preserved (graceful fallback).
 * - Unnumbered extras (`dedupKey() == null`) are never collapsed together.
 */
object ScanlatorChapterDeduplicator {

    fun deduplicate(
        chapters: List<Chapter>,
        mangaTitle: String? = null,
        preferredScanlators: List<String> = emptyList(),
        enabled: Boolean = true,
    ): List<Chapter> {
        if (!enabled || chapters.size <= 1) return chapters

        val normalizedPrefs = preferredScanlators
            .map { normalizeScanlator(it) }
            .filter { it.isNotEmpty() }

        val winnersByKey = linkedMapOf<String, Chapter>()
        val passthrough = mutableListOf<Pair<Int, Chapter>>()
        val keyOrder = linkedMapOf<String, Int>()

        chapters.forEachIndexed { index, chapter ->
            val parsed = ChapterNumberNormalizer.parse(
                chapterName = chapter.name,
                sourceChapterNumber = chapter.chapterNumber,
                mangaTitle = mangaTitle,
            )
            val key = parsed.dedupKey()
            if (key == null) {
                passthrough += index to chapter
                return@forEachIndexed
            }

            val existing = winnersByKey[key]
            if (existing == null) {
                winnersByKey[key] = chapter
                keyOrder[key] = index
            } else if (scoreCandidate(chapter, normalizedPrefs) > scoreCandidate(existing, normalizedPrefs)) {
                winnersByKey[key] = chapter
            }
        }

        val combined = mutableListOf<Pair<Int, Chapter>>()
        for ((key, chapter) in winnersByKey) {
            combined += (keyOrder[key] ?: Int.MAX_VALUE) to chapter
        }
        combined += passthrough
        return combined.sortedBy { it.first }.map { it.second }
    }

    private fun scoreCandidate(chapter: Chapter, preferredScanlators: List<String>): Long {
        val scanlator = normalizeScanlator(chapter.scanlator.orEmpty())
        val prefIndex = if (scanlator.isEmpty()) -1 else preferredScanlators.indexOf(scanlator)
        val prefScore = if (prefIndex >= 0) {
            (preferredScanlators.size - prefIndex).toLong() * 1_000_000L
        } else {
            0L
        }
        val readBonus = if (chapter.read) 100_000L else 0L
        val bookmarkBonus = if (chapter.bookmark) 50_000L else 0L
        val progressBonus = if (chapter.lastPageRead > 0) 10_000L else 0L
        val hasScanlatorBonus = if (scanlator.isNotEmpty()) 1_000L else 0L
        val uploadOrderTiebreak = ((chapter.dateUpload?.toEpochMilliseconds() ?: 0L) / 1_000L).coerceIn(0L, 999L)
        return prefScore + readBonus + bookmarkBonus + progressBonus + hasScanlatorBonus + uploadOrderTiebreak
    }

    private fun normalizeScanlator(raw: String): String =
        raw.trim().lowercase().replace(Regex("""\s+"""), " ")
}
