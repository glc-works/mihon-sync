package mihon.feature.search

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore
import java.util.UUID

@Serializable
data class SourceGroup(
    val id: String,
    val name: String,
    val sourceIds: Set<Long>,
)

@Serializable
private data class SourceGroupListSnapshot(
    val groups: List<SourceGroup> = emptyList(),
)

/**
 * Persists user-defined source presets / groups (e.g. "Manhwa", "Indo", "Manga EN") so the same
 * presets can be used for 1-tap filtering in both the Unified Sources tab and Global Search.
 */
@Inject
@SingleIn(AppScope::class)
class SourceGroupStore(
    preferenceStore: PreferenceStore,
    private val json: Json,
) {
    private val pref = preferenceStore.getString(PREF_KEY, "")

    private val _groups = MutableStateFlow(loadGroups())
    val groups: StateFlow<List<SourceGroup>> = _groups.asStateFlow()

    @Synchronized
    fun saveGroup(
        name: String,
        sourceIds: Set<Long>,
        existingId: String? = null,
    ): SourceGroup? {
        val cleanName = name.trim()
        if (cleanName.isEmpty() || sourceIds.isEmpty()) return null

        val current = loadGroups().toMutableList()
        val id = existingId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val updated = SourceGroup(id = id, name = cleanName, sourceIds = sourceIds)
        val idx = current.indexOfFirst { it.id == id }
        if (idx >= 0) {
            current[idx] = updated
        } else {
            current.add(updated)
        }
        persist(current)
        return updated
    }

    @Synchronized
    fun deleteGroup(id: String) {
        val current = loadGroups().filterNot { it.id == id }
        persist(current)
    }

    private fun loadGroups(): List<SourceGroup> {
        val raw = pref.get()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(SourceGroupListSnapshot.serializer(), raw).groups
                .filter { it.name.isNotBlank() && it.sourceIds.isNotEmpty() }
        }.getOrElse { emptyList() }
    }

    private fun persist(groups: List<SourceGroup>) {
        if (groups.isEmpty()) {
            pref.set("")
        } else {
            pref.set(json.encodeToString(SourceGroupListSnapshot.serializer(), SourceGroupListSnapshot(groups)))
        }
        _groups.value = groups
    }

    companion object {
        private const val PREF_KEY = "fork_source_groups_v1"
    }
}
