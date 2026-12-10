package mihon.feature.discovery

import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.source.model.SManga
import mihon.feature.search.TagNormalizer
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

data class TasteMangaInput(
    val mangaId: Long,
    val title: String,
    val sourceId: Long,
    val sourceName: String,
    val status: Long,
    val rawGenres: List<String>,
    val readCount: Long,
    val totalChapters: Long,
    val unreadCount: Long,
    val hasStarted: Boolean,
    val score10: Double? = null,
    val isNsfw: Boolean = false,
)

data class TasteHistoryEvent(
    val mangaId: Long,
    val readAtEpochMs: Long,
    val readDurationMs: Long,
)

@Immutable
data class GenreAffinity(
    val canonicalId: String,
    val displayName: String,
    val titleCount: Int,
    val readChapters: Int,
    val weight: Double,
    val shareFraction: Float,
    val aniListGenre: String?,
)

@Immutable
data class DailyActivityBucket(
    val dateIso: String,
    val dayLabel: String,
    val chaptersRead: Int,
    val readDurationMs: Long,
)

@Immutable
data class ReadingActivityStats(
    val dailyBuckets: List<DailyActivityBucket> = emptyList(),
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
    val activeDaysLast30: Int = 0,
    val chaptersLast14Days: Int = 0,
    val avgChaptersPerActiveDay: Double = 0.0,
    val peakHourOfDay: Int? = null,
)

enum class LibraryStatusKind {
    READING,
    COMPLETED,
    CAUGHT_UP,
    UNREAD,
}

@Immutable
data class StatusSlice(
    val kind: LibraryStatusKind,
    val count: Int,
    val shareFraction: Float,
)

@Immutable
data class SourceSlice(
    val sourceId: Long,
    val sourceName: String,
    val titleCount: Int,
    val readChapters: Int,
    val shareFraction: Float,
)

@Immutable
data class ScoreBucket(
    val score: Int,
    val count: Int,
    val shareFraction: Float,
)

@Immutable
data class SeedTitle(
    val mangaId: Long,
    val title: String,
    val readCount: Long,
    val score10: Double?,
    val weight: Double,
)

@Immutable
data class ReadingInsights(
    val topGenres: List<GenreAffinity> = emptyList(),
    val topAniListGenres: List<String> = emptyList(),
    val personaTags: List<String> = emptyList(),
    val activity: ReadingActivityStats = ReadingActivityStats(),
    val statusBreakdown: List<StatusSlice> = emptyList(),
    val topSources: List<SourceSlice> = emptyList(),
    val scoreDistribution: List<ScoreBucket> = emptyList(),
    val seedTitles: List<SeedTitle> = emptyList(),
    val totalUniqueGenres: Int = 0,
) {
    val hasTasteSignals: Boolean
        get() = topGenres.isNotEmpty() || seedTitles.isNotEmpty()
}

/**
 * Pure on-device analytics & reading taste engine.
 * Computes genre affinity, reading streaks, 14-day activity, library composition, top sources,
 * score histogram, and SFW recommendation seed titles without touching database schemas or network.
 */
object ReadingTasteEngine {

