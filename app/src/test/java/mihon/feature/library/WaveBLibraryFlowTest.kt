package mihon.feature.library

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

class WaveBLibraryFlowTest {

    private fun libraryManga(
        id: Long,
        title: String = "Manga $id",
        totalChapters: Long = 20L,
        readCount: Long = 5L,
        lastReadEpochSeconds: Long? = null,
    ): LibraryManga = LibraryManga(
        manga = Manga.create().copy(id = id, title = title),
        categories = listOf(1L),
        totalChapters = totalChapters,
        readCount = readCount,
        bookmarkCount = 0L,
        latestUpload = null,
        chapterFetchedAt = null,
        lastRead = lastReadEpochSeconds?.let { Instant.fromEpochSeconds(it) },
    )

    @Test
    fun `collectActiveFilters returns only enabled chips including include, exclude, and trackers`() {
        val chips = LibraryFlowInsights.collectActiveFilters(
            filterDownloaded = TriState.ENABLED_NOT,
            filterUnread = TriState.ENABLED_IS,
            filterStarted = TriState.DISABLED,
            filterBookmarked = TriState.DISABLED,
            filterCompleted = TriState.DISABLED,
            filterIntervalCustom = TriState.DISABLED,
            filterCloudSync = TriState.ENABLED_IS,
            filterNsfw = TriState.ENABLED_NOT,
            trackerFilters = listOf(
                Triple(1, "MAL", TriState.DISABLED),
                Triple(2, "AniList", TriState.ENABLED_IS),
            ),
        )

        chips.map { it.key } shouldContainExactly listOf(
            LibraryFilterKey.DOWNLOADED,
            LibraryFilterKey.UNREAD,
            LibraryFilterKey.CLOUD_SYNC,
            LibraryFilterKey.NSFW,
            LibraryFilterKey.TRACKER,
        )
        chips[0].isExcluded shouldBe true
        chips[1].isExcluded shouldBe false
        chips[4].trackerId shouldBe 2
        chips[4].trackerName shouldBe "AniList"
    }

    @Test
    fun `selectContinueReadingItems sorts newest read first, excludes caught up or unread, and deduplicates`() {
        val caughtUp = libraryManga(id = 1, totalChapters = 10, readCount = 10, lastReadEpochSeconds = 5000)
        val neverRead = libraryManga(id = 2, totalChapters = 10, readCount = 0, lastReadEpochSeconds = null)
        val older = libraryManga(id = 3, totalChapters = 50, readCount = 12, lastReadEpochSeconds = 1000)
        val newest = libraryManga(id = 4, totalChapters = 80, readCount = 40, lastReadEpochSeconds = 4000)
        val duplicateNewest = libraryManga(id = 4, totalChapters = 80, readCount = 40, lastReadEpochSeconds = 4000)
        val mid = libraryManga(id = 5, totalChapters = 30, readCount = 3, lastReadEpochSeconds = 2500)

        val selected = LibraryFlowInsights.selectContinueReadingItems(
            items = listOf(caughtUp, neverRead, older, newest, duplicateNewest, mid),
            limit = 2,
        )

        selected.map { it.id } shouldContainExactly listOf(4L, 5L)
    }

    @Test
    fun `computeCoverProgressFraction returns null when unread or empty and clamps valid fractions`() {
        LibraryFlowInsights.computeCoverProgressFraction(
            libraryManga(id = 1, totalChapters = 0, readCount = 0),
        ) shouldBe null

        LibraryFlowInsights.computeCoverProgressFraction(
            libraryManga(id = 2, totalChapters = 50, readCount = 0),
        ) shouldBe null

        LibraryFlowInsights.computeCoverProgressFraction(
            libraryManga(id = 3, totalChapters = 100, readCount = 25),
        ) shouldBe 0.25f

        LibraryFlowInsights.computeCoverProgressFraction(
            libraryManga(id = 4, totalChapters = 10, readCount = 10),
        ) shouldBe 1f
    }
}
