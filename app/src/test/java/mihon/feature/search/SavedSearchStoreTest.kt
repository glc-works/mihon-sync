package mihon.feature.search

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class SavedSearchStoreTest {

    private class InMemoryPreferenceStore : PreferenceStore {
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
                override fun stateIn(scope: kotlinx.coroutines.CoroutineScope) =
                    flow as kotlinx.coroutines.flow.StateFlow<T>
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
    fun `saves deduplicates isolates per source and deletes saved searches`() {
        val store = SavedSearchStore(InMemoryPreferenceStore())
        val a = store.save(10L, "Solo Leveling", nowMs = 1000L).shouldNotBeNull()
        store.save(10L, "solo leveling", nowMs = 2000L)
        store.save(20L, "One Piece", nowMs = 3000L)

        store.listForSource(10L) shouldHaveSize 1
        store.listForSource(10L).first().createdAtMs shouldBe 2000L
        store.listForSource(20L) shouldHaveSize 1
        store.listForSource(20L).first().query shouldBe "One Piece"

        val currentId = store.listForSource(10L).first().id
        store.delete(currentId)
        store.listForSource(10L) shouldHaveSize 0
        store.listForSource(20L) shouldHaveSize 1
        a.sourceId shouldBe 10L
    }
}
