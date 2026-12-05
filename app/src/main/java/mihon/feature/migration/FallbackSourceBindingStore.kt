package mihon.feature.migration

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore

@Serializable
data class FallbackSourceBinding(
    val sourceId: Long,
    val sourceName: String,
    val url: String,
    val title: String,
    val addedAtMs: Long,
) {
    fun bindingKey(): String = "$sourceId|$url"
}

@Serializable
private data class FallbackBindingsSnapshot(
    val byProfileAndManga: Map<String, List<FallbackSourceBinding>> = emptyMap(),
)

/**
 * Profile-isolated store for optional fallback source bindings per manga (issue #22).
 *
 * Allows linking one or more backup `(sourceId, url)` entries to a single logical library manga
 * without creating duplicate Library cards, enabling 1-tap failover when a primary source breaks.
 */
@Inject
@SingleIn(AppScope::class)
class FallbackSourceBindingStore(
    preferenceStore: PreferenceStore,
    private val json: Json,
) {
    private val storePref = preferenceStore.getString(PREF_KEY, "")

    @Synchronized
    fun getBindings(profileId: String, mangaId: Long): List<FallbackSourceBinding> {
        return loadSnapshotOrNull()?.byProfileAndManga?.get(key(profileId, mangaId)).orEmpty()
    }

    @Synchronized
    fun addBinding(profileId: String, mangaId: Long, binding: FallbackSourceBinding): Boolean {
        val snapshot = loadSnapshotOrNull() ?: return false
        val current = snapshot.byProfileAndManga.toMutableMap()
        val k = key(profileId, mangaId)
        val existing = current[k].orEmpty().filterNot { it.bindingKey() == binding.bindingKey() }
        current[k] = existing + binding
        saveSnapshot(FallbackBindingsSnapshot(current))
        return true
    }

    @Synchronized
    fun removeBinding(profileId: String, mangaId: Long, sourceId: Long, url: String): Boolean {
        val snapshot = loadSnapshotOrNull() ?: return false
        val current = snapshot.byProfileAndManga.toMutableMap()
        val k = key(profileId, mangaId)
        val updated = current[k].orEmpty().filterNot { it.sourceId == sourceId && it.url == url }
        if (updated.isEmpty()) current.remove(k) else current[k] = updated
        saveSnapshot(FallbackBindingsSnapshot(current))
        return true
    }

    @Synchronized
    fun clearForManga(profileId: String, mangaId: Long): Boolean {
        val snapshot = loadSnapshotOrNull() ?: return false
        val current = snapshot.byProfileAndManga.toMutableMap()
        if (current.remove(key(profileId, mangaId)) != null) {
            saveSnapshot(FallbackBindingsSnapshot(current))
        }
        return true
    }

    private fun key(profileId: String, mangaId: Long): String = "$profileId|$mangaId"

    private fun loadSnapshotOrNull(): FallbackBindingsSnapshot? {
        val raw = storePref.get()
        if (raw.isBlank()) return FallbackBindingsSnapshot()
        return runCatching {
            json.decodeFromString(FallbackBindingsSnapshot.serializer(), raw)
        }.getOrNull()
    }

    private fun saveSnapshot(snapshot: FallbackBindingsSnapshot) {
        if (snapshot.byProfileAndManga.isEmpty()) {
            storePref.set("")
        } else {
            storePref.set(json.encodeToString(FallbackBindingsSnapshot.serializer(), snapshot))
        }
    }

    companion object {
        private const val PREF_KEY = "fork_fallback_source_bindings_v1"
    }
}
