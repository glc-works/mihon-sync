package mihon.feature.discovery

import eu.kanade.tachiyomi.source.model.SManga
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId

class ReadingTasteEngineTest {

    private val utc = ZoneId.of("UTC")
    private val fixedNowMs = LocalDate.of(2026, 12, 10)
        .atTime(21, 30)
        .atZone(utc)
        .toInstant()
        .toEpochMilli()

    @Test
    fun `merges EN and ID genre synonyms and ranks heavily read titles above unread bookmarks`() {
        val entries = listOf(
            // Actively read, high-scored Action/Isekai title (using Indonesian "Aksi" + "Dunia Lain")
            TasteMangaInput(
                mangaId = 1L,
                title = "Solo Leveling",
                sourceId = 100L,
                sourceName = "Asura",
                status = SManga.COMPLETED.toLong(),
                rawGenres = listOf("Aksi", "Fantasi", "Dunia Lain"),
                readCount = 120,
                totalChapters = 120,
                unreadCount = 0,
                hasStarted = true,
                score10 = 9.5,
                isNsfw = false,
            ),
            // 3 unread Cooking bookmarks should not beat the heavily read Action/Fantasy title
            TasteMangaInput(
                mangaId = 2L,
                title = "Unread Chef 1",
                sourceId = 200L,
                sourceName = "MangaDex",
                status = SManga.ONGOING.toLong(),
                rawGenres = listOf("Cooking", "Slice of Life"),
                readCount = 0,
                totalChapters = 40,
                unreadCount = 40,
                hasStarted = false,
            ),
            TasteMangaInput(
                mangaId = 3L,
                title = "Unread Chef 2",
                sourceId = 200L,
                sourceName = "MangaDex",
                status = SManga.ONGOING.toLong(),
                rawGenres = listOf("Kuliner"),
                readCount = 0,
                totalChapters = 20,
                unreadCount = 20,
                hasStarted = false,
            ),
            TasteMangaInput(
                mangaId = 4L,
                title = "Action Companion",
                sourceId = 100L,
                sourceName = "Asura",
                status = SManga.ONGOING.toLong(),
                rawGenres = listOf("Action"),
                readCount = 30,
                totalChapters = 50,
                unreadCount = 20,
                hasStarted = true,
            ),
        )

        val history = listOf(
            TasteHistoryEvent(mangaId = 1L, readAtEpochMs = fixedNowMs - 3_600_000L, readDurationMs = 7_200_000L),
        )

        val insights = ReadingTasteEngine.analyze(
            entries = entries,
            historyEvents = history,
            allowNsfwSeeds = false,
            nowEpochMs = fixedNowMs,
            zoneId = utc,
        )

        // "Aksi" and "Action" merged into canonical "action" -> top genre
        insights.topGenres.first().canonicalId shouldBe "action"
        insights.topGenres.first().displayName shouldBe "Action"
        insights.topGenres.first().titleCount shouldBe 2
        insights.topGenres.first().readChapters shouldBe 150
        // "Cooking" + "Kuliner" merged into 2 titles under "cooking"
        insights.topGenres.first { it.canonicalId == "cooking" }.titleCount shouldBe 2
        // Top AniList SFW genres reflect the weighted top genres
        insights.topAniListGenres.first() shouldBe "Action"
        insights.topAniListGenres shouldContain "Fantasy"
        // Seed titles prioritize Solo Leveling first
        insights.seedTitles.first().title shouldBe "Solo Leveling"
    }

    @Test
    fun `excludes NSFW manga from recommendation seed titles and AniList genre seeds`() {
        val entries = listOf(
            TasteMangaInput(
                mangaId = 10L,
                title = "Private Adult Title",
                sourceId = 999L,
                sourceName = "VaultSource",
                status = SManga.ONGOING.toLong(),
                rawGenres = listOf("Romance", "Hentai", "Ecchi"),
                readCount = 200,
                totalChapters = 200,
                unreadCount = 0,
                hasStarted = true,
                score10 = 10.0,
                isNsfw = true,
            ),
            TasteMangaInput(
                mangaId = 11L,
                title = "Frieren",
                sourceId = 100L,
                sourceName = "MangaDex",
                status = SManga.ONGOING.toLong(),
                rawGenres = listOf("Adventure", "Fantasy"),
                readCount = 45,
                totalChapters = 130,
                unreadCount = 85,
                hasStarted = true,
                score10 = 9.0,
                isNsfw = false,
            ),
        )

        val insights = ReadingTasteEngine.analyze(
            entries = entries,
            historyEvents = emptyList(),
            allowNsfwSeeds = false,
            nowEpochMs = fixedNowMs,
            zoneId = utc,
        )

        insights.seedTitles.map { it.title } shouldBe listOf("Frieren")
        insights.topAniListGenres shouldNotContain "Romance"
        insights.topAniListGenres shouldNotContain "Ecchi"
        insights.topAniListGenres shouldContain "Adventure"
        insights.topAniListGenres shouldContain "Fantasy"
    }

