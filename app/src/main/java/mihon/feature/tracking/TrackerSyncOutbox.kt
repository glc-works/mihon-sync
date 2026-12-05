package mihon.feature.tracking

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore

@Serializable
data class PendingTrackerUpdate(
    val profileId: String,
    val mangaId: Long,
    val trackerId: Long,
    val trackId: Long,
    val lastChapterRead: Double,
    val status: Long? = null,
    val score: Double? = null,
    val updatedAtMs: Long,
    val retryCount: Int = 0,
) {
    fun dedupKey(): String = "$profileId|$mangaId|$trackerId"
}

@Serializable
private data class TrackerOutboxSnapshot(
    val items: List<PendingTrackerUpdate> = emptyList(),
)

/**
 * Persistent, profile-isolated offline tracker update outbox (issue #27).
 *
 * - Persists across app restarts via [PreferenceStore].
 * - Deduplicates updates per `(profileId, mangaId, trackerId)`, always keeping the highest
 *   `lastChapterRead` (full `Double` precision) and latest `status`/`score`/`updatedAtMs`.
 * - Strictly isolates profiles so locked Private Vault tracker updates NEVER flush or leak
 *   while another profile (e.g., `default`) is active.
 */
@Inject
@SingleIn(AppScope::class)
class TrackerSyncOutbox(
    preferenceStore: PreferenceStore,
    private val json: Json,
) {
    private val outboxPref = preferenceStore.getString(PREF_KEY, "")

    @Synchronized
    fun enqueue(update: PendingTrackerUpdate) {
        val current = loadAllMutable()
        val key = update.dedupKey()
        val existing = current[key]
        val merged = if (existing == null) {
            update
        } else {
            val useNewerMeta = update.updatedAtMs >= existing.updatedAtMs
            PendingTrackerUpdate(
                profileId = update.profileId,
                mangaId = update.mangaId,
                trackerId = update.trackerId,
                trackId = if (useNewerMeta) update.trackId else existing.trackId,
                lastChapterRead = maxOf(existing.lastChapterRead, update.lastChapterRead),
                status = if (useNewerMeta) (update.status ?: existing.status) else (existing.status ?: update.status),
                score = if (useNewerMeta) (update.score ?: existing.score) else (existing.score ?: update.score),
                updatedAtMs = maxOf(existing.updatedAtMs, update.updatedAtMs),
                retryCount = 0,
            )
        }
        current[key] = merged
        saveAll(current.values.toList())
    }

    @Synchronized
    fun remove(profileId: String, mangaId: Long, trackerId: Long) {
        val current = loadAllMutable()
        if (current.remove("$profileId|$mangaId|$trackerId") != null) {
            saveAll(current.values.toList())
        }
    }

    /**
     * Removes the pending update only if its queued `lastChapterRead` is already covered by
     * [coveredChapterNumber] (`<= coveredChapterNumber`), preserving any higher chapter queued later.
     */
    @Synchronized
    fun removeIfCovered(
        profileId: String,
        mangaId: Long,
        trackerId: Long,
        coveredChapterNumber: Double,
    ) {
        val current = loadAllMutable()
        val key = "$profileId|$mangaId|$trackerId"
        val existing = current[key] ?: return
        if (existing.lastChapterRead <= coveredChapterNumber) {
            current.remove(key)
            saveAll(current.values.toList())
        }
    }

    @Synchronized
    fun removeByTrackId(profileId: String, trackId: Long) {
        val current = loadAllMutable()
        val toRemove = current.entries
            .filter { it.value.profileId == profileId && it.value.trackId == trackId }
            .map { it.key }
        if (toRemove.isNotEmpty()) {
            toRemove.forEach { current.remove(it) }
            saveAll(current.values.toList())
        }
    }

    @Synchronized
    fun markAttemptFailed(profileId: String, mangaId: Long, trackerId: Long) {
        val current = loadAllMutable()
        val key = "$profileId|$mangaId|$trackerId"
        val existing = current[key] ?: return
        current[key] = existing.copy(retryCount = existing.retryCount + 1)
        saveAll(current.values.toList())
    }

    /**
     * Returns ONLY pending tracker updates belonging to [activeProfileId].
     * Locked/inactive private vault profiles are never returned.
     */
    @Synchronized
    fun getPendingForProfile(activeProfileId: String): List<PendingTrackerUpdate> {
        return loadAllMutable().values
            .filter { it.profileId == activeProfileId }
            .sortedBy { it.updatedAtMs }
    }

    @Synchronized
    fun pendingCountForProfile(activeProfileId: String): Int {
        return loadAllMutable().values.count { it.profileId == activeProfileId }
    }

    @Synchronized
    fun totalPendingCount(): Int = loadAllMutable().size

    private fun loadAllMutable(): LinkedHashMap<String, PendingTrackerUpdate> {
        val raw = outboxPref.get()
        if (raw.isBlank()) return linkedMapOf()
        val snapshot = runCatching {
            json.decodeFromString(TrackerOutboxSnapshot.serializer(), raw)
        }.getOrDefault(TrackerOutboxSnapshot())
        return linkedMapOf<String, PendingTrackerUpdate>().apply {
            snapshot.items.forEach { put(it.dedupKey(), it) }
        }
    }

    private fun saveAll(items: List<PendingTrackerUpdate>) {
        if (items.isEmpty()) {
            outboxPref.set("")
        } else {
            outboxPref.set(json.encodeToString(TrackerOutboxSnapshot.serializer(), TrackerOutboxSnapshot(items)))
        }
    }

    companion object {
        private const val PREF_KEY = "fork_tracker_sync_outbox_v1"
    }
}
