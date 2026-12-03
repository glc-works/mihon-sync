package mihon.sync.engine

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mihon.data.extension.repository.ExtensionStoreRepositoryImpl
import mihon.sync.config.SyncPreferences
import mihon.sync.db.SyncStateDatabase
import mihon.sync.model.DeviceHead
import mihon.sync.model.SyncBackendType
import mihon.sync.remote.SyncRemoteStorage
import mihon.sync.remote.SyncStorageFactory
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.data.category.CategoryRepositoryImpl
import tachiyomi.data.chapter.ChapterRepositoryImpl
import tachiyomi.data.history.HistoryRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Instant

class SyncEngineEndToEndTest {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private class InMemoryRemoteStorage : SyncRemoteStorage {
        val files = ConcurrentHashMap<String, ByteArray>()
        val writtenPaths = mutableListOf<String>()
        val deletedPaths = mutableListOf<String>()

        override suspend fun testConnection(): Result<Unit> = Result.success(Unit)

        override suspend fun ensureDirectory(relativePath: String) = Unit

        override suspend fun listDirectories(relativePath: String): List<String> {
            val prefix = relativePath.trim('/').let { if (it.isEmpty()) "" else "$it/" }
            return files.keys
                .filter { it.startsWith(prefix) }
                .mapNotNull { key ->
                    val rest = key.removePrefix(prefix)
                    val slash = rest.indexOf('/')
                    if (slash > 0) rest.substring(0, slash) else null
                }
                .distinct()
                .sorted()
        }

        override suspend fun getBytes(relativePath: String): ByteArray? = files[relativePath.trim('/')]

        override suspend fun putBytes(relativePath: String, bytes: ByteArray, contentType: String) {
            val clean = relativePath.trim('/')
            files[clean] = bytes
            writtenPaths += clean
        }

        override suspend fun delete(relativePath: String) {
            val clean = relativePath.trim('/')
            files.remove(clean)
            deletedPaths += clean
        }
    }

    private data class DeviceNode(
        val deviceId: String,
        val syncDb: SyncStateDatabase,
        val preferences: SyncPreferences,
        val recorder: SyncEventRecorder,
        val engine: SyncEngine,
        val mangaRepo: MangaRepositoryImpl,
        val chapterRepo: ChapterRepositoryImpl,
        val historyRepo: HistoryRepositoryImpl,
    )

    private fun TestScope.createDevice(deviceId: String): DeviceNode {
        val prefStore = InMemoryPreferenceStore(
            sequenceOf(
                InMemoryPreferenceStore.InMemoryPreference("sync_device_id", deviceId, ""),
            ),
        )
        val prefs = SyncPreferences(prefStore).apply {
            backendType.set(SyncBackendType.GLC_DRIVE)
            deviceName.set("Device $deviceId")
        }
        val syncDb = SyncStateDatabase(BundledSQLiteDriver(), ":memory:", json)
        val mangaRepo = mockk<MangaRepositoryImpl>(relaxed = true)
        val chapterRepo = mockk<ChapterRepositoryImpl>(relaxed = true)
        val historyRepo = mockk<HistoryRepositoryImpl>(relaxed = true)
        val categoryRepo = mockk<CategoryRepositoryImpl>(relaxed = true)
        val extRepo = mockk<ExtensionStoreRepositoryImpl>(relaxed = true)
        val storageFactory = mockk<SyncStorageFactory>(relaxed = true)

        val recorder = SyncEventRecorder(syncDb, prefs, backgroundScope)
        val applier = SyncApplier(syncDb, mangaRepo, chapterRepo, historyRepo, categoryRepo, extRepo)
        val engine = SyncEngine(
            syncDb = syncDb,
            preferences = prefs,
            storageFactory = storageFactory,
            eventRecorder = recorder,
            applier = applier,
            json = json,
            mangaRepository = mangaRepo,
            chapterRepository = chapterRepo,
            historyRepository = historyRepo,
            categoryRepository = categoryRepo,
            extensionStoreRepository = extRepo,
        )
        return DeviceNode(deviceId, syncDb, prefs, recorder, engine, mangaRepo, chapterRepo, historyRepo)
    }

