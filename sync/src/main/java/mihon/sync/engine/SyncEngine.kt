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
import mihon.sync.crypto.E2ePassphraseRequiredException
import mihon.sync.crypto.SyncE2eCipher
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
import java.security.GeneralSecurityException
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
 * Custom private profiles sync under `profiles/<profile_id>/devices/<device_id>/` and optionally encrypt
 * payloads with [SyncE2eCipher] (`.jsonl.gz.mse2`).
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
    private val profileScopeHolder: SyncProfileScopeHolder = SyncProfileScopeHolder(),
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

                val scope = profileScopeHolder.currentScope()
                if (!scope.isDefault) {
                    val pulled = pullPeers(storage, scope, onProgress)
                    val refreshedScope = profileScopeHolder.currentScope()
                    val pushScope = if (refreshedScope.profileId == scope.profileId) refreshedScope else scope
                    val pushed = pushCustomProfileSnapshot(storage, pushScope, onProgress)
                    preferences.lastSyncAtMs.set(System.currentTimeMillis())
                    return@withLock SyncCycleResult(
                        pushedOps = pushed,
                        pulledOps = pulled,
                        compacted = pushed > 0,
                    )
                }

                eventRecorder.flushPending()

                // First-time connect: pull peers first, then seed existing local library/history/repos once.
                val needsBootstrap = syncDb.getMeta(SyncStateDatabase.META_BOOTSTRAPPED) != "1"
                val pulledFirst = pullPeers(storage, scope, onProgress)
                if (needsBootstrap) {
                    seedLocalSnapshotToOutbox(scope, onProgress)
                    syncDb.setMeta(SyncStateDatabase.META_BOOTSTRAPPED, "1")
                }

                val (pushedOps, compacted) = pushLocalOutbox(storage, scope, onProgress)
                val pulledAfter = if (needsBootstrap) 0 else pullPeers(storage, scope, onProgress)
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
            val scope = profileScopeHolder.currentScope()
            if (scope.isDefault) {
                seedLocalSnapshotToOutbox(scope, onProgress)
                syncDb.setMeta(SyncStateDatabase.META_BOOTSTRAPPED, "1")
            }
        }
    }

    private suspend fun pushCustomProfileSnapshot(
        storage: SyncRemoteStorage,
        scope: SyncProfileScope,
        onProgress: (String) -> Unit,
    ): Int {
        onProgress("Preparing ${scope.displayName} snapshot…")
        val deviceId = preferences.deviceId()
        val deviceDir = "${scope.devicesPrefix}/$deviceId"
        storage.ensureDirectory(deviceDir)

        val scopedOps = collectScopedSnapshotOps(scope)
        val seqMetaKey = "profile:${scope.profileId}:head_seq"
        val snapMetaKey = "profile:${scope.profileId}:snapshot_file"
        val nextSeq = (syncDb.getMeta(seqMetaKey)?.toLongOrNull() ?: 0L) + 1L

        val sequencedOps = scopedOps.mapIndexed { idx, (_, op) ->
            op.copy(seq = idx + 1L)
        }
        val compactedOps = DeltaCodec.compactOperations(sequencedOps)
        val gzipBytes = DeltaCodec.encodeGzipJsonl(compactedOps, json)

        val passphrase = scope.e2ePassphrase?.takeIf { it.isNotEmpty() }
        val wireBytes: ByteArray
        val snapshotName: String
        val contentType: String
        if (passphrase != null) {
            wireBytes = SyncE2eCipher.encrypt(passphrase, gzipBytes)
            snapshotName = "snapshot-${nextSeq.toString().padStart(8, '0')}.jsonl.gz.mse2"
            contentType = CONTENT_TYPE_OCTET_STREAM
        } else {
            wireBytes = gzipBytes
            snapshotName = "snapshot-${nextSeq.toString().padStart(8, '0')}.jsonl.gz"
            contentType = CONTENT_TYPE_GZIP
        }

        onProgress("Uploading ${compactedOps.size} changes (${scope.displayName})…")
        storage.putBytes("$deviceDir/$snapshotName", wireBytes, contentType)

        val oldSnapshot = syncDb.getMeta(snapMetaKey)
        writeHead(storage, deviceDir, nextSeq, nextSeq, snapshotName, emptyList())
        syncDb.setMeta(seqMetaKey, nextSeq.toString())
        syncDb.setMeta(snapMetaKey, snapshotName)

        if (oldSnapshot != null && oldSnapshot != snapshotName) {
            runCatching { storage.delete("$deviceDir/$oldSnapshot") }
        }
        return compactedOps.size
    }

    private suspend fun excludedMangaKeysAndCategories(scope: SyncProfileScope): Pair<Set<String>, Set<String>> {
        if (!scope.isDefault || scope.claimedCustomCategoryIds.isEmpty()) {
            return emptySet<String>() to emptySet()
        }
        val claimedIds = scope.claimedCustomCategoryIds
        val excludedCategoryNames = categoryRepository.getAll()
            .filter { it.id in claimedIds }
            .mapTo(HashSet()) { it.name }
        val favorites = mangaRepository.getFavorites()
        val catsByManga = buildMap {
            for (chunk in favorites.map { it.id }.chunked(SQLITE_IN_CHUNK_SIZE)) {
                putAll(categoryRepository.getCategoriesByMangaIds(chunk))
            }
        }
        val excludedMangaKeys = buildSet {
            for (manga in favorites) {
                val catIds = catsByManga[manga.id].orEmpty().map { it.id }
                if (!scope.isMangaInScope(catIds)) {
                    add(manga.toRef().key())
                }
            }
        }
        return excludedMangaKeys to excludedCategoryNames
    }

    private fun filterDefaultOutboxOps(
        ops: List<SyncOperation>,
        excludedMangaKeys: Set<String>,
        excludedCategoryNames: Set<String>,
    ): List<SyncOperation> {
        if (excludedMangaKeys.isEmpty() && excludedCategoryNames.isEmpty()) return ops
        return ops.mapNotNull { op ->
            if (op.manga != null && op.manga.key() in excludedMangaKeys) return@mapNotNull null
            if (op.targetManga != null && op.targetManga.key() in excludedMangaKeys) return@mapNotNull null
            if (op.categoryName != null && op.categoryName in excludedCategoryNames) return@mapNotNull null
            if (op.categoryNames != null) {
                val filteredNames = op.categoryNames.filterNot { it in excludedCategoryNames }
                op.copy(categoryNames = filteredNames)
            } else {
                op
            }
        }
    }

    private suspend fun pushLocalOutbox(
        storage: SyncRemoteStorage,
        scope: SyncProfileScope,
        onProgress: (String) -> Unit,
    ): Pair<Int, Boolean> {
        val pendingCount = syncDb.getPendingOutboxCount()
        if (pendingCount == 0) return 0 to false

        val deviceId = preferences.deviceId()
        val deviceDir = "${scope.devicesPrefix}/$deviceId"
        val opsDir = "$deviceDir/ops"
        storage.ensureDirectory(opsDir)

        val (excludedMangaKeys, excludedCategoryNames) = excludedMangaKeysAndCategories(scope)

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
            val safeOps = filterDefaultOutboxOps(allOps, excludedMangaKeys, excludedCategoryNames)
            val compactedOps = DeltaCodec.compactOperations(safeOps)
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

        val operations = filterDefaultOutboxOps(
            pending.map { it.operation },
            excludedMangaKeys,
            excludedCategoryNames,
        )
        val startSeq = pending.first().seq
        val endSeq = pending.last().seq
        if (operations.isEmpty()) {
            syncDb.markOutboxPushed(endSeq, System.currentTimeMillis())
            return 0 to false
        }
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

    private fun decodeWirePayload(rawBytes: ByteArray, fileName: String, scope: SyncProfileScope): List<SyncOperation> {
        val isEncrypted = fileName.endsWith(".mse2") || SyncE2eCipher.isMse2Envelope(rawBytes)
        val gzipBytes = if (isEncrypted) {
            val passphrase = scope.e2ePassphrase?.takeIf { it.isNotEmpty() }
                ?: throw E2ePassphraseRequiredException(
                    "Encrypted sync snapshot ($fileName) requires an E2E passphrase on this profile",
                )
            SyncE2eCipher.decrypt(passphrase, rawBytes)
        } else {
            rawBytes
        }
        return DeltaCodec.decodeGzipJsonl(gzipBytes, json)
    }

    private suspend fun pullPeers(
        storage: SyncRemoteStorage,
        scope: SyncProfileScope,
        onProgress: (String) -> Unit,
    ): Int {
        onProgress("Checking remote devices…")
        val ownDeviceId = preferences.deviceId()
        val devicesRoot = scope.devicesPrefix
        val peerDirs = storage.listDirectories(devicesRoot).filter { it != ownDeviceId }
        var totalApplied = 0

        for (peerId in peerDirs) {
            val headBytes = storage.getBytes("$devicesRoot/$peerId/head.json") ?: continue
            val head = runCatching {
                json.decodeFromString(DeviceHead.serializer(), headBytes.toString(Charsets.UTF_8))
            }.onFailure { e ->
                logcat(LogPriority.WARN, e) { "Skipping unreadable head.json for peer $peerId" }
            }.getOrNull() ?: continue

            val cursorKey = if (scope.isDefault) peerId else "${scope.profileId}:$peerId"
            syncDb.setPeerName(cursorKey, head.deviceName)

            val cursor = syncDb.getPeerCursor(cursorKey)
            val lastSeenSeq = cursor?.lastSeq ?: 0L
            if (head.headSeq <= lastSeenSeq) continue

            onProgress("Downloading from ${head.deviceName}…")
            val toApply = mutableListOf<SyncOperation>()
            var effectiveStartSeq = lastSeenSeq
            var hadCryptoFailure = false

            // If the peer compacted beyond what we've seen, hydrate from its snapshot first.
            if (head.snapshotFile != null && head.snapshotSeq > lastSeenSeq) {
                val snapBytes = storage.getBytes("$devicesRoot/$peerId/${head.snapshotFile}")
                if (snapBytes != null) {
                    val decoded = runCatching { decodeWirePayload(snapBytes, head.snapshotFile, scope) }
                        .onFailure { e ->
                            if (e is GeneralSecurityException) hadCryptoFailure = true
                            logcat(LogPriority.WARN, e) {
                                "Skipping unreadable snapshot ${head.snapshotFile} for peer $peerId"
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
                val opBytes = storage.getBytes("$devicesRoot/$peerId/${entry.file}") ?: continue
                val decoded = runCatching { decodeWirePayload(opBytes, entry.file, scope) }
                    .onFailure { e ->
                        if (e is GeneralSecurityException) hadCryptoFailure = true
                        logcat(LogPriority.WARN, e) { "Skipping unreadable op file ${entry.file} for peer $peerId" }
                    }
                    .getOrNull() ?: continue
                toApply += decoded.filter { it.seq > effectiveStartSeq }
            }

            if (toApply.isNotEmpty()) {
                totalApplied += applier.applyOperations(toApply) { done, total ->
                    onProgress("Applying $done / $total changes…")
                }
                if (!scope.isDefault) {
                    val pulledCategoryNames = buildSet {
                        for (op in toApply) {
                            op.categoryName?.takeIf { it.isNotBlank() }?.let(::add)
                            op.categoryNames?.forEach { name ->
                                if (name.isNotBlank()) add(name)
                            }
                        }
                    }
                    if (pulledCategoryNames.isNotEmpty()) {
                        val matchedIds = categoryRepository.getAll()
                            .filter { !it.isSystemCategory && it.name in pulledCategoryNames }
                            .mapTo(HashSet()) { it.id }
                        if (matchedIds.isNotEmpty()) {
                            profileScopeHolder.notifyCategoriesPulled(scope.profileId, matchedIds)
                        }
                    }
                }
            }
            if (!hadCryptoFailure) {
                syncDb.setPeerCursor(
                    deviceId = cursorKey,
                    lastSeq = head.headSeq,
                    lastHeadUpdatedAt = head.updatedAt,
                    updatedAt = System.currentTimeMillis(),
                )
            }
        }
        return totalApplied
    }

    private suspend fun collectScopedSnapshotOps(scope: SyncProfileScope): List<Pair<String, SyncOperation>> {
        val now = System.currentTimeMillis()
        val deviceId = preferences.deviceId()
        val out = ArrayList<Pair<String, SyncOperation>>()

        // 1. Categories strictly in profile scope
        val categories = categoryRepository.getAll()
            .filter { !it.isSystemCategory && scope.isCategoryInScope(it.id) }
        for (cat in categories) {
            out += "cat:${cat.name}" to SyncOperation(
                opId = UUID.randomUUID().toString(),
                deviceId = deviceId,
                timestamp = now,
                type = SyncOpType.CATEGORY_UPSERT,
                categoryName = cat.name,
                categoryOrder = cat.order,
                categoryFlags = cat.flags,
            )
        }
        if (scope.isDefault && categories.isNotEmpty()) {
            out += "cat_reorder" to SyncOperation(
                opId = UUID.randomUUID().toString(),
                deviceId = deviceId,
                timestamp = now,
                type = SyncOpType.CATEGORY_REORDER,
                categoryNames = categories.sortedBy { it.order }.map { it.name },
            )
        }

        // 2. Extension stores (synced on Default profile only)
        if (scope.isDefault) {
            for (store in extensionStoreRepository.getAll()) {
                out += "ext:${store.indexUrl}" to SyncOperation(
                    opId = UUID.randomUUID().toString(),
                    deviceId = deviceId,
                    timestamp = now,
                    type = SyncOpType.EXTENSION_STORE_UPSERT,
                    extensionStoreUrl = store.indexUrl,
                    extensionStoreName = store.name,
                )
            }
        }

        // 3. Favorites & their categories filtered strictly to active profile scope
        val favorites = mangaRepository.getFavorites()
        val catsByManga = buildMap {
            for (chunk in favorites.map { it.id }.chunked(SQLITE_IN_CHUNK_SIZE)) {
                putAll(categoryRepository.getCategoriesByMangaIds(chunk))
            }
        }
        val trackedMangas = linkedMapOf<Long, tachiyomi.domain.manga.model.Manga>()
        for (manga in favorites) {
            val mangaCats = catsByManga[manga.id].orEmpty()
            val catIds = mangaCats.map { it.id }
            if (!scope.isMangaInScope(catIds)) continue
            trackedMangas[manga.id] = manga
            val ref = manga.toRef()
            out += "fav:${ref.key()}" to SyncOperation(
                opId = UUID.randomUUID().toString(),
                deviceId = deviceId,
                timestamp = manga.favoriteAt?.toEpochMilliseconds() ?: now,
                type = SyncOpType.MANGA_FAVORITE,
                manga = ref,
                mangaMeta = manga.toMeta(),
                favorite = true,
                favoriteAtMs = manga.favoriteAt?.toEpochMilliseconds() ?: now,
            )
            val names = mangaCats.filter { !it.isSystemCategory && scope.isCategoryInScope(it.id) }.map { it.name }
            if (names.isNotEmpty()) {
                out += "mcats:${ref.key()}" to SyncOperation(
                    opId = UUID.randomUUID().toString(),
                    deviceId = deviceId,
                    timestamp = now,
                    type = SyncOpType.MANGA_CATEGORIES,
                    manga = ref,
                    mangaMeta = manga.toMeta(),
                    categoryNames = names,
                )
            }
        }

        // Non-library read manga belong to the default profile only
        if (scope.isDefault) {
            for (manga in mangaRepository.getReadMangaNotInLibrary()) {
                trackedMangas.putIfAbsent(manga.id, manga)
            }
        }

        // 4. Chapter progress & reading history (chunked to avoid SQLITE_MAX_VARIABLE_NUMBER crashes)
        val mangaIds = trackedMangas.keys.toList()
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
                    out += "chapter:${ref.key()}|${ch.url}" to SyncOperation(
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
                    )
                }

                for (history in historiesByManga[mangaId].orEmpty()) {
                    val readAtMs = history.readAt?.toEpochMilliseconds() ?: continue
                    val ch = chaptersById[history.chapterId] ?: continue
                    out += "history:${ref.key()}|${ch.url}" to SyncOperation(
                        opId = UUID.randomUUID().toString(),
                        deviceId = deviceId,
                        timestamp = readAtMs,
                        type = SyncOpType.HISTORY_UPSERT,
                        manga = ref,
                        mangaMeta = meta,
                        chapter = ch.toMeta(),
                        readAtMs = readAtMs,
                        readDurationMs = history.readDuration,
                    )
                }
            }
        }
        return out
    }

    /**
     * Captures existing local state on initial connection so a user connecting Device A for the first time
     * immediately publishes their categories, extension stores, library, chapter progress, and reading history.
     */
    private suspend fun seedLocalSnapshotToOutbox(scope: SyncProfileScope, onProgress: (String) -> Unit) {
        onProgress("Scanning local library…")
        val ops = collectScopedSnapshotOps(scope)
        var totalQueued = 0
        for (batch in ops.chunked(SEED_TX_BATCH_SIZE)) {
            syncDb.enqueueOutboxBatch(batch)
            totalQueued += batch.size
            onProgress("Prepared $totalQueued local changes…")
        }
    }

    companion object {
        const val COMPACTION_FILE_THRESHOLD = 25
        const val COMPACTION_OPS_THRESHOLD = 200
        const val SQLITE_IN_CHUNK_SIZE = 500
        const val OUTBOX_BATCH_SIZE = 500
        private const val SEED_TX_BATCH_SIZE = 1_000
        private const val CONTENT_TYPE_JSON = "application/json; charset=utf-8"
        private const val CONTENT_TYPE_GZIP = "application/gzip"
        private const val CONTENT_TYPE_OCTET_STREAM = "application/octet-stream"
    }
}
