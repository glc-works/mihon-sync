package mihon.feature.search

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore

@Serializable
data class SavedSourceSearch(
    val id: String,
    val sourceId: Long,
    val name: String,
    val query: String,
    val createdAtMs: Long,
)

/**
 * Persists per-source saved search queries as JSON in PreferenceStore without altering core DB schemas.
 */
@Inject
@SingleIn(AppScope::class)
class SavedSearchStore(
    preferenceStore: PreferenceStore,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val rawPref = preferenceStore.getString(PREF_KEY, "[]")

    fun observeForSource(sourceId: Long): Flow<List<SavedSourceSearch>> =
        rawPref.changes().map { raw ->
            decode(raw).filter { it.sourceId == sourceId }
        }

    fun listForSource(sourceId: Long): List<SavedSourceSearch> =
        decode(rawPref.get()).filter { it.sourceId == sourceId }

    fun save(
        sourceId: Long,
        query: String,
        name: String = query,
        nowMs: Long = System.currentTimeMillis(),
    ): SavedSourceSearch? {
        val cleanQuery = query.trim()
        val cleanName = name.trim().ifEmpty { cleanQuery }
        if (cleanQuery.isEmpty()) return null

        val all = decode(rawPref.get()).toMutableList()
        all.removeAll { it.sourceId == sourceId && it.query.equals(cleanQuery, ignoreCase = true) }

        val entry = SavedSourceSearch(
            id = "${sourceId}_${cleanQuery.lowercase().hashCode()}_$nowMs",
            sourceId = sourceId,
            name = cleanName.take(40),
            query = cleanQuery,
            createdAtMs = nowMs,
        )
        all.add(0, entry)

        // Cap per source to keep chip row fast and tidy
        val forSource = all.filter { it.sourceId == sourceId }.take(MAX_PER_SOURCE)
        val others = all.filterNot { it.sourceId == sourceId }
        rawPref.set(json.encodeToString(forSource + others))
        return entry
    }

    fun delete(id: String) {
        val updated = decode(rawPref.get()).filterNot { it.id == id }
        rawPref.set(json.encodeToString(updated))
    }

    private fun decode(raw: String): List<SavedSourceSearch> =
        runCatching { json.decodeFromString<List<SavedSourceSearch>>(raw) }.getOrDefault(emptyList())

    companion object {
        private const val PREF_KEY = "mihon_sync_saved_source_searches_v1"
        private const val MAX_PER_SOURCE = 20
    }
}
