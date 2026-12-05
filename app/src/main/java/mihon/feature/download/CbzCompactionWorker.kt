package mihon.feature.download

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.app.di.AppGraph
import mihon.core.metro.metroGraph
import tachiyomi.core.common.storage.displayablePath
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.storage.service.StorageManager
import java.io.File

/**
 * Background worker for 1-tap crash-safe compaction of loose download folders into `.cbz` archives
 * with `ComicInfo.xml` + `msync.json` (issue #25).
 */
class CbzCompactionWorker(
    private val context: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(context, workerParams) {

    private val graph: AppGraph = context.metroGraph()

    @Inject lateinit var storageManager: StorageManager

    @Inject lateinit var downloadCache: DownloadCache

    override suspend fun doWork(): Result {
        graph.inject(this)
        val deleteSource = inputData.getBoolean(KEY_DELETE_SOURCE, false)

        return withContext(Dispatchers.IO) {
            val downloadsUni = storageManager.getDownloadsDirectory()
                ?: return@withContext Result.failure()
            val rootFile = File(downloadsUni.displayablePath)
            if (!rootFile.isDirectory) {
                logcat(LogPriority.WARN) {
                    "Downloads root is not a directly addressable filesystem directory: ${rootFile.path}"
                }
                return@withContext Result.failure()
            }

            val summary = CbzArchiveCompactor.compactDownloadsTree(
                rootDir = rootFile,
                deleteSource = deleteSource,
            )
            if (summary.compactedCount > 0) {
                downloadCache.invalidateCache()
            }
            logcat(LogPriority.INFO) {
                "CBZ compaction complete: compacted=${summary.compactedCount}, " +
                    "skipped=${summary.skippedExistingCount}, failed=${summary.failedCount}, " +
                    "cleanedParts=${summary.cleanedOrphanParts}, deleteSource=$deleteSource"
            }
            Result.success(
                workDataOf(
                    OUT_COMPACTED to summary.compactedCount,
                    OUT_SKIPPED to summary.skippedExistingCount,
                    OUT_FAILED to summary.failedCount,
                ),
            )
        }
    }

    companion object {
        private const val WORK_NAME = "ForkCbzCompaction"
        const val KEY_DELETE_SOURCE = "delete_source"
        const val OUT_COMPACTED = "compacted_count"
        const val OUT_SKIPPED = "skipped_count"
        const val OUT_FAILED = "failed_count"

        fun enqueue(context: Context, deleteSource: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<CbzCompactionWorker>()
                .setInputData(workDataOf(KEY_DELETE_SOURCE to deleteSource))
                .addTag(WORK_NAME)
                .build()
            context.workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
