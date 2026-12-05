package mihon.feature.migration

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class BatchMigrationPlannerTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `ranks external tracker anchor matches first and computes canonical chapter coverage`() {
        val broken = SourceMigrationItem(
            mangaId = 1L,
            sourceId = 10L,
            title = "Solo Leveling",
            author = "Chugong",
            externalAnchors = setOf("mal:121496"),
            latestChapterNumber = 179.0,
        )
        val unrelated = TargetMigrationCandidate(
            sourceId = 20L,
            sourceName = "Fallback A",
            url = "/m/other",
            title = "Completely Different Series",
            author = "Unknown",
        )
        val exactMatch = TargetMigrationCandidate(
            sourceId = 20L,
            sourceName = "Fallback A",
            url = "/m/solo-leveling",
            title = "Solo Leveling (Official)",
            author = "Chugong",
            externalAnchors = setOf("mal:121496"),
            chapterNames = listOf("Vol. 1 Ch. 1", "Vol. 14 Bab 179", "Extra: Epilogue"),
        )

        val plan = BatchMigrationPlanner.buildPlan(
            sourceItems = listOf(broken),
            candidatesByMangaId = mapOf(1L to listOf(unrelated, exactMatch)),
        )

        assertEquals(1, plan.highConfidenceCount)
        assertEquals(0, plan.unmatchedCount)
        val recommended = plan.entries.single().recommended
        assertNotNull(recommended)
        assertEquals("/m/solo-leveling", recommended!!.candidate.url)
        assertTrue(recommended.matchedAnchor)
        assertEquals(179.0, recommended.maxNormalizedChapter)
    }

    @Test
    fun `marks unrelated candidates as NO_MATCH and isolates fallback bindings per profile`() {
        val item = SourceMigrationItem(mangaId = 2L, sourceId = 10L, title = "Vagabond", author = "Inoue Takehiko")
        val bad = TargetMigrationCandidate(sourceId = 30L, sourceName = "Src", url = "/m/xyz", title = "Cooking Mama")

        val plan = BatchMigrationPlanner.buildPlan(
            sourceItems = listOf(item),
            candidatesByMangaId = mapOf(2L to listOf(bad)),
        )
        assertEquals(1, plan.unmatchedCount)
        assertNull(plan.entries.single().recommended)

        val prefStore = InMemoryPreferenceStore()
        val store = FallbackSourceBindingStore(prefStore, json)
        store.addBinding(
            profileId = "default",
            mangaId = 2L,
            binding = FallbackSourceBinding(
                sourceId = 30L,
                sourceName = "Backup Source",
                url = "/m/vagabond",
                title = "Vagabond",
                addedAtMs = 1000L,
            ),
        )
        assertEquals(1, store.getBindings("default", 2L).size)
        assertTrue(store.getBindings("prof_vault", 2L).isEmpty())

        store.removeBinding("default", 2L, 30L, "/m/vagabond")
        assertTrue(store.getBindings("default", 2L).isEmpty())
    }

    @Test
    fun `preserves Unicode CJK titles and ranks anchor matches ahead of unanchored candidates`() {
        val jp = SourceMigrationItem(
            mangaId = 5L,
            sourceId = 10L,
            title = "進撃の巨人",
            author = "諫山創",
            externalAnchors = setOf("mal:23390"),
        )
        val unanchoredExact = TargetMigrationCandidate(
            sourceId = 20L,
            sourceName = "A",
            url = "/m/unanchored",
            title = "進撃の巨人",
            author = "諫山創",
            chapterNames = listOf("Ch. 139"),
        )
        val anchored = TargetMigrationCandidate(
            sourceId = 21L,
            sourceName = "B",
            url = "/m/anchored",
            title = "Attack on Titan",
            externalAnchors = setOf("mal:23390"),
        )

        // Without anchor, Unicode title still matches cleanly
        val noAnchorPlan = BatchMigrationPlanner.buildPlan(
            sourceItems = listOf(jp.copy(externalAnchors = emptySet())),
            candidatesByMangaId = mapOf(5L to listOf(unanchoredExact)),
        )
        assertEquals("/m/unanchored", noAnchorPlan.entries.single().recommended?.candidate?.url)

        // With anchor, anchor match strictly outranks unanchored candidate
        val anchoredPlan = BatchMigrationPlanner.buildPlan(
            sourceItems = listOf(jp),
            candidatesByMangaId = mapOf(5L to listOf(unanchoredExact, anchored)),
        )
        assertEquals("/m/anchored", anchoredPlan.entries.single().recommended?.candidate?.url)
    }
}
