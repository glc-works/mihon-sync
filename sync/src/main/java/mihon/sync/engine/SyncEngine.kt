package mihon.sync.engine

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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

    suspend fun syncNow(
        storageOverride: SyncRemoteStorage? = null,
        onProgress: (String) -> Unit = {},
    ): SyncCycleResult =
        withContext(Dispatchers.IO) {
            syncMutex.withLock {
                val storage = storageOverride ?: storageFactory.currentStorage()
                    ?: error("Sync storage is not configured")

                eventRecorder.flushPending()

                // First-time connect: pull peers first, then seed existing local library/history/repos once.
                val needsBootstrap = syncDb.getMeta(SyncStateDatabase.META_BOOTSTRAPPED) != "1"
                val pulledFirst = pullPeers(storage, onProgress)
                if (needsBootstrap) {
                    seedLocalSnapshotToOutbox(onProgress)
                    syncDb.setMeta(SyncStateDatabase.META_BOOTSTRAPPED, "1")
                }

                val (pushedOps, compacted) = pushLocalOutbox(storage, onProgress)
                val pulledAfter = if (needsBootstrap) 0 else pullPeers(storage, onProgress)
                preferences.lastSyncAtMs.set(System.currentTimeMillis())

                SyncCycleResult(
                    pushedOps = pushedOps,
                    pulledOps = pulledFirst + pulledAfter,
                    compacted = compacted,
                )
            }
        }

    suspend fun reseedLocalState(onProgress: (String) -> Unit = {}) = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            seedLocalSnapshotToOutbox(onProgress)
            syncDb.setMeta(SyncStateDatabase.META_BOOTSTRAPPED, "1")
        }
    }

    private suspend fun pushLocalOutbox(
        storage: SyncRemoteStorage,
        onProgress: (String) -> Unit,
    ): Pair<Int, Boolean> {
        val pendingCount = syncDb.getPendingOutboxCount()
        if (pendingCount == 0) return 0 to false

        val deviceId = preferences.deviceId()
        val deviceDir = "devices/$deviceId"
        val opsDir = "$deviceDir/ops"
        storage.ensureDirectory(opsDir)

        val existingEntries = syncDb.getLocalOpFiles().toMutableList()
        val uncompactedOpsAfterPush = existingEntries.sumOf { it.count } + pendingCount

        // Large backlog (initial bootstrap, backup restore, or compaction threshold hit): publish one
        // compacted snapshot directly instead of uploading dozens of op batches and compacting repeatedly.
        if (pendingCount >= COMPACTION_OPS_THRESHOLD ||
            existingEntries.size + 1 >= COMPACTION_FILE_THRESHOLD ||
            uncompactedOpsAfterPush >= COMPACTION_OPS_THRESHOLD
        ) {
            onProgress("Uploading $pendingCount changes…")
            val allOps = syncDb.getAllOutbox()
            if (allOps.isEmpty()) return 0 to false
            val endSeq = allOps.last().seq
            val compactedOps = DeltaCodec.compactOperations(allOps)
            val newSnapshotName = "snapshot-${endSeq.toString().padStart(8, '0')}.jsonl.gz"
            val newSnapshotBytes = DeltaCodec.encodeGzipJsonl(compactedOps, json)
            storage.putBytes("$deviceDir/$newSnapshotName", newSnapshotBytes, CONTENT_TYPE_GZIP)

            val oldSnapshot = syncDb.getMeta(SyncStateDatabase.META_SNAPSHOT_FILE)
            val obsoleteOpFiles = existingEntries.map { it.file }
            existingEntries.clear()

            writeHead(storage, deviceDir, endSeq, endSeq, newSnapshotName, existingEntries)
            syncDb.setMeta(SyncStateDatabase.META_SNAPSHOT_SEQ, endSeq.toString())
            syncDb.setMeta(SyncStateDatabase.META_SNAPSHOT_FILE, newSnapshotName)
            syncDb.setLocalOpFiles(existingEntries)
            syncDb.setMeta(SyncStateDatabase.META_HEAD_SEQ, endSeq.toString())
            syncDb.markOutboxPushed(endSeq, System.currentTimeMillis())

            // Clean up old op batches and previous snapshot after head.json points to the new snapshot.
            obsoleteOpFiles.forEach { rel -> runCatching { storage.delete("$deviceDir/$rel") } }
            if (oldSnapshot != null && oldSnapshot != newSnapshotName) {
                runCatching { storage.delete("$deviceDir/$oldSnapshot") }
            }
            return pendingCount to true
        }

        // Fast incremental path: small delta (< COMPACTION_OPS_THRESHOLD) uploaded as a single tiny gzip file.
        onProgress("Uploading $pendingCount changes…")
        val pending = syncDb.getPendingOutbox(limit = OUTBOX_BATCH_SIZE)
        if (pending.isEmpty()) return 0 to false

        val operations = pending.map { it.operation }
        val startSeq = pending.first().seq
        val endSeq = pending.last().seq
        val fileName = "${startSeq.toString().padStart(8, '0')}-${endSeq.toString().padStart(8, '0')}.jsonl.gz"
        val opFilePath = "$opsDir/$fileName"
        val encoded = DeltaCodec.encodeGzipJsonl(operations, json)
        storage.putBytes(opFilePath, encoded, CONTENT_TYPE_GZIP)

        existingEntries += OpFileEntry(
            file = "ops/$fileName",
            startSeq = startSeq,
            endSeq = endSeq,
            count = operations.size,
        )

        val snapshotSeq = syncDb.getMeta(SyncStateDatabase.META_SNAPSHOT_SEQ)?.toLongOrNull() ?: 0L
        val snapshotFile = syncDb.getMeta(SyncStateDatabase.META_SNAPSHOT_FILE)

        writeHead(storage, deviceDir, endSeq, snapshotSeq, snapshotFile, existingEntries)
        syncDb.setLocalOpFiles(existingEntries)
        syncDb.setMeta(SyncStateDatabase.META_HEAD_SEQ, endSeq.toString())
        syncDb.markOutboxPushed(endSeq, System.currentTimeMillis())

        return operations.size to false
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

    private suspend fun pullPeers(
        storage: SyncRemoteStorage,
        onProgress: (String) -> Unit,
    ): Int {
        onProgress("Checking remote devices…")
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

            syncDb.setPeerName(peerId, head.deviceName)

            val cursor = syncDb.getPeerCursor(peerId)
            val lastSeenSeq = cursor?.lastSeq ?: 0L
            if (head.headSeq <= lastSeenSeq) continue

            onProgress("Downloading from ${head.deviceName}…")
            val toApply = mutableListOf<SyncOperation>()
            var effectiveStartSeq = lastSeenSeq

            // If the peer compacted beyond what we've seen, hydrate from its snapshot first.
            if (head.snapshotFile != null && head.snapshotSeq > lastSeenSeq) {
                val snapBytes = storage.getBytes("devices/$peerId/${head.snapshotFile}")
                if (snapBytes != null) {
                    val decoded = runCatching { DeltaCodec.decodeGzipJsonl(snapBytes, json) }
                        .onFailure { e ->
                            logcat(LogPriority.WARN, e) {
                                "Skipping corrupt snapshot ${head.snapshotFile} for peer $peerId"
                            }
                        }
                        .getOrNull()
                    if (decoded != null) {
                        toApply += decoded
                        effectiveStartSeq = head.snapshotSeq
                    }
                }
            }

            for (entry in head.opFiles.sortedBy { it.startSeq }) {
                if (entry.endSeq <= effectiveStartSeq) continue
                val opBytes = storage.getBytes("devices/$peerId/${entry.file}") ?: continue
                val decoded = runCatching { DeltaCodec.decodeGzipJsonl(opBytes, json) }
                    .onFailure { e ->
                        logcat(LogPriority.WARN, e) { "Skipping corrupt op file ${entry.file} for peer $peerId" }
                    }
                    .getOrNull() ?: continue
                toApply += decoded.filter { it.seq > effectiveStartSeq }
            }

            if (toApply.isNotEmpty()) {
                totalApplied += applier.applyOperations(toApply) { done, total ->
                    onProgress("Applying $done / $total changes…")
                }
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
    private suspend fun seedLocalSnapshotToOutbox(onProgress: (String) -> Unit) {
        onProgress("Scanning local library…")
        val now = System.currentTimeMillis()
        val deviceId = preferences.deviceId()
        val batch = ArrayList<Pair<String, SyncOperation>>(SEED_TX_BATCH_SIZE)
        var totalQueued = 0

        suspend fun flushBatch() {
            if (batch.isEmpty()) return
            syncDb.enqueueOutboxBatch(batch)
            totalQueued += batch.size
            batch.clear()
            onProgress("Prepared $totalQueued local changes…")
        }

        suspend fun queue(entityKey: String, op: SyncOperation) {
            batch += entityKey to op
            if (batch.size >= SEED_TX_BATCH_SIZE) {
                flushBatch()
            }
        }

        // 1. Categories
        val categories = categoryRepository.getAll().filterNot { it.isSystemCategory }
        for (cat in categories) {
            queue(
                entityKey = "cat:${cat.name}",
                op = SyncOperation(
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
            queue(
                entityKey = "cat_reorder",
                op = SyncOperation(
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
            queue(
                entityKey = "ext:${store.indexUrl}",
                op = SyncOperation(
                    opId = UUID.randomUUID().toString(),
                    deviceId = deviceId,
                    timestamp = now,
                    type = SyncOpType.EXTENSION_STORE_UPSERT,
                    extensionStoreUrl = store.indexUrl,
                    extensionStoreName = store.name,
                ),
            )
        }

        // 3. Favorites & their categories (chunked to stay safely under SQLite's bind variable limit)
        val favorites = mangaRepository.getFavorites()
        val catsByManga = buildMap {
            for (chunk in favorites.map { it.id }.chunked(SQLITE_IN_CHUNK_SIZE)) {
                putAll(categoryRepository.getCategoriesByMangaIds(chunk))
            }
        }
        val trackedMangas = linkedMapOf<Long, tachiyomi.domain.manga.model.Manga>()
        for (manga in favorites) {
            trackedMangas[manga.id] = manga
            val ref = manga.toRef()
            queue(
                entityKey = "fav:${ref.key()}",
                op = SyncOperation(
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
                queue(
                    entityKey = "mcats:${ref.key()}",
                    op = SyncOperation(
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

        // 4. Chapter progress & reading history (chunked to avoid SQLITE_MAX_VARIABLE_NUMBER crashes)
        val mangaIds = trackedMangas.keys.toList()
        if (mangaIds.isEmpty()) {
            flushBatch()
            return
        }

        for (chunk in mangaIds.chunked(SQLITE_IN_CHUNK_SIZE)) {
            val chaptersByManga = chapterRepository.getChaptersByMangaIds(chunk)
            val historiesByManga = historyRepository.getHistoryByMangaIds(chunk)

            for (mangaId in chunk) {
                val manga = trackedMangas[mangaId] ?: continue
                val ref = manga.toRef()
                val meta = manga.toMeta()
                val chapters = chaptersByManga[mangaId].orEmpty()
                val chaptersById = chapters.associateBy { it.id }

                for (ch in chapters) {
                    if (!ch.read && !ch.bookmark && ch.lastPageRead <= 0) continue
                    queue(
                        entityKey = "chapter:${ref.key()}|${ch.url}",
                        op = SyncOperation(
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
                    queue(
                        entityKey = "history:${ref.key()}|${ch.url}",
                        op = SyncOperation(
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
        flushBatch()
    }

    companion object {
        const val COMPACTION_FILE_THRESHOLD = 25
        const val COMPACTION_OPS_THRESHOLD = 200
        const val SQLITE_IN_CHUNK_SIZE = 500
        const val OUTBOX_BATCH_SIZE = 500
        private const val SEED_TX_BATCH_SIZE = 1_000
        private const val CONTENT_TYPE_JSON = "application/json; charset=utf-8"
        private const val CONTENT_TYPE_GZIP = "application/gzip"
    }
}
