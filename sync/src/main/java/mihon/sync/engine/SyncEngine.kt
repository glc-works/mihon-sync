package mihon.sync.engine

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.data.extension.repository.ExtensionStoreRepositoryImpl
import mihon.sync.config.SyncPreferences
import mihon.sync.db.SyncStateDatabase
import mihon.sync.engine.SyncEventRecorder.Companion.toMeta
import mihon.sync.engine.SyncEventRecorder.Companion.toRef
import mihon.sync.model.DeviceHead
import mihon.sync.model.OpFileEntry
import mihon.sync.model.SyncOpType
import mihon.sync.model.SyncOperation
import mihon.sync.remote.SyncRemoteStorage
import mihon.sync.remote.SyncStorageFactory
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.category.CategoryRepositoryImpl
import tachiyomi.data.chapter.ChapterRepositoryImpl
import tachiyomi.data.history.HistoryRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import java.util.UUID

data class SyncCycleResult(
    val pushedOps: Int,
    val pulledOps: Int,
    val compacted: Boolean,
)

/**
 * Zero-server per-device delta log sync engine.
 *
 * Remote layout under `<prefix>/`:
 * ```
 * devices/<device_id>/head.json
 * devices/<device_id>/ops/<startSeq>-<endSeq>.jsonl.gz
 * devices/<device_id>/snapshot-<snapshotSeq>.jsonl.gz
 * ```
 *
 * Because each device ONLY writes to `devices/<own_device_id>/`, there are zero write races and no
 * server-side coordination or distributed locking required.
 */
