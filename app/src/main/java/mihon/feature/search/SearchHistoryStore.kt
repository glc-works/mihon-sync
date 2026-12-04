package mihon.feature.search

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore

@Immutable
@Serializable
data class SearchHistoryEntry(
    val query: String = "",
    val includeTagIds: List<String> = emptyList(),
    val excludeTagIds: List<String> = emptyList(),
    val timestampMs: Long = 0L,
) {
    fun key(): String = buildString {
        append(query.trim().lowercase())
        append("|+")
        append(includeTagIds.sorted().joinToString(","))
        append("|-")
        append(excludeTagIds.sorted().joinToString(","))
    }
}

@Inject
@SingleIn(AppScope::class)
class SearchHistoryStore(
    preferenceStore: PreferenceStore,
    private val json: Json,
) {
    private val historyPref = preferenceStore.getString(PREF_KEY, "")
    private val _entries = MutableStateFlow(loadEntries())
    val entries: StateFlow<List<SearchHistoryEntry>> = _entries.asStateFlow()

    @Synchronized
    fun record(
        query: String,
        includeTagIds: List<String>,
        excludeTagIds: List<String>,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val cleanQuery = query.trim()
        val cleanIncludes = includeTagIds.distinct()
        val cleanExcludes = excludeTagIds.distinct()
        if (cleanQuery.isEmpty() && cleanIncludes.isEmpty() && cleanExcludes.isEmpty()) return

        val entry = SearchHistoryEntry(
            query = cleanQuery,
            includeTagIds = cleanIncludes,
            excludeTagIds = cleanExcludes,
            timestampMs = nowMs,
        )
        val entryKey = entry.key()
        val updated = buildList {
            add(entry)
            _entries.value.filter { it.key() != entryKey }.take(MAX_ENTRIES - 1).forEach(::add)
        }
        persist(updated)
    }

    @Synchronized
    fun remove(entry: SearchHistoryEntry) {
        val targetKey = entry.key()
        persist(_entries.value.filterNot { it.key() == targetKey })
    }

    @Synchronized
    fun clear() {
        persist(emptyList())
    }

    private fun loadEntries(): List<SearchHistoryEntry> {
        val raw = historyPref.get()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(SearchHistoryEntry.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun persist(entries: List<SearchHistoryEntry>) {
        _entries.value = entries
        val encoded = if (entries.isEmpty()) {
            ""
        } else {
            json.encodeToString(ListSerializer(SearchHistoryEntry.serializer()), entries)
        }
        historyPref.set(encoded)
    }

    companion object {
        private const val PREF_KEY = "global_search_history_v1"
        const val MAX_ENTRIES = 15
    }
}
