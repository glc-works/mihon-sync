package mihon.feature.tracking

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class TrackerSyncOutboxTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun persistentPreferenceStore(): PreferenceStore {
        val backing = mutableMapOf<String, Preference<String>>()
        val delegate = InMemoryPreferenceStore()
        return object : PreferenceStore by delegate {
            override fun getString(key: String, defaultValue: String): Preference<String> {
                return backing.getOrPut(key) { delegate.getString(key, defaultValue) }
            }
        }
    }

    @Test
    fun `persists across restart and deduplicates per profile, manga, and tracker keeping highest chapter`() {
        val store = persistentPreferenceStore()
        val outbox1 = TrackerSyncOutbox(store, json)

        outbox1.enqueue(
            PendingTrackerUpdate(
                profileId = "default",
                mangaId = 10L,
                trackerId = 2L,
                trackId = 100L,
                lastChapterRead = 12.5,
                status = 1L,
                score = 8.0,
                updatedAtMs = 1000L,
            ),
        )
        outbox1.enqueue(
            PendingTrackerUpdate(
                profileId = "default",
                mangaId = 10L,
                trackerId = 2L,
                trackId = 100L,
                lastChapterRead = 11.0,
                status = 2L,
                score = 9.0,
                updatedAtMs = 2000L,
            ),
        )

        // Simulate app restart with a fresh TrackerSyncOutbox instance backed by the same PreferenceStore
        val outbox2 = TrackerSyncOutbox(store, json)
        val pending = outbox2.getPendingForProfile("default")
        assertEquals(1, pending.size)
        assertEquals(12.5, pending[0].lastChapterRead, "Highest chapter read must win")
        assertEquals(2L, pending[0].status, "Latest status metadata must win")
        assertEquals(9.0, pending[0].score)
    }

    @Test
    fun `strictly isolates private vault tracker updates from default profile flush`() {
        val store = InMemoryPreferenceStore()
        val outbox = TrackerSyncOutbox(store, json)

        outbox.enqueue(
            PendingTrackerUpdate(
                profileId = "default",
                mangaId = 1L,
                trackerId = 1L,
                trackId = 10L,
                lastChapterRead = 5.0,
                updatedAtMs = 100L,
            ),
        )
        outbox.enqueue(
            PendingTrackerUpdate(
                profileId = "prof_stealth_vault",
                mangaId = 99L,
                trackerId = 2L,
                trackId = 990L,
                lastChapterRead = 42.0,
                updatedAtMs = 200L,
            ),
        )

        val defaultItems = outbox.getPendingForProfile("default")
        assertEquals(listOf(1L), defaultItems.map { it.mangaId })

        // Removing default items must not touch private vault items
        outbox.remove("default", 1L, 1L)
        assertTrue(outbox.getPendingForProfile("default").isEmpty())
        assertEquals(1, outbox.pendingCountForProfile("prof_stealth_vault"))
        assertEquals(42.0, outbox.getPendingForProfile("prof_stealth_vault").single().lastChapterRead)

        // Conditional removal must preserve higher pending chapters
        outbox.removeIfCovered("prof_stealth_vault", 99L, 2L, coveredChapterNumber = 40.0)
        assertEquals(1, outbox.pendingCountForProfile("prof_stealth_vault"))
        outbox.removeIfCovered("prof_stealth_vault", 99L, 2L, coveredChapterNumber = 42.0)
        assertEquals(0, outbox.pendingCountForProfile("prof_stealth_vault"))
    }
}
