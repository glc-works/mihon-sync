package mihon.feature.sync

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.DelayedTrackingUpdateWorker
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.feature.profile.ProfileManager
import mihon.feature.tracking.PendingTrackerUpdate
import mihon.feature.tracking.TrackerSyncOutbox
import mihon.sync.config.SyncPreferences
import mihon.sync.db.MangaCloudSyncSnapshot
import mihon.sync.engine.SyncApplyContext
import mihon.sync.engine.SyncCoordinator
import mihon.sync.engine.SyncCycleResult
import mihon.sync.model.SyncBackendType
import mihon.sync.model.SyncMangaRef
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.repository.CategoryRepository
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import kotlin.math.abs

enum class CloudMangaSyncState {
    SYNCED,
    PENDING_UPLOAD,
    NOT_SYNCED,
    OFFLINE,
}

enum class TrackerMatchState {
    MATCHED,
    TRACKER_BEHIND,
    TRACKER_AHEAD,
    PENDING_RETRY,
    NOT_LOGGED_IN,
}

data class TrackerVerificationItem(
    val trackId: Long,
    val trackerId: Long,
    val trackerName: String,
    val remoteChapter: Double,
    val state: TrackerMatchState,
    val hasPendingOutbox: Boolean,
)

data class MangaSyncAuditItem(
    val mangaId: Long,
    val source: Long,
    val url: String,
    val title: String,
    val thumbnailUrl: String?,
    val localMaxReadChapter: Double,
    val cloudState: CloudMangaSyncState,
    val pendingCloudOps: Int,
    val cloudLastSyncedAtMs: Long?,
    val trackerItems: List<TrackerVerificationItem>,
) {
    val hasCloudIssue: Boolean
        get() = cloudState == CloudMangaSyncState.PENDING_UPLOAD || cloudState == CloudMangaSyncState.NOT_SYNCED

    val hasTrackerBehind: Boolean
        get() = trackerItems.any { it.state == TrackerMatchState.TRACKER_BEHIND }

    val hasTrackerAhead: Boolean
        get() = trackerItems.any { it.state == TrackerMatchState.TRACKER_AHEAD }

    val hasTrackerPending: Boolean
        get() = trackerItems.any { it.state == TrackerMatchState.PENDING_RETRY }

    val hasTrackerIssue: Boolean
        get() = hasTrackerBehind || hasTrackerAhead || hasTrackerPending

    val needsAttention: Boolean
        get() = hasCloudIssue || hasTrackerIssue

    val isFullySynced: Boolean
        get() = (cloudState == CloudMangaSyncState.SYNCED || cloudState == CloudMangaSyncState.OFFLINE) &&
            !hasTrackerIssue &&
            (cloudState == CloudMangaSyncState.SYNCED || trackerItems.isNotEmpty())
}

data class RemoteTrackerVerifyResult(
    val checkedCount: Int,
    val failedCount: Int,
)

data class LiveTrackerPushResult(
    val updatedCount: Int,
    val cappedTrackers: List<String>,
    val failedTrackers: List<Pair<String, String>>,
)