    @Test
    fun `two devices sync via isolated per-device logs with idempotent replay`() = runTest {
        val remote = InMemoryRemoteStorage()
        val devA = createDevice("dev-a")
        val devB = createDevice("dev-b")

        val mangaA = Manga.create().copy(id = 1L, source = 42L, url = "/m/sakamoto", title = "Sakamoto Days")
        val chA = Chapter.create().copy(
            id = 10L,
            mangaId = 1L,
            url = "/c/7",
            name = "Chapter 7",
            chapterNumber = 7.0,
            read = true,
            lastPageRead = 21,
        )

        val mangaB = mangaA.copy(id = 101L)
        val chB = chA.copy(id = 201L, mangaId = 101L, read = false, lastPageRead = 0)
        coEvery { devB.mangaRepo.getMangaByUrlAndSourceId("/m/sakamoto", 42L) } returns mangaB
        coEvery { devB.chapterRepo.getChapterByUrlAndMangaId("/c/7", 101L) } returns chB

        // Device A records chapter read + history and syncs
        devA.recorder.recordChapterProgress(mangaA, chA, debounce = false)
        devA.recorder.recordHistoryUpsert(mangaA, chA, readAtMs = 1_700_000_000_000L, readDurationMs = 45_000L)
        val pushResult = devA.engine.syncNow(remote)
        pushResult.pushedOps shouldBe 2
        pushResult.pulledOps shouldBe 0
        remote.writtenPaths.all { it.startsWith("devices/dev-a/") } shouldBe true

        // Device B pulls Device A's delta without ever writing to devices/dev-a/
        val pullResult = devB.engine.syncNow(remote)
        pullResult.pulledOps shouldBe 2
        remote.writtenPaths.none { it.startsWith("devices/dev-b/") && it.contains("ops/") } shouldBe true
        coVerify(exactly = 1) {
            devB.chapterRepo.update(
                match {
                    it.id == 201L && it.read == true &&
                        it.lastPageRead == 21
                },
            )
        }
        coVerify(exactly = 1) {
            devB.historyRepo.upsertHistory(
                match { it.chapterId == 201L && it.readAt == Instant.fromEpochMilliseconds(1_700_000_000_000L) },
            )
        }

        // Second sync on Device B is a no-op (cursor already at Device A's headSeq)
        val secondPull = devB.engine.syncNow(remote)
        secondPull.pulledOps shouldBe 0
        secondPull.pushedOps shouldBe 0
        devB.syncDb.getPeerNames()["dev-a"] shouldBe "Device dev-a"
        devB.syncDb.getAllPeerCursors().map { it.deviceId } shouldContainExactly listOf("dev-a")

        devA.syncDb.close()
        devB.syncDb.close()
    }

    @Test
    fun `compaction creates snapshot, deletes old op files, and hydrates fresh Device C`() = runTest {
        val remote = InMemoryRemoteStorage()
        val devA = createDevice("dev-a")
        val devC = createDevice("dev-c")

        val mangaA = Manga.create().copy(id = 1L, source = 7L, url = "/m/onepiece", title = "One Piece")
        val chA = Chapter.create().copy(
            id = 2L,
            mangaId = 1L,
            url = "/c/1100",
            name = "Chapter 1100",
            chapterNumber = 1100.0,
            read = true,
        )

        val mangaC = mangaA.copy(id = 55L)
        val chC = chA.copy(id = 66L, mangaId = 55L, read = false, lastPageRead = 0)
        coEvery { devC.mangaRepo.getMangaByUrlAndSourceId("/m/onepiece", 7L) } returns mangaC
        coEvery { devC.chapterRepo.getChapterByUrlAndMangaId("/c/1100", 55L) } returns chC

        // Push COMPACTION_FILE_THRESHOLD individual delta batches from Device A to trigger compaction
        var compacted = false
        for (i in 1..SyncEngine.COMPACTION_FILE_THRESHOLD) {
            devA.recorder.recordChapterProgress(
                manga = mangaA,
                chapter = chA.copy(lastPageRead = i),
                debounce = false,
            )
            val res = devA.engine.syncNow(remote)
            if (res.compacted) compacted = true
        }
        compacted shouldBe true

        val headBytes = remote.getBytes("devices/dev-a/head.json")
        headBytes shouldNotBe null
        val head = json.decodeFromString(DeviceHead.serializer(), headBytes!!.toString(Charsets.UTF_8))
        head.snapshotFile shouldNotBe null
        head.opFiles shouldContainExactly emptyList()
        remote.deletedPaths.size shouldBe SyncEngine.COMPACTION_FILE_THRESHOLD - 1

        // Fresh Device C joins after compaction and hydrates directly from snapshot-*.jsonl.gz
        val hydrateResult = devC.engine.syncNow(remote)
        hydrateResult.pulledOps shouldBe 1
        coVerify(exactly = 1) {
            devC.chapterRepo.update(match { it.id == 66L && it.lastPageRead == SyncEngine.COMPACTION_FILE_THRESHOLD })
        }

        devA.syncDb.close()
        devC.syncDb.close()
    }