    @Test
    fun `computes 14-day activity buckets, current streak, longest streak, and peak hour accurately`() {
        val today = LocalDate.of(2026, 12, 10)
        fun epochAt(date: LocalDate, hour: Int): Long =
            date.atTime(hour, 15).atZone(utc).toInstant().toEpochMilli()

        val history = listOf(
            // Older 5-day streak: Nov 20..24
            TasteHistoryEvent(1L, epochAt(LocalDate.of(2026, 11, 20), 22), 60_000L),
            TasteHistoryEvent(1L, epochAt(LocalDate.of(2026, 11, 21), 22), 60_000L),
            TasteHistoryEvent(1L, epochAt(LocalDate.of(2026, 11, 22), 22), 60_000L),
            TasteHistoryEvent(1L, epochAt(LocalDate.of(2026, 11, 23), 22), 60_000L),
            TasteHistoryEvent(1L, epochAt(LocalDate.of(2026, 11, 24), 10), 60_000L),
            // Current 3-day streak ending yesterday (Dec 7, 8, 9) — yesterday still counts as active streak!
            TasteHistoryEvent(1L, epochAt(today.minusDays(3), 22), 120_000L),
            TasteHistoryEvent(1L, epochAt(today.minusDays(2), 22), 120_000L),
            TasteHistoryEvent(1L, epochAt(today.minusDays(1), 22), 120_000L),
            TasteHistoryEvent(1L, epochAt(today.minusDays(1), 22), 120_000L),
        )

        val insights = ReadingTasteEngine.analyze(
            entries = emptyList(),
            historyEvents = history,
            nowEpochMs = fixedNowMs,
            zoneId = utc,
        )

        insights.activity.dailyBuckets shouldHaveSize 14
        insights.activity.dailyBuckets.last().dateIso shouldBe "2026-12-10"
        insights.activity.dailyBuckets.last().chaptersRead shouldBe 0
        insights.activity.dailyBuckets[12].chaptersRead shouldBe 2
        insights.activity.chaptersLast14Days shouldBe 4
        insights.activity.currentStreakDays shouldBe 3
        insights.activity.longestStreakDays shouldBe 5
        insights.activity.activeDaysLast30 shouldBe 8
        insights.activity.peakHourOfDay shouldBe 22
    }

    @Test
    fun `computes library status breakdown, top sources, and score distribution`() {
        val entries = listOf(
            TasteMangaInput(1L, "A", 10L, "Asura", SManga.ONGOING.toLong(), emptyList(), 10, 20, 10, true, 8.2),
            TasteMangaInput(2L, "B", 10L, "Asura", SManga.ONGOING.toLong(), emptyList(), 20, 20, 0, true, 9.0),
            TasteMangaInput(3L, "C", 20L, "MangaDex", SManga.COMPLETED.toLong(), emptyList(), 50, 50, 0, true, 9.4),
            TasteMangaInput(4L, "D", 30L, "Local", SManga.ONGOING.toLong(), emptyList(), 0, 15, 15, false, null),
        )

        val insights = ReadingTasteEngine.analyze(entries, emptyList(), nowEpochMs = fixedNowMs, zoneId = utc)

        insights.statusBreakdown.associate { it.kind to it.count } shouldBe mapOf(
            LibraryStatusKind.READING to 1,
            LibraryStatusKind.CAUGHT_UP to 1,
            LibraryStatusKind.COMPLETED to 1,
            LibraryStatusKind.UNREAD to 1,
        )
        insights.topSources.first().sourceName shouldBe "Asura"
        insights.topSources.first().titleCount shouldBe 2
        insights.scoreDistribution shouldHaveSize 10
        insights.scoreDistribution.first { it.score == 9 }.count shouldBe 2
        insights.scoreDistribution.first { it.score == 8 }.count shouldBe 1
    }
}
