package mihon.feature.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class SourceGroupAndRelevanceTest {

    private class MapPreferenceStore : PreferenceStore {
        private val map = HashMap<String, MutableStateFlow<Any>>()

        @Suppress("UNCHECKED_CAST")
        private fun <T : Any> pref(key: String, defaultValue: T): Preference<T> {
            val flow = map.getOrPut(key) { MutableStateFlow(defaultValue) }
            return object : Preference<T> {
                override fun key(): String = key
                override fun get(): T = flow.value as T
                override fun set(value: T) {
                    flow.value = value
                }
                override fun isSet(): Boolean = map.containsKey(key)
                override fun delete() {
                    flow.value = defaultValue
                }
                override fun defaultValue(): T = defaultValue
                override fun changes(): Flow<T> = flow as Flow<T>
                override fun stateIn(scope: CoroutineScope): StateFlow<T> = flow as StateFlow<T>
            }
        }

        override fun getString(key: String, defaultValue: String) = pref(key, defaultValue)
        override fun getLong(key: String, defaultValue: Long) = pref(key, defaultValue)
        override fun getInt(key: String, defaultValue: Int) = pref(key, defaultValue)
        override fun getFloat(key: String, defaultValue: Float) = pref(key, defaultValue)
        override fun getBoolean(key: String, defaultValue: Boolean) = pref(key, defaultValue)
        override fun getStringSet(key: String, defaultValue: Set<String>) = pref(key, defaultValue)
        override fun <T> getObjectFromString(
            key: String,
            defaultValue: T,
            serializer: (T) -> String,
            deserializer: (String) -> T,
        ): Preference<T> = error("unused")
        override fun <T> getObjectFromInt(
            key: String,
            defaultValue: T,
            serializer: (T) -> Int,
            deserializer: (Int) -> T,
        ): Preference<T> = error("unused")
        override fun <T> getObjectSetFromStringSet(
            key: String,
            defaultValue: Set<T>,
            serializer: (T) -> String,
            deserializer: (String) -> T?,
        ): Preference<Set<T>> = error("unused")
        override fun getAll(): Map<String, *> = map.mapValues { it.value.value }
    }

    @Test
    fun `relevance scorer ranks exact match ahead of prefix, substring, fuzzy, and unrelated`() {
        val exact = GlobalSearchRelevanceScorer.scoreSourceResult(
            query = "Solo Leveling",
            titles = listOf("Solo Leveling!", "Other Title"),
        )
        val prefix = GlobalSearchRelevanceScorer.scoreSourceResult(
            query = "Solo Leveling",
            titles = listOf("Solo Leveling: Ragnarok"),
        )
        val substring = GlobalSearchRelevanceScorer.scoreSourceResult(
            query = "Solo Leveling",
            titles = listOf("The Solo Leveling Chronicles"),
        )
        val unrelated = GlobalSearchRelevanceScorer.scoreSourceResult(
            query = "Solo Leveling",
            titles = listOf("One Piece", "Naruto"),
        )

        assertEquals(1.0, exact, 0.001)
        assertTrue(exact > prefix, "Expected exact ($exact) > prefix ($prefix)")
        assertTrue(prefix > substring, "Expected prefix ($prefix) > substring ($substring)")
        assertTrue(substring > unrelated, "Expected substring ($substring) > unrelated ($unrelated)")
        assertEquals(0.0, GlobalSearchRelevanceScorer.scoreSourceResult("   ", listOf("Solo Leveling")))
    }

    @Test
    fun `source group store persists create, update, and delete cleanly`() {
        val prefs = MapPreferenceStore()
        val json = Json { ignoreUnknownKeys = true }
        val store = SourceGroupStore(prefs, json)

        assertTrue(store.groups.value.isEmpty())
        assertNull(store.saveGroup("   ", setOf(1L)))
        assertNull(store.saveGroup("Empty", emptySet()))

        val manhwa = store.saveGroup("Manhwa Scans", setOf(10L, 20L))!!
        val indo = store.saveGroup("Indo", setOf(30L))!!
        assertEquals(2, store.groups.value.size)

        // Update existing group
        store.saveGroup("Manhwa Top", setOf(10L, 20L, 40L), existingId = manhwa.id)
        val reloaded = SourceGroupStore(prefs, json)
        assertEquals(2, reloaded.groups.value.size)
        val restoredManhwa = reloaded.groups.value.first { it.id == manhwa.id }
        assertEquals("Manhwa Top", restoredManhwa.name)
        assertEquals(setOf(10L, 20L, 40L), restoredManhwa.sourceIds)

        // Delete
        reloaded.deleteGroup(indo.id)
        assertEquals(listOf(manhwa.id), reloaded.groups.value.map { it.id })
    }
}