    private const val DAYS_WINDOW_CHART = 14
    private const val DAYS_WINDOW_RECENT = 30
    private const val MILLIS_PER_DAY = 86_400_000L
    private const val MILLIS_PER_HOUR = 3_600_000.0
    private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}]+""")
    private val DAY_LABEL_FORMATTER = DateTimeFormatter.ofPattern("d/M", Locale.ENGLISH)

    /**
     * Strict SFW AniList GraphQL official genres mapped from [TagNormalizer] canonical IDs.
     * Deliberately excludes Ecchi/Hentai so public discovery queries remain SFW-safe.
     */
    private val CANONICAL_TO_ANILIST_GENRE: Map<String, String> = mapOf(
        "action" to "Action",
        "adventure" to "Adventure",
        "comedy" to "Comedy",
        "drama" to "Drama",
        "fantasy" to "Fantasy",
        "horror" to "Horror",
        "mecha" to "Mecha",
        "music" to "Music",
        "mystery" to "Mystery",
        "psychological" to "Psychological",
        "romance" to "Romance",
        "sci-fi" to "Sci-Fi",
        "slice-of-life" to "Slice of Life",
        "sports" to "Sports",
        "supernatural" to "Supernatural",
        "thriller" to "Thriller",
        "suspense" to "Thriller",
    )

    fun toAniListGenre(canonicalId: String): String? = CANONICAL_TO_ANILIST_GENRE[canonicalId]

    fun normalizeTitleForDedup(title: String): String {
        val normalized = Normalizer.normalize(title, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
        return NON_ALNUM_REGEX.replace(normalized, " ").trim()
    }

    fun analyze(
        entries: List<TasteMangaInput>,
        historyEvents: List<TasteHistoryEvent>,
        allowNsfwSeeds: Boolean = false,
        nowEpochMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ReadingInsights {
        val distinctEntries = entries.distinctBy { it.mangaId }
        val durationByManga = HashMap<Long, Long>()
        val lastReadByManga = HashMap<Long, Long>()
        for (event in historyEvents) {
            if (event.readDurationMs > 0L) {
                durationByManga[event.mangaId] = (durationByManga[event.mangaId] ?: 0L) + event.readDurationMs
            }
            if (event.readAtEpochMs > 0L) {
                val prev = lastReadByManga[event.mangaId] ?: 0L
                if (event.readAtEpochMs > prev) {
                    lastReadByManga[event.mangaId] = event.readAtEpochMs
                }
            }
        }

        val recentCutoffMs = nowEpochMs - DAYS_WINDOW_RECENT * MILLIS_PER_DAY

        // 1. Weighted Genre Affinity
        data class GenreAccumulator(
            val canonicalId: String,
            var displayName: String,
            var titleCount: Int = 0,
            var readChapters: Int = 0,
            var weight: Double = 0.0,
        )

        val genreAcc = LinkedHashMap<String, GenreAccumulator>()
        val sfwGenreWeights = LinkedHashMap<String, Double>()

        for (entry in distinctEntries) {
            val mangaWeight = computeMangaWeight(
                entry = entry,
                readDurationMs = durationByManga[entry.mangaId] ?: 0L,
                lastReadAtMs = lastReadByManga[entry.mangaId] ?: 0L,
                recentCutoffMs = recentCutoffMs,
            )
            val canonicalTags = entry.rawGenres
                .mapNotNull { TagNormalizer.canonicalize(it) }
                .distinctBy { it.id }

            for (tag in canonicalTags) {
                val acc = genreAcc.getOrPut(tag.id) {
                    GenreAccumulator(canonicalId = tag.id, displayName = tag.displayName)
                }
                acc.titleCount += 1
                acc.readChapters += entry.readCount.toInt().coerceAtLeast(0)
                acc.weight += mangaWeight

                val aniListGenre = toAniListGenre(tag.id)
                if (aniListGenre != null && (allowNsfwSeeds || !entry.isNsfw)) {
                    sfwGenreWeights[aniListGenre] = (sfwGenreWeights[aniListGenre] ?: 0.0) + mangaWeight
                }
            }
        }

        val sortedGenres = genreAcc.values
            .sortedWith(compareByDescending<GenreAccumulator> { it.weight }.thenByDescending { it.titleCount })
        val top12 = sortedGenres.take(12)
        val totalTopWeight = top12.sumOf { it.weight }.coerceAtLeast(1e-9)
        val topGenres = top12.map { acc ->
            GenreAffinity(
                canonicalId = acc.canonicalId,
                displayName = acc.displayName,
                titleCount = acc.titleCount,
                readChapters = acc.readChapters,
                weight = acc.weight,
                shareFraction = (acc.weight / totalTopWeight).toFloat().coerceIn(0f, 1f),
                aniListGenre = toAniListGenre(acc.canonicalId),
            )
        }

        val topAniListGenres = sfwGenreWeights.entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(5)

        val personaTags = topGenres.take(3).map { it.displayName }

        // 2. Reading Activity & Streaks
        val activity = computeReadingActivity(
            historyEvents = historyEvents,
            nowEpochMs = nowEpochMs,
            zoneId = zoneId,
        )

        // 3. Library Status Breakdown
        val statusBreakdown = computeStatusBreakdown(distinctEntries)

        // 4. Top Sources
        val topSources = computeTopSources(distinctEntries)

        // 5. Tracker Score Distribution (1..10)
        val scoreDistribution = computeScoreDistribution(distinctEntries)

        // 6. Seed Titles for "Because you read [X]" (strictly SFW unless explicitly allowed)
        val seedTitles = distinctEntries
            .asSequence()
            .filter { allowNsfwSeeds || !it.isNsfw }
            .filter { it.title.trim().length >= 2 }
            .filter { it.readCount > 0L || (it.score10 != null && it.score10 >= 6.0) }
            .map { entry ->
                val weight = computeMangaWeight(
                    entry = entry,
                    readDurationMs = durationByManga[entry.mangaId] ?: 0L,
                    lastReadAtMs = lastReadByManga[entry.mangaId] ?: 0L,
                    recentCutoffMs = recentCutoffMs,
                )
                SeedTitle(
                    mangaId = entry.mangaId,
                    title = entry.title.trim(),
                    readCount = entry.readCount,
                    score10 = entry.score10,
                    weight = weight,
                )
            }
            .sortedByDescending { it.weight }
            .distinctBy { normalizeTitleForDedup(it.title) }
            .take(4)
            .toList()

        return ReadingInsights(
            topGenres = topGenres,
            topAniListGenres = topAniListGenres,
            personaTags = personaTags,
            activity = activity,
            statusBreakdown = statusBreakdown,
            topSources = topSources,
            scoreDistribution = scoreDistribution,
            seedTitles = seedTitles,
            totalUniqueGenres = genreAcc.size,
        )
    }

    private fun computeMangaWeight(
        entry: TasteMangaInput,
        readDurationMs: Long,
        lastReadAtMs: Long,
        recentCutoffMs: Long,
    ): Double {
        val basePresence = 1.0
        val readBonus = min(entry.readCount.coerceAtLeast(0L).toDouble(), 150.0) * 0.12
        val durationHours = min(readDurationMs.coerceAtLeast(0L) / MILLIS_PER_HOUR, 20.0)
        val durationBonus = durationHours * 0.25
        val recencyBonus = if (lastReadAtMs >= recentCutoffMs && lastReadAtMs > 0L) 1.2 else 0.0
        val raw = basePresence + readBonus + durationBonus + recencyBonus
        val scoreMultiplier = entry.score10
            ?.takeIf { it > 0.0 && !it.isNaN() }
            ?.let { 0.5 + (it.coerceIn(0.0, 10.0) / 10.0) }
            ?: 1.0
        return raw * scoreMultiplier
    }

    private fun computeReadingActivity(
        historyEvents: List<TasteHistoryEvent>,
        nowEpochMs: Long,
        zoneId: ZoneId,
    ): ReadingActivityStats {
        val today = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId).toLocalDate()
        val validEvents = historyEvents.filter { it.readAtEpochMs > 0L }

        val countsByDate = HashMap<LocalDate, Int>()
        val durationByDate = HashMap<LocalDate, Long>()
        val hourCounts = IntArray(24)

        for (event in validEvents) {
            val zdt = Instant.ofEpochMilli(event.readAtEpochMs).atZone(zoneId)
            val date = zdt.toLocalDate()
            countsByDate[date] = (countsByDate[date] ?: 0) + 1
            durationByDate[date] = (durationByDate[date] ?: 0L) + event.readDurationMs.coerceAtLeast(0L)
            hourCounts[zdt.hour] += 1
        }

        val dailyBuckets = (DAYS_WINDOW_CHART - 1 downTo 0).map { offset ->
            val date = today.minusDays(offset.toLong())
            DailyActivityBucket(
                dateIso = date.toString(),
                dayLabel = date.format(DAY_LABEL_FORMATTER),
                chaptersRead = countsByDate[date] ?: 0,
                readDurationMs = durationByDate[date] ?: 0L,
            )
        }

        val sortedActiveDates = countsByDate.keys.sorted()
        val longestStreak = computeLongestStreak(sortedActiveDates)
        val currentStreak = computeCurrentStreak(countsByDate.keys, today)

        val cutoff30 = today.minusDays((DAYS_WINDOW_RECENT - 1).toLong())
        val activeLast30Entries = countsByDate.filterKeys { !it.isBefore(cutoff30) && !it.isAfter(today) }
        val activeDaysLast30 = activeLast30Entries.size
        val chaptersLast30 = activeLast30Entries.values.sum()
        val avgPerActiveDay = if (activeDaysLast30 > 0) {
            chaptersLast30.toDouble() / activeDaysLast30.toDouble()
        } else {
            0.0
        }

        val peakHour = if (validEvents.isEmpty()) {
            null
        } else {
            hourCounts.indices.maxByOrNull { hourCounts[it] }
        }

        return ReadingActivityStats(
            dailyBuckets = dailyBuckets,
            currentStreakDays = currentStreak,
            longestStreakDays = longestStreak,
            activeDaysLast30 = activeDaysLast30,
            chaptersLast14Days = dailyBuckets.sumOf { it.chaptersRead },
            avgChaptersPerActiveDay = avgPerActiveDay,
            peakHourOfDay = peakHour,
        )
    }

    private fun computeLongestStreak(sortedDates: List<LocalDate>): Int {
        if (sortedDates.isEmpty()) return 0
        var longest = 1
        var run = 1
        for (i in 1 until sortedDates.size) {
            if (sortedDates[i] == sortedDates[i - 1].plusDays(1)) {
                run += 1
                if (run > longest) longest = run
            } else {
                run = 1
            }
        }
        return longest
    }

    private fun computeCurrentStreak(activeDates: Set<LocalDate>, today: LocalDate): Int {
        val anchor = when {
            today in activeDates -> today
            today.minusDays(1) in activeDates -> today.minusDays(1)
            else -> return 0
        }
        var streak = 0
        var cursor = anchor
        while (cursor in activeDates) {
            streak += 1
            cursor = cursor.minusDays(1)
        }
        return streak
    }

    private fun computeStatusBreakdown(entries: List<TasteMangaInput>): List<StatusSlice> {
        if (entries.isEmpty()) return emptyList()
        var completed = 0
        var reading = 0
        var caughtUp = 0
        var unread = 0
        for (entry in entries) {
            when {
                entry.status.toInt() == SManga.COMPLETED && entry.unreadCount == 0L && entry.totalChapters > 0L -> {
                    completed += 1
                }
                !entry.hasStarted -> unread += 1
                entry.unreadCount == 0L -> caughtUp += 1
                else -> reading += 1
            }
        }
        val total = entries.size.toFloat()
        return listOf(
            StatusSlice(LibraryStatusKind.READING, reading, reading / total),
            StatusSlice(LibraryStatusKind.CAUGHT_UP, caughtUp, caughtUp / total),
            StatusSlice(LibraryStatusKind.COMPLETED, completed, completed / total),
            StatusSlice(LibraryStatusKind.UNREAD, unread, unread / total),
        ).filter { it.count > 0 }
    }

    private fun computeTopSources(entries: List<TasteMangaInput>): List<SourceSlice> {
        if (entries.isEmpty()) return emptyList()
        val total = entries.size.toFloat()
        return entries
            .groupBy { it.sourceId }
            .map { (sourceId, list) ->
                SourceSlice(
                    sourceId = sourceId,
                    sourceName = list.first().sourceName.ifBlank { "#$sourceId" },
                    titleCount = list.size,
                    readChapters = list.sumOf { it.readCount }.toInt().coerceAtLeast(0),
                    shareFraction = (list.size / total).coerceIn(0f, 1f),
                )
            }
            .sortedWith(compareByDescending<SourceSlice> { it.titleCount }.thenByDescending { it.readChapters })
            .take(6)
    }

    private fun computeScoreDistribution(entries: List<TasteMangaInput>): List<ScoreBucket> {
        val counts = IntArray(11)
        var totalScored = 0
        for (entry in entries) {
            val score = entry.score10 ?: continue
            if (score <= 0.0 || score.isNaN()) continue
            val bucket = score.roundToInt().coerceIn(1, 10)
            counts[bucket] += 1
            totalScored += 1
        }
        if (totalScored == 0) return emptyList()
        val maxCount = counts.drop(1).maxOrNull()?.coerceAtLeast(1) ?: 1
        return (1..10).map { score ->
            ScoreBucket(
                score = score,
                count = counts[score],
                shareFraction = counts[score].toFloat() / maxCount.toFloat(),
            )
        }
    }
}