@Inject
@SingleIn(AppScope::class)
class SyncEngine(
    private val syncDb: SyncStateDatabase,
    private val preferences: SyncPreferences,
    private val storageFactory: SyncStorageFactory,
    private val eventRecorder: SyncEventRecorder,
    private val applier: SyncApplier,
    private val json: Json,
    private val mangaRepository: MangaRepositoryImpl,
    private val chapterRepository: ChapterRepositoryImpl,
    private val historyRepository: HistoryRepositoryImpl,
    private val categoryRepository: CategoryRepositoryImpl,
    private val extensionStoreRepository: ExtensionStoreRepositoryImpl,
) {
    private val syncMutex = Mutex()

    suspend fun syncNow(storageOverride: SyncRemoteStorage? = null): SyncCycleResult = syncMutex.withLock {
        val storage = storageOverride ?: storageFactory.currentStorage()
            ?: error("Sync storage is not configured")

        eventRecorder.flushPending()

        // First-time connect: pull peers first, then seed existing local library/history/repos once.
        val needsBootstrap = syncDb.getMeta(SyncStateDatabase.META_BOOTSTRAPPED) != "1"
        val pulledFirst = pullPeers(storage)
        if (needsBootstrap) {
            seedLocalSnapshotToOutbox()
            syncDb.setMeta(SyncStateDatabase.META_BOOTSTRAPPED, "1")
        }

        val (pushedOps, compacted) = pushLocalOutbox(storage)
        val pulledAfter = if (needsBootstrap) 0 else pullPeers(storage)
        preferences.lastSyncAtMs.set(System.currentTimeMillis())

        SyncCycleResult(
            pushedOps = pushedOps,
            pulledOps = pulledFirst + pulledAfter,
            compacted = compacted,
        )
    }

    suspend fun reseedLocalState() = syncMutex.withLock {
        seedLocalSnapshotToOutbox()
        syncDb.setMeta(SyncStateDatabase.META_BOOTSTRAPPED, "1")
    }

    private suspend fun pushLocalOutbox(storage: SyncRemoteStorage): Pair<Int, Boolean> {
        val pending = syncDb.getPendingOutbox()
        if (pending.isEmpty()) return 0 to false

        val deviceId = preferences.deviceId()
        val deviceDir = "devices/$deviceId"
        val opsDir = "$deviceDir/ops"
        storage.ensureDirectory(opsDir)

        val operations = pending.map { it.operation }
        val startSeq = pending.first().seq
        val endSeq = pending.last().seq
        val fileName = "${startSeq.toString().padStart(8, '0')}-${endSeq.toString().padStart(8, '0')}.jsonl.gz"
        val opFilePath = "$opsDir/$fileName"
        val encoded = DeltaCodec.encodeGzipJsonl(operations, json)
        storage.putBytes(opFilePath, encoded, CONTENT_TYPE_GZIP)

        val existingEntries = syncDb.getLocalOpFiles().toMutableList()
        existingEntries += OpFileEntry(
            file = "ops/$fileName",
            startSeq = startSeq,
            endSeq = endSeq,
            count = operations.size,
        )

        var snapshotSeq = syncDb.getMeta(SyncStateDatabase.META_SNAPSHOT_SEQ)?.toLongOrNull() ?: 0L
        var snapshotFile = syncDb.getMeta(SyncStateDatabase.META_SNAPSHOT_FILE)
        var compacted = false

        val uncompactedOps = existingEntries.sumOf { it.count }
        if (existingEntries.size >= COMPACTION_FILE_THRESHOLD || uncompactedOps >= COMPACTION_OPS_THRESHOLD) {
            val compactedOps = DeltaCodec.compactOperations(syncDb.getAllOutbox())
            val newSnapshotName = "snapshot-${endSeq.toString().padStart(8, '0')}.jsonl.gz"
            val newSnapshotBytes = DeltaCodec.encodeGzipJsonl(compactedOps, json)
            storage.putBytes("$deviceDir/$newSnapshotName", newSnapshotBytes, CONTENT_TYPE_GZIP)

            val oldSnapshot = snapshotFile
            val obsoleteOpFiles = existingEntries.map { it.file }

            snapshotSeq = endSeq
            snapshotFile = newSnapshotName
            existingEntries.clear()
            compacted = true

            writeHead(storage, deviceDir, endSeq, snapshotSeq, snapshotFile, existingEntries)
            syncDb.setMeta(SyncStateDatabase.META_SNAPSHOT_SEQ, snapshotSeq.toString())
            syncDb.setMeta(SyncStateDatabase.META_SNAPSHOT_FILE, newSnapshotName)
            syncDb.setLocalOpFiles(existingEntries)
            syncDb.setMeta(SyncStateDatabase.META_HEAD_SEQ, endSeq.toString())
            syncDb.markOutboxPushed(endSeq, System.currentTimeMillis())

            // Clean up old op batches and previous snapshot after head.json points to the new snapshot.
            obsoleteOpFiles.forEach { rel -> runCatching { storage.delete("$deviceDir/$rel") } }
            if (oldSnapshot != null && oldSnapshot != newSnapshotName) {
                runCatching { storage.delete("$deviceDir/$oldSnapshot") }
            }
        } else {
            writeHead(storage, deviceDir, endSeq, snapshotSeq, snapshotFile, existingEntries)
            syncDb.setLocalOpFiles(existingEntries)
            syncDb.setMeta(SyncStateDatabase.META_HEAD_SEQ, endSeq.toString())
            syncDb.markOutboxPushed(endSeq, System.currentTimeMillis())
        }

        return operations.size to compacted
    }

    private suspend fun writeHead(
        storage: SyncRemoteStorage,
        deviceDir: String,
        headSeq: Long,
        snapshotSeq: Long,
        snapshotFile: String?,
        opFiles: List<OpFileEntry>,
    ) {
        val head = DeviceHead(
            schemaVersion = DeviceHead.SCHEMA_VERSION,
            deviceId = preferences.deviceId(),
            deviceName = preferences.deviceName.get().ifBlank { "Android Device" },
            headSeq = headSeq,
            snapshotSeq = snapshotSeq,
            snapshotFile = snapshotFile,
            opFiles = opFiles,
            updatedAt = System.currentTimeMillis(),
        )
        val bytes = json.encodeToString(DeviceHead.serializer(), head).toByteArray(Charsets.UTF_8)
        storage.putBytes("$deviceDir/head.json", bytes, CONTENT_TYPE_JSON)
    }

    private suspend fun pullPeers(storage: SyncRemoteStorage): Int {
        val ownDeviceId = preferences.deviceId()
        val peerDirs = storage.listDirectories("devices").filter { it != ownDeviceId }
        var totalApplied = 0

        for (peerId in peerDirs) {
            val headBytes = storage.getBytes("devices/$peerId/head.json") ?: continue
            val head = runCatching {
                json.decodeFromString(DeviceHead.serializer(), headBytes.toString(Charsets.UTF_8))
            }.onFailure { e ->
                logcat(LogPriority.WARN, e) { "Skipping unreadable head.json for peer $peerId" }
            }.getOrNull() ?: continue

            val cursor = syncDb.getPeerCursor(peerId)
            val lastSeenSeq = cursor?.lastSeq ?: 0L
            if (head.headSeq <= lastSeenSeq) continue

            val toApply = mutableListOf<SyncOperation>()
            var effectiveStartSeq = lastSeenSeq

            // If the peer compacted beyond what we've seen, hydrate from its snapshot first.
            if (head.snapshotFile != null && head.snapshotSeq > lastSeenSeq) {
                val snapBytes = storage.getBytes("devices/$peerId/${head.snapshotFile}")
                if (snapBytes != null) {
                    toApply += DeltaCodec.decodeGzipJsonl(snapBytes, json)
                    effectiveStartSeq = head.snapshotSeq
                }
            }

            for (entry in head.opFiles.sortedBy { it.startSeq }) {
                if (entry.endSeq <= effectiveStartSeq) continue
                val opBytes = storage.getBytes("devices/$peerId/${entry.file}") ?: continue
                toApply += DeltaCodec.decodeGzipJsonl(opBytes, json).filter { it.seq > effectiveStartSeq }
            }

            if (toApply.isNotEmpty()) {
                totalApplied += applier.applyOperations(toApply)
            }
            syncDb.setPeerCursor(
                deviceId = peerId,
                lastSeq = head.headSeq,
                lastHeadUpdatedAt = head.updatedAt,
                updatedAt = System.currentTimeMillis(),
            )
        }
        return totalApplied
    }

    /**
     * Captures existing local state on initial connection so a user connecting Device A for the first time
     * immediately publishes their categories, extension stores, library, chapter progress, and reading history.
     */
    private suspend fun seedLocalSnapshotToOutbox() {
        val now = System.currentTimeMillis()
        val deviceId = preferences.deviceId()

        // 1. Categories
        val categories = categoryRepository.getAll().filterNot { it.isSystemCategory }
        for (cat in categories) {
            syncDb.enqueueOutbox(
                entityKey = "cat:${cat.name}",
                operation = SyncOperation(
                    opId = UUID.randomUUID().toString(),
                    deviceId = deviceId,
                    timestamp = now,
                    type = SyncOpType.CATEGORY_UPSERT,
                    categoryName = cat.name,
                    categoryOrder = cat.order,
                    categoryFlags = cat.flags,
                ),
            )
        }
        if (categories.isNotEmpty()) {
            syncDb.enqueueOutbox(
                entityKey = "cat_reorder",
                operation = SyncOperation(
                    opId = UUID.randomUUID().toString(),
                    deviceId = deviceId,
                    timestamp = now,
                    type = SyncOpType.CATEGORY_REORDER,
                    categoryNames = categories.sortedBy { it.order }.map { it.name },
                ),
            )
        }

        // 2. Extension stores
        for (store in extensionStoreRepository.getAll()) {
            syncDb.enqueueOutbox(
                entityKey = "ext:${store.indexUrl}",
                operation = SyncOperation(
                    opId = UUID.randomUUID().toString(),
                    deviceId = deviceId,
                    timestamp = now,
                    type = SyncOpType.EXTENSION_STORE_UPSERT,
                    extensionStoreUrl = store.indexUrl,
                    extensionStoreName = store.name,
                ),
            )
        }

        // 3. Favorites & their categories
        val favorites = mangaRepository.getFavorites()
        val catsByManga = if (favorites.isNotEmpty()) {
            categoryRepository.getCategoriesByMangaIds(favorites.map { it.id })
        } else {
            emptyMap()
        }
        val trackedMangas = linkedMapOf<Long, tachiyomi.domain.manga.model.Manga>()
        for (manga in favorites) {
            trackedMangas[manga.id] = manga
            val ref = manga.toRef()
            syncDb.enqueueOutbox(
                entityKey = "fav:${ref.key()}",
                operation = SyncOperation(
                    opId = UUID.randomUUID().toString(),
                    deviceId = deviceId,
                    timestamp = manga.favoriteAt?.toEpochMilliseconds() ?: now,
                    type = SyncOpType.MANGA_FAVORITE,
                    manga = ref,
                    mangaMeta = manga.toMeta(),
                    favorite = true,
                    favoriteAtMs = manga.favoriteAt?.toEpochMilliseconds() ?: now,
                ),
            )
            val names = catsByManga[manga.id].orEmpty().filterNot { it.isSystemCategory }.map { it.name }
            if (names.isNotEmpty()) {
                syncDb.enqueueOutbox(
                    entityKey = "mcats:${ref.key()}",
                    operation = SyncOperation(
                        opId = UUID.randomUUID().toString(),
                        deviceId = deviceId,
                        timestamp = now,
                        type = SyncOpType.MANGA_CATEGORIES,
                        manga = ref,
                        mangaMeta = manga.toMeta(),
                        categoryNames = names,
                    ),
                )
            }
        }

        // Also include read manga not in library so history + progress sync across devices
        for (manga in mangaRepository.getReadMangaNotInLibrary()) {
            trackedMangas.putIfAbsent(manga.id, manga)
        }

        // 4. Chapter progress & reading history
        val mangaIds = trackedMangas.keys.toList()
        if (mangaIds.isEmpty()) return
        val chaptersByManga = chapterRepository.getChaptersByMangaIds(mangaIds)
        val historiesByManga = historyRepository.getHistoryByMangaIds(mangaIds)

        for ((mangaId, manga) in trackedMangas) {
            val ref = manga.toRef()
            val meta = manga.toMeta()
            val chapters = chaptersByManga[mangaId].orEmpty()
            val chaptersById = chapters.associateBy { it.id }

            for (ch in chapters) {
                if (!ch.read && !ch.bookmark && ch.lastPageRead <= 0) continue
                syncDb.enqueueOutbox(
                    entityKey = "chapter:${ref.key()}|${ch.url}",
                    operation = SyncOperation(
                        opId = UUID.randomUUID().toString(),
                        deviceId = deviceId,
                        timestamp = now,
                        type = SyncOpType.CHAPTER_PROGRESS,
                        manga = ref,
                        mangaMeta = meta,
                        chapter = ch.toMeta(),
                        read = ch.read,
                        bookmark = ch.bookmark,
                        lastPageRead = ch.lastPageRead,
                    ),
                )
            }

            for (history in historiesByManga[mangaId].orEmpty()) {
                val readAtMs = history.readAt?.toEpochMilliseconds() ?: continue
                val ch = chaptersById[history.chapterId] ?: continue
                syncDb.enqueueOutbox(
                    entityKey = "history:${ref.key()}|${ch.url}",
                    operation = SyncOperation(
                        opId = UUID.randomUUID().toString(),
                        deviceId = deviceId,
                        timestamp = readAtMs,
                        type = SyncOpType.HISTORY_UPSERT,
                        manga = ref,
                        mangaMeta = meta,
                        chapter = ch.toMeta(),
                        readAtMs = readAtMs,
                        readDurationMs = history.readDuration,
                    ),
                )
            }
        }
    }

    companion object {
        const val COMPACTION_FILE_THRESHOLD = 25
        const val COMPACTION_OPS_THRESHOLD = 200
        private const val CONTENT_TYPE_JSON = "application/json; charset=utf-8"
        private const val CONTENT_TYPE_GZIP = "application/gzip"
    }
}
