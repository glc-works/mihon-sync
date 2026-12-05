package eu.kanade.domain.track.service

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import dev.zacsweers.metro.Inject
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.app.di.AppGraph
import mihon.core.metro.metroGraph
import mihon.feature.profile.DEFAULT_PROFILE_ID
import mihon.feature.profile.ProfileManager
import mihon.feature.tracking.TrackerSyncOutbox
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.track.interactor.GetTracks
import java.util.concurrent.TimeUnit

class DelayedTrackingUpdateWorker(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    private val graph: AppGraph = context.metroGraph()

    @Inject lateinit var getTracks: GetTracks

    @Inject lateinit var trackChapter: TrackChapter

    @Inject lateinit var delayedTrackingStore: DelayedTrackingStore

    // FORK -->
    @Inject lateinit var trackerSyncOutbox: TrackerSyncOutbox

    @Inject lateinit var profileManager: ProfileManager
    // <-- FORK

    override suspend fun doWork(): Result {
        graph.inject(this)

        if (runAttemptCount > 5) {
            return Result.failure()
        }

        val activeProfileId = profileManager.activeProfile.profileId

        withContext(Dispatchers.IO) {
            // FORK -->
            // 1. Flush persistent outbox strictly scoped to the currently active/unlocked profile.
            val pendingForProfile = trackerSyncOutbox.getPendingForProfile(activeProfileId)
            for (item in pendingForProfile) {
                // Re-check before every network call so a mid-flush vault lock immediately halts flushing.
                if (profileManager.activeProfile.profileId != activeProfileId) {
                    break
                }
                val track = getTracks.awaitOne(item.trackId)
                if (track == null) {
                    trackerSyncOutbox.remove(activeProfileId, item.mangaId, item.trackerId)
                    continue
                }
                logcat(LogPriority.DEBUG) {
                    "Flushing outbox tracker update for profile=$activeProfileId manga=${item.mangaId} ch=${item.lastChapterRead}"
                }
                trackChapter.await(
                    context = context,
                    mangaId = item.mangaId,
                    chapterNumber = item.lastChapterRead,
                    setupJobOnFailure = false,
                    expectedProfileId = activeProfileId,
                )
            }
            // <-- FORK

            // 2. Drain legacy DelayedTrackingStore entries only on the default profile.
            if (activeProfileId == DEFAULT_PROFILE_ID && profileManager.activeProfile.profileId == DEFAULT_PROFILE_ID) {
                delayedTrackingStore.getItems()
                    .mapNotNull {
                        val track = getTracks.awaitOne(it.trackId)
                        if (track == null) {
                            delayedTrackingStore.remove(it.trackId)
                        }
                        track?.copy(lastChapterRead = it.lastChapterRead.toDouble())
                    }
                    .forEach { track ->
                        if (profileManager.activeProfile.profileId != DEFAULT_PROFILE_ID) return@forEach
                        logcat(LogPriority.DEBUG) {
                            "Updating legacy delayed track item: ${track.mangaId}, last chapter read: ${track.lastChapterRead}"
                        }
                        trackChapter.await(
                            context = context,
                            mangaId = track.mangaId,
                            chapterNumber = track.lastChapterRead,
                            setupJobOnFailure = false,
                            expectedProfileId = DEFAULT_PROFILE_ID,
                        )
                    }
            }
        }

        val remainingForActive = trackerSyncOutbox.pendingCountForProfile(activeProfileId) +
            if (activeProfileId == DEFAULT_PROFILE_ID) delayedTrackingStore.getItems().size else 0
        return if (remainingForActive == 0) Result.success() else Result.retry()
    }

    companion object {
        private const val TAG = "DelayedTrackingUpdate"

        fun setupTask(context: Context) {
            val constraints = Constraints(
                requiredNetworkType = NetworkType.CONNECTED,
            )

            val request = OneTimeWorkRequestBuilder<DelayedTrackingUpdateWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                .addTag(TAG)
                .build()

            context.workManager.enqueueUniqueWork(TAG, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
