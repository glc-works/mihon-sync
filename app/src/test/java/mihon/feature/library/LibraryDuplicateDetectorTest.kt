package mihon.feature.library

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LibraryDuplicateDetectorTest {

    @Test
    fun `groups cross-language duplicates sharing a tracker anchor and recommends highest progress`() {
        val candidates = listOf(
            candidate(
                id = 10L,
                title = "The Heavenly Demon Wants a Quiet Life",
                sourceName = "Asura Scans",
                totalChapters = 55,
                readChapters = 50,
                maxReadChapter = 50.0,
                anchors = setOf("2:145678"),
            ),
            candidate(
                id = 11L,
                title = "Cheonmaneun Joyonghi Salgo Sipda",
                sourceName = "MangaDex",
                totalChapters = 40,
                readChapters = 11,
                maxReadChapter = 11.0,
                anchors = setOf("2:145678"),
            ),
            candidate(
                id = 12L,
                title = "One Piece",
                sourceName = "MangaPlus",
                totalChapters = 1120,
                readChapters = 1100,
                maxReadChapter = 1100.0,
                anchors = setOf("1:13"),
            ),
        )

        val groups = LibraryDuplicateDetector.detect(candidates)

        assertEquals(1, groups.size)
        val group = groups.first()
        assertEquals(DuplicateMatchReason.SHARED_TRACKER, group.reason)
        assertEquals(10L, group.recommendedKeepId)
        assertEquals(listOf(10L, 11L), group.items.map { it.mangaId })
    }

    @Test
    fun `groups exact normalized titles ignoring punctuation and case`() {
        val candidates = listOf(
            candidate(
                id = 1L,
                title = "Solo Leveling: Ragnarok!",
                totalChapters = 30,
                readChapters = 10,
                maxReadChapter = 10.0,
            ),
            candidate(
                id = 2L,
                title = "solo leveling ragnarok",
                totalChapters = 45,
                readChapters = 25,
                maxReadChapter = 25.0,
            ),
        )

        val groups = LibraryDuplicateDetector.detect(candidates)

        assertEquals(1, groups.size)
        assertEquals(DuplicateMatchReason.EXACT_NORMALIZED_TITLE, groups.first().reason)
        assertEquals(2L, groups.first().recommendedKeepId)
    }

    @Test
    fun `groups minor spelling variants via fuzzy similarity without merging distinct numbered sequels`() {
        val candidates = listOf(
            candidate(
                id = 20L,
                title = "Omniscient Reader's Viewpoint",
                totalChapters = 210,
                readChapters = 180,
                maxReadChapter = 180.0,
            ),
            candidate(
                id = 21L,
                title = "Omniscient Readers Viewpoint",
                totalChapters = 205,
                readChapters = 100,
                maxReadChapter = 100.0,
            ),
            candidate(
                id = 30L,
                title = "Chainsaw Man Part 1",
                totalChapters = 97,
                readChapters = 97,
                maxReadChapter = 97.0,
            ),
            candidate(
                id = 31L,
                title = "Chainsaw Man Part 2",
                totalChapters = 80,
                readChapters = 50,
                maxReadChapter = 50.0,
            ),
        )

        val groups = LibraryDuplicateDetector.detect(candidates)

        assertEquals(1, groups.size)
        assertEquals(DuplicateMatchReason.SIMILAR_TITLE, groups.first().reason)
        assertEquals(setOf(20L, 21L), groups.first().items.map { it.mangaId }.toSet())
    }

    @Test
    fun `returns empty list when library has no duplicates`() {
        val candidates = listOf(
            candidate(id = 1L, title = "Berserk", anchors = setOf("1:2")),
            candidate(id = 2L, title = "Vagabond", anchors = setOf("1:656")),
            candidate(id = 3L, title = "Vinland Saga", anchors = setOf("1:642")),
        )

        assertTrue(LibraryDuplicateDetector.detect(candidates).isEmpty())
    }

    private fun candidate(
        id: Long,
        title: String,
        sourceName: String = "Source $id",
        totalChapters: Int = 10,
        readChapters: Int = 5,
        maxReadChapter: Double = 5.0,
        anchors: Set<String> = emptySet(),
    ) = LibraryDuplicateCandidate(
        mangaId = id,
        sourceId = id * 100,
        sourceName = sourceName,
        title = title,
        thumbnailUrl = null,
        url = "/manga/$id",
        totalChapters = totalChapters,
        readChapters = readChapters,
        maxReadChapter = maxReadChapter,
        categoryIds = emptyList(),
        categoryNames = emptyList(),
        trackerAnchors = anchors,
        trackerCount = anchors.size,
    )
}