@Inject
@SingleIn(AppScope::class)
class MangaSyncVerificationService(
    private val context: Context,
    private val syncPreferences: SyncPreferences,
    private val syncCoordinator: SyncCoordinator,
    private val profileManager: ProfileManager,
    private val mangaRepository: MangaRepository,
    private val categoryRepository: CategoryRepository,
    private val chapterRepository: ChapterRepository,
    private val trackRepository: TrackRepository,
    private val trackerManager: TrackerManager,
    private val trackerSyncOutbox: TrackerSyncOutbox,
) {
    suspend fun auditManga(mangaId: Long): MangaSyncAuditItem? = withContext(Dispatchers.IO) {
        val manga = mangaRepository.getMangaById(mangaId)
        val chapters = chapterRepository.getChapterByMangaId(mangaId)
        val tracks = trackRepository.getTracksByMangaId(mangaId)
        val isCloudConnected = syncPreferences.backendType.get() != SyncBackendType.NONE
        val mangaKey = SyncMangaRef(manga.source, manga.url).key()
        val cloudStates = if (isCloudConnected) {
            syncCoordinator.getMangaCloudSyncStates(listOf(mangaKey))
        } else {
            emptyMap()
        }
        val activeProfileId = profileManager.state.value.activeProfile.profileId
        val pendingTrackerKeys = trackerSyncOutbox.getPendingForProfile(activeProfileId)
            .mapTo(HashSet()) { it.mangaId to it.trackerId }
        buildAuditItem(
            manga = manga,
            chapters = chapters,
            tracks = tracks,
            isCloudConnected = isCloudConnected,
            cloudSnapshot = cloudStates[mangaKey],
            pendingTrackerKeys = pendingTrackerKeys,
        )
    }

    suspend fun auditActiveProfileLibrary(): List<MangaSyncAuditItem> = withContext(Dispatchers.IO) {
        val profileState = profileManager.state.value
        val activeProfileId = profileState.activeProfile.profileId
        val favorites = mangaRepository.getFavorites()
        if (favorites.isEmpty()) return@withContext emptyList()

        val catsByManga = buildMap {
            for (chunk in favorites.map { it.id }.chunked(SQLITE_IN_CHUNK_SIZE)) {
                for (id in chunk) {
                    put(
                        id,
                        categoryRepository.getCategoriesByMangaId(id).filterNot {
                            it.isSystemCategory
                        }.map { it.id },
                    )
                }
            }
        }
        val visibleMangas = favorites.filter { manga ->
            profileState.isMangaVisible(catsByManga[manga.id].orEmpty())
        }
        if (visibleMangas.isEmpty()) return@withContext emptyList()

        val isCloudConnected = syncPreferences.backendType.get() != SyncBackendType.NONE
        val mangaKeys = visibleMangas.map { SyncMangaRef(it.source, it.url).key() }
        val cloudStates = if (isCloudConnected) {
            syncCoordinator.getMangaCloudSyncStates(mangaKeys)
        } else {
            emptyMap()
        }

        val chaptersByManga = buildMap {
            for (chunk in visibleMangas.map { it.id }.chunked(SQLITE_IN_CHUNK_SIZE)) {
                for (id in chunk) {
                    put(id, chapterRepository.getChapterByMangaId(id))
                }
            }
        }
        val tracksByManga = buildMap {
            for (chunk in visibleMangas.map { it.id }.chunked(SQLITE_IN_CHUNK_SIZE)) {
                putAll(trackRepository.getTracksByMangaIds(chunk))
            }
        }
        val pendingTrackerKeys = trackerSyncOutbox.getPendingForProfile(activeProfileId)
            .mapTo(HashSet()) { it.mangaId to it.trackerId }

        visibleMangas.map { manga ->
            val key = SyncMangaRef(manga.source, manga.url).key()
            buildAuditItem(
                manga = manga,
                chapters = chaptersByManga[manga.id].orEmpty(),
                tracks = tracksByManga[manga.id].orEmpty(),
                isCloudConnected = isCloudConnected,
                cloudSnapshot = cloudStates[key],
                pendingTrackerKeys = pendingTrackerKeys,
            )
        }.sortedWith(
            compareByDescending<MangaSyncAuditItem> { it.needsAttention }
                .thenBy { it.title.lowercase() },
        )
    }

    suspend fun syncMangaToCloud(mangaId: Long): Result<SyncCycleResult> = withContext(Dispatchers.IO) {
        val manga = mangaRepository.getMangaById(mangaId)
        val categories = categoryRepository.getCategoriesByMangaId(mangaId)
            .filterNot { it.isSystemCategory }
            .map { it.name }
        val chapters = chapterRepository.getChapterByMangaId(mangaId)
        val tracks = trackRepository.getTracksByMangaId(mangaId)
        syncCoordinator.syncSingleMangaNow(
            manga = manga,
            categoryNames = categories,
            chapters = chapters,
            tracks = tracks,
        )
    }

    suspend fun pushBehindTrackersForManga(mangaId: Long): Int = withContext(Dispatchers.IO) {
        val item = auditManga(mangaId) ?: return@withContext 0
        pushAllBehindTrackers(listOf(item))
    }

    /**
     * Immediately pushes behind/pending trackers for a single manga directly to each tracker's API
     * (instead of only enqueueing a delayed background job), reporting server-side chapter caps
     * (e.g. Kitsu entries whose `chapterCount` is lower than local progress) and exact API errors.
     */
    suspend fun pushBehindTrackersLiveForManga(mangaId: Long): LiveTrackerPushResult = withContext(Dispatchers.IO) {
        val activeProfileId = profileManager.state.value.activeProfile.profileId
        val chapters = chapterRepository.getChapterByMangaId(mangaId)
        val localMaxRead = chapters
            .asSequence()
            .filter { it.read && it.chapterNumber >= 0.0 }
            .maxOfOrNull { it.chapterNumber }
            ?: 0.0
        val tracks = trackRepository.getTracksByMangaId(mangaId)
        val maxLoggedInRemote = tracks.mapNotNull { t ->
            val svc = trackerManager.get(t.trackerId)
            if (svc != null && svc.isLoggedIn) t.lastChapterRead else null
        }.maxOrNull() ?: 0.0
        val targetChapter = maxOf(localMaxRead, maxLoggedInRemote)
        if (targetChapter <= 0.0) {
            return@withContext LiveTrackerPushResult(0, emptyList(), emptyList())
        }

        var updatedCount = 0
        val cappedTrackers = mutableListOf<String>()
        val failedTrackers = mutableListOf<Pair<String, String>>()
        val now = System.currentTimeMillis()

        for (track in tracks) {
            val tracker = trackerManager.get(track.trackerId) ?: continue
            if (!tracker.isLoggedIn) continue
            if (track.lastChapterRead >= targetChapter - CHAPTER_EPSILON) continue

            try {
                val baseDbTrack = try {
                    tracker.refresh(track.toDbTrack())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    track.toDbTrack()
                }

                val maxAllowed = baseDbTrack.total_chapters
                val effectiveTarget = if (maxAllowed > 0L && targetChapter > maxAllowed.toDouble()) {
                    cappedTrackers.add("${tracker.name} (max Ch. $maxAllowed)")
                    maxAllowed.toDouble()
                } else {
                    targetChapter
                }

                if (effectiveTarget <= baseDbTrack.last_chapter_read + CHAPTER_EPSILON) {
                    val refreshedDomain = baseDbTrack.toDomainTrack(idRequired = false)
                    if (refreshedDomain != null) {
                        trackRepository.upsert(refreshedDomain.copy(id = track.id, mangaId = track.mangaId))
                    }
                    continue
                }

                baseDbTrack.last_chapter_read = effectiveTarget
                val updatedDb = tracker.update(baseDbTrack, didReadChapter = true)
                val updatedDomain = updatedDb.toDomainTrack(idRequired = false)
                    ?.copy(id = track.id, mangaId = track.mangaId)
                    ?: track.copy(lastChapterRead = effectiveTarget)
                trackRepository.upsert(updatedDomain)
                trackerSyncOutbox.removeIfCovered(
                    profileId = activeProfileId,
                    mangaId = mangaId,
                    trackerId = tracker.id,
                    coveredChapterNumber = updatedDomain.lastChapterRead,
                )
                updatedCount++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Live tracker push failed for ${tracker.name} on mangaId=$mangaId" }
                failedTrackers.add(tracker.name to (e.message?.take(80) ?: e::class.simpleName.orEmpty()))
                trackerSyncOutbox.enqueue(
                    PendingTrackerUpdate(
                        profileId = activeProfileId,
                        mangaId = mangaId,
                        trackerId = tracker.id,
                        trackId = track.id,
                        lastChapterRead = targetChapter,
                        updatedAtMs = now,
                    ),
                )
                DelayedTrackingUpdateWorker.setupTask(context)
            }
        }

        LiveTrackerPushResult(
            updatedCount = updatedCount,
            cappedTrackers = cappedTrackers,
            failedTrackers = failedTrackers,
        )
    }

    suspend fun pushAllBehindTrackers(items: List<MangaSyncAuditItem>): Int = withContext(Dispatchers.IO) {
        val activeProfileId = profileManager.state.value.activeProfile.profileId
        val now = System.currentTimeMillis()
        var queued = 0
        for (item in items) {
            if (item.localMaxReadChapter <= 0.0) continue
            for (tr in item.trackerItems) {
                if (tr.state != TrackerMatchState.TRACKER_BEHIND) continue
                trackerSyncOutbox.enqueue(
                    PendingTrackerUpdate(
                        profileId = activeProfileId,
                        mangaId = item.mangaId,
                        trackerId = tr.trackerId,
                        trackId = tr.trackId,
                        lastChapterRead = item.localMaxReadChapter,
                        updatedAtMs = now,
                    ),
                )
                queued++
            }
        }
        if (queued > 0) {
            DelayedTrackingUpdateWorker.setupTask(context)
        }
        queued
    }

    /**
     * Marks unread local chapters up to [targetChapter] as read when an external tracker is ahead.
     * Uses normal [chapterRepository] updates so Cloud Sync automatically propagates the pulled progress.
     */
    suspend fun pullFromTrackerToLocal(mangaId: Long, targetChapter: Double): Int = withContext(Dispatchers.IO) {
        if (targetChapter <= 0.0) return@withContext 0
        val chapters = chapterRepository.getChapterByMangaId(mangaId)
        val toMarkRead = chapters.filter { ch ->
            !ch.read && ch.chapterNumber >= 0.0 && ch.chapterNumber <= targetChapter + CHAPTER_EPSILON
        }
        if (toMarkRead.isEmpty()) return@withContext 0
        chapterRepository.updateAll(
            toMarkRead.map { ch ->
                ChapterUpdate(ch.id) { read = true }
            },
        )
        toMarkRead.size
    }

    /**
     * Live-verifies linked external trackers against their remote APIs with polite throttling to avoid HTTP 429.
     */
    suspend fun verifyRemoteTrackersThrottled(
        items: List<MangaSyncAuditItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): RemoteTrackerVerifyResult = withContext(Dispatchers.IO) {
        val targets = items.flatMap { item ->
            item.trackerItems
                .filter { it.state != TrackerMatchState.NOT_LOGGED_IN }
                .map { item.mangaId to it.trackerId }
        }
        if (targets.isEmpty()) return@withContext RemoteTrackerVerifyResult(0, 0)

        var checked = 0
        var failed = 0
        val total = targets.size

        targets.forEachIndexed { index, (mangaId, trackerId) ->
            val tracker = trackerManager.get(trackerId)
            val track = trackRepository.getTracksByMangaId(mangaId).firstOrNull { it.trackerId == trackerId }
            if (tracker != null && tracker.isLoggedIn && track != null) {
                try {
                    val refreshed = tracker.refresh(track.toDbTrack()).toDomainTrack()
                    if (refreshed != null) {
                        SyncApplyContext.suppress {
                            trackRepository.upsert(refreshed)
                        }
                        checked++
                    } else {
                        failed++
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logcat(LogPriority.WARN, e) { "Remote tracker verification failed for ${tracker.name}" }
                    failed++
                }
                if (index + 1 < total) {
                    delay(REMOTE_VERIFY_THROTTLE_MS)
                }
            }
            onProgress(index + 1, total)
        }
        RemoteTrackerVerifyResult(checkedCount = checked, failedCount = failed)
    }

    internal fun buildAuditItem(
        manga: Manga,
        chapters: List<Chapter>,
        tracks: List<Track>,
        isCloudConnected: Boolean,
        cloudSnapshot: MangaCloudSyncSnapshot?,
        pendingTrackerKeys: Set<Pair<Long, Long>>,
    ): MangaSyncAuditItem {
        val localMaxRead = chapters
            .asSequence()
            .filter { it.read && it.chapterNumber >= 0.0 }
            .maxOfOrNull { it.chapterNumber }
            ?: 0.0

        val cloudState = when {
            !isCloudConnected -> CloudMangaSyncState.OFFLINE
            (cloudSnapshot?.pendingOpCount ?: 0) > 0 -> CloudMangaSyncState.PENDING_UPLOAD
            cloudSnapshot?.hasEverSynced == true -> CloudMangaSyncState.SYNCED
            else -> CloudMangaSyncState.NOT_SYNCED
        }

        val trackerItems = tracks.map { track ->
            val tracker = trackerManager.get(track.trackerId)
            val trackerName = tracker?.name ?: "Tracker #${track.trackerId}"
            val hasPending = (manga.id to track.trackerId) in pendingTrackerKeys
            val state = classifyTrackerState(
                localMaxRead = localMaxRead,
                remoteChapter = track.lastChapterRead,
                isLoggedIn = tracker?.isLoggedIn == true,
                hasPendingOutbox = hasPending,
            )
            TrackerVerificationItem(
                trackId = track.id,
                trackerId = track.trackerId,
                trackerName = trackerName,
                remoteChapter = track.lastChapterRead,
                state = state,
                hasPendingOutbox = hasPending,
            )
        }

        return MangaSyncAuditItem(
            mangaId = manga.id,
            source = manga.source,
            url = manga.url,
            title = manga.title,
            thumbnailUrl = manga.thumbnailUrl,
            localMaxReadChapter = localMaxRead,
            cloudState = cloudState,
            pendingCloudOps = cloudSnapshot?.pendingOpCount ?: 0,
            cloudLastSyncedAtMs = cloudSnapshot?.lastSyncedAtMs,
            trackerItems = trackerItems,
        )
    }

    companion object {
        private const val SQLITE_IN_CHUNK_SIZE = 400
        private const val REMOTE_VERIFY_THROTTLE_MS = 350L
        private const val CHAPTER_EPSILON = 0.001

        fun classifyTrackerState(
            localMaxRead: Double,
            remoteChapter: Double,
            isLoggedIn: Boolean,
            hasPendingOutbox: Boolean,
        ): TrackerMatchState = when {
            !isLoggedIn -> TrackerMatchState.NOT_LOGGED_IN
            hasPendingOutbox -> TrackerMatchState.PENDING_RETRY
            abs(localMaxRead - remoteChapter) <= CHAPTER_EPSILON -> TrackerMatchState.MATCHED
            localMaxRead > remoteChapter + CHAPTER_EPSILON -> TrackerMatchState.TRACKER_BEHIND
            else -> TrackerMatchState.TRACKER_AHEAD
        }
    }
}
