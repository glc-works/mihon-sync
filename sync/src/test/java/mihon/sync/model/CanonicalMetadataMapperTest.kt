package mihon.sync.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track

class CanonicalMetadataMapperTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    @Test
    fun `maps tracker ids, mangadex uuid, and canonical tags into SyncMangaMetadata`() {
        val manga = Manga.create().copy(
            id = 42L,
            source = 9001L,
            url = "/manga/a1b2c3d4-e5f6-4789-abcd-0123456789ef",
            title = "Solo Leveling",
            author = "Chugong",
            genre = listOf("Aksi (123)", "Fantasi", "Dunia Lain", "Action", "Web Comic"),
        )
        val tracks = listOf(
            Track(
                id = 1L,
                mangaId = 42L,
                trackerId = CanonicalMetadataMapper.TRACKER_MYANIMELIST,
                remoteId = 121496L,
                libraryId = null,
                title = "Solo Leveling",
                lastChapterRead = 100.0,
                totalChapters = 200L,
                status = 1L,
                score = 8.5,
                remoteUrl = "",
                startDate = null,
                finishDate = null,
                private = false,
            ),
            Track(
                id = 2L,
                mangaId = 42L,
                trackerId = CanonicalMetadataMapper.TRACKER_ANILIST,
                remoteId = 105398L,
                libraryId = null,
                title = "Solo Leveling",
                lastChapterRead = 100.0,
                totalChapters = 200L,
                status = 1L,
                score = 8.5,
                remoteUrl = "",
                startDate = null,
                finishDate = null,
                private = false,
            ),
            Track(
                id = 3L,
                mangaId = 42L,
                trackerId = CanonicalMetadataMapper.TRACKER_MANGA_UPDATES,
                remoteId = 151349L,
                libraryId = null,
                title = "Solo Leveling",
                lastChapterRead = 100.0,
                totalChapters = 200L,
                status = 1L,
                score = 8.5,
                remoteUrl = "",
                startDate = null,
                finishDate = null,
                private = false,
            ),
        )

        val meta = CanonicalMetadataMapper.toMetadata(manga, tracks)
        assertEquals("ext:mal:121496", meta.workId)
        assertEquals(121496L, meta.externalIds?.mal)
        assertEquals(105398L, meta.externalIds?.anilist)
        assertEquals("151349", meta.externalIds?.mangaupdates)
        assertEquals("a1b2c3d4-e5f6-4789-abcd-0123456789ef", meta.externalIds?.mangadex)
        assertEquals(listOf("action", "fantasy", "isekai", "webtoon"), meta.canonicalTags)

        val encoded = json.encodeToString(SyncMangaMetadata.serializer(), meta)
        val decoded = json.decodeFromString(SyncMangaMetadata.serializer(), encoded)
        assertEquals(meta, decoded)
    }

    @Test
    fun `deserializes legacy v0_21_3_sync_14 payload without optional canonical fields`() {
        val legacyJson = """
            {
              "opId": "op-legacy-1",
              "deviceId": "dev-old",
              "seq": 7,
              "timestamp": 1700000000000,
              "type": "MANGA_FAVORITE",
              "manga": {"source": 123, "url": "/m/legacy"},
              "mangaMeta": {"title": "Legacy Title", "author": "Author"},
              "favorite": true
            }
        """.trimIndent()

        val op = json.decodeFromString(SyncOperation.serializer(), legacyJson)
        assertEquals(SyncOpType.MANGA_FAVORITE, op.type)
        assertEquals("Legacy Title", op.mangaMeta?.title)
        assertNull(op.mangaMeta?.workId)
        assertNull(op.mangaMeta?.externalIds)
        assertNull(op.mangaMeta?.canonicalTags)
    }

    @Test
    fun `round trips WORK_MERGE and WORK_SPLIT operations cleanly`() {
        val op = SyncOperation(
            opId = "op-merge-1",
            deviceId = "dev-web",
            seq = 12,
            timestamp = 1710000000000,
            type = SyncOpType.WORK_MERGE,
            manga = SyncMangaRef(source = 100L, url = "/m/a"),
            targetWorkId = "ext:mal:121496",
            sourceWorkId = "work:temp:1",
        )
        val raw = json.encodeToString(SyncOperation.serializer(), op)
        val decoded = json.decodeFromString(SyncOperation.serializer(), raw)
        assertEquals(op, decoded)
    }

    @Test
    fun `round trips canonical metadata through gzipped MSE2 encrypted private profile envelope`() {
        val manga = Manga.create().copy(
            id = 99L,
            source = 777L,
            url = "/manga/vault-title",
            title = "Private Vault Series",
            genre = listOf("Fantasi", "Aksi"),
        )
        val track = Track(
            id = 9L,
            mangaId = 99L,
            trackerId = CanonicalMetadataMapper.TRACKER_ANILIST,
            remoteId = 555123L,
            libraryId = null,
            title = "Private Vault Series",
            lastChapterRead = 10.0,
            totalChapters = 50L,
            status = 1L,
            score = 9.0,
            remoteUrl = "",
            startDate = null,
            finishDate = null,
            private = true,
        )
        val op = SyncOperation(
            opId = "op-vault-1",
            deviceId = "dev-android",
            seq = 1L,
            timestamp = 1710000001000L,
            type = SyncOpType.MANGA_FAVORITE,
            manga = SyncMangaRef(source = 777L, url = "/manga/vault-title"),
            mangaMeta = CanonicalMetadataMapper.toMetadata(manga, listOf(track)),
            favorite = true,
        )

        val gz = mihon.sync.engine.DeltaCodec.encodeGzipJsonl(listOf(op), json)
        val encrypted = mihon.sync.crypto.SyncE2eCipher.encrypt("vault-secret-pass", gz)
        val decrypted = mihon.sync.crypto.SyncE2eCipher.decrypt("vault-secret-pass", encrypted)
        val decoded = mihon.sync.engine.DeltaCodec.decodeGzipJsonl(decrypted, json)
        assertEquals(1, decoded.size)
        assertEquals("ext:al:555123", decoded[0].mangaMeta?.workId)
        assertEquals(555123L, decoded[0].mangaMeta?.externalIds?.anilist)
        assertEquals(listOf("fantasy", "action"), decoded[0].mangaMeta?.canonicalTags)
    }
}