    @Test
    fun `initial bootstrap chunks queries over 500 favorites and uploads a single compacted snapshot`() = runTest {
        val remote = InMemoryRemoteStorage()
        val devA = createDevice("dev-a")

        val totalManga = 1_050
        val favorites = (1..totalManga).map { idx ->
            Manga.create().copy(
                id = idx.toLong(),
                source = 99L,
                url = "/m/$idx",
                title = "Series $idx",
                favoriteAt = Instant.fromEpochMilliseconds(1_700_000_000_000L + idx),
            )
        }
        val observedChunkSizes = mutableListOf<Int>()
        coEvery { devA.mangaRepo.getFavorites() } returns favorites
        coEvery { devA.chapterRepo.getChaptersByMangaIds(any()) } answers {
            val ids = firstArg<List<Long>>()
            observedChunkSizes += ids.size
            emptyMap()
        }
        coEvery { devA.historyRepo.getHistoryByMangaIds(any()) } answers {
            val ids = firstArg<List<Long>>()
            observedChunkSizes += ids.size
            emptyMap()
        }

        val result = devA.engine.syncNow(remote)

        result.pushedOps shouldBe totalManga
        result.compacted shouldBe true
        // Single compacted snapshot + head.json only (no O(N^2) repeated batch/compaction uploads)
        remote.writtenPaths.size shouldBe 2
        observedChunkSizes.isNotEmpty() shouldBe true
        observedChunkSizes.all { it <= SyncEngine.SQLITE_IN_CHUNK_SIZE } shouldBe true
        devA.syncDb.getPendingOutboxCount() shouldBe 0

        devA.syncDb.close()
    }

    @Test
    fun `corrupt peer delta files are skipped without crashing sync`() = runTest {
        val remote = InMemoryRemoteStorage()
        val devB = createDevice("dev-b")

        val peerHead = DeviceHead(
            schemaVersion = DeviceHead.SCHEMA_VERSION,
            deviceId = "dev-corrupt",
            deviceName = "Broken Peer",
            headSeq = 5L,
            snapshotSeq = 2L,
            snapshotFile = "snapshot-00000002.jsonl.gz",
            opFiles = listOf(
                mihon.sync.model.OpFileEntry(
                    file = "ops/00000003-00000005.jsonl.gz",
                    startSeq = 3L,
                    endSeq = 5L,
                    count = 3,
                ),
            ),
            updatedAt = 1_700_000_000_000L,
        )
        remote.putBytes(
            "devices/dev-corrupt/head.json",
            json.encodeToString(DeviceHead.serializer(), peerHead).toByteArray(Charsets.UTF_8),
            "application/json",
        )
        remote.putBytes(
            "devices/dev-corrupt/snapshot-00000002.jsonl.gz",
            byteArrayOf(0x01, 0x02, 0x03, 0x04),
            "application/gzip",
        )
        remote.putBytes(
            "devices/dev-corrupt/ops/00000003-00000005.jsonl.gz",
            byteArrayOf(0x05, 0x06, 0x07, 0x08),
            "application/gzip",
        )

        val result = devB.engine.syncNow(remote)
        result.pulledOps shouldBe 0
        devB.syncDb.getPeerCursor("dev-corrupt")?.lastSeq shouldBe 5L

        devB.syncDb.close()
    }
}
