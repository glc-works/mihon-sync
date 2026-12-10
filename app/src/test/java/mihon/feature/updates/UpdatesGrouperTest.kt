package mihon.feature.updates

import eu.kanade.presentation.updates.UpdatesUiModel
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.updates.UpdatesItem
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.updates.model.UpdatesWithRelations

class UpdatesGrouperTest {

    private fun makeItem(
        mangaId: Long,
        chapterId: Long,
        chapterName: String,
        dateFetch: Long,
    ): UpdatesItem {
        val relation = UpdatesWithRelations(
            mangaId = mangaId,
            mangaTitle = "Manga $mangaId",
            chapterId = chapterId,
            chapterName = chapterName,
            scanlator = null,
            chapterUrl = "/c/$chapterId",
            read = false,
            bookmark = false,
            lastPageRead = 0,
            sourceId = 1L,
            dateFetch = kotlin.time.Instant.fromEpochMilliseconds(dateFetch),
            coverData = MangaCover(
                mangaId = mangaId,
                sourceId = 1L,
                isMangaFavorite = true,
                url = null,
                lastModified = null,
            ),
        )
        return UpdatesItem(
            update = relation,
            downloadStateProvider = { Download.State.NOT_DOWNLOADED },
            downloadProgressProvider = { 0 },
        )
    }

    @Test
    fun `groups multiple same-day chapters for same manga and expands on demand`() {
        val day1 = 1_765_324_800_000L // fixed UTC day timestamp
        val items = listOf(
            makeItem(1L, 103L, "Ch. 103", day1 + 3000),
            makeItem(1L, 102L, "Ch. 102", day1 + 2000),
            makeItem(2L, 201L, "Ch. 1", day1 + 1000),
        )

        val collapsed = UpdatesGrouper.buildUiModels(items, groupByManga = true, expandedGroupKeys = emptySet())
        collapsed shouldHaveSize 3 // Header + Group(manga 1) + Item(manga 2)
        val group = collapsed[1].shouldBeInstanceOf<UpdatesUiModel.Group>()
        group.items shouldHaveSize 2
        group.expanded shouldBe false
        UpdatesGrouper.chapterRangeSummary(group.items) shouldBe "Ch. 102 – Ch. 103"

        val expanded = UpdatesGrouper.buildUiModels(
            items = items,
            groupByManga = true,
            expandedGroupKeys = setOf(group.key),
        )
        expanded shouldHaveSize 5 // Header + Group + 2 child items + manga 2 item
        expanded[2].shouldBeInstanceOf<UpdatesUiModel.Item>().isChild shouldBe true
        expanded[3].shouldBeInstanceOf<UpdatesUiModel.Item>().isChild shouldBe true
        expanded[4].shouldBeInstanceOf<UpdatesUiModel.Item>().isChild shouldBe false
    }

    @Test
    fun `flat mode preserves every item without grouping`() {
        val day1 = 1_765_324_800_000L
        val items = listOf(
            makeItem(1L, 103L, "Ch. 103", day1 + 3000),
            makeItem(1L, 102L, "Ch. 102", day1 + 2000),
        )

        val flat = UpdatesGrouper.buildUiModels(items, groupByManga = false, expandedGroupKeys = emptySet())
        flat shouldHaveSize 3 // Header + 2 items
        flat[1].shouldBeInstanceOf<UpdatesUiModel.Item>()
        flat[2].shouldBeInstanceOf<UpdatesUiModel.Item>()
    }
}
