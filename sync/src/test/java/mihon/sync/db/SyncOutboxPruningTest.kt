package mihon.sync.db

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mihon.sync.engine.DeltaCodec
import mihon.sync.model.SyncChapterMetadata
import mihon.sync.model.SyncMangaRef
import mihon.sync.model.SyncOpType
import mihon.sync.model.SyncOperation
import org.junit.jupiter.api.Test

class SyncOutboxPruningTest {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    @Test
    fun `pruneSupersededPushedOutbox deletes superseded pushed rows and keeps compacted and unpushed`() =
        runTest {
            val db = SyncStateDatabase(BundledSQLiteDriver(), ":memory:", json)
            val manga = SyncMangaRef(1L, "/manga/solo")
            val ch = SyncChapterMetadata(url = "/ch/1", name = "Chapter 1", chapterNumber = 1.0)

            db.enqueueOutboxBatch(
                items = listOf(
                    "1:/manga/solo:/ch/1" to SyncOperation(
                        opId = "op-1",
                        deviceId = "dev-a",
                        seq = 0,
                        timestamp = 1000L,
                        type = SyncOpType.CHAPTER_PROGRESS,
                        manga = manga,
                        chapter = ch,
                        lastPageRead = 2,
                    ),
                    "1:/manga/solo:/ch/1" to SyncOperation(
                        opId = "op-2",
                        deviceId = "dev-a",
                        seq = 0,
                        timestamp = 2000L,
                        type = SyncOpType.CHAPTER_PROGRESS,
                        manga = manga,
                        chapter = ch,
                        lastPageRead = 8,
                    ),
                    "1:/manga/solo:/ch/1" to SyncOperation(
                        opId = "op-3",
                        deviceId = "dev-a",
                        seq = 0,
                        timestamp = 3000L,
                        type = SyncOpType.CHAPTER_PROGRESS,
                        manga = manga,
                        chapter = ch,
                        lastPageRead = 15,
                        read = true,
                    ),
                ),
                coalesce = false,
            )

            val beforePush = db.getAllOutbox()
            val endSeq = beforePush.last().seq
            db.markOutboxPushed(endSeq, 4000L)

            // Add a newer unpushed op after endSeq — pruning must never touch unpushed rows.
            db.enqueueOutboxBatch(
                items = listOf(
                    "1:/manga/solo" to SyncOperation(
                        opId = "op-4",
                        deviceId = "dev-a",
                        seq = 0,
                        timestamp = 5000L,
                        type = SyncOpType.MANGA_FAVORITE,
                        manga = manga,
                        favorite = true,
                    ),
                ),
                coalesce = false,
            )

            val keepSeqs = DeltaCodec.compactOperations(beforePush).mapTo(HashSet()) { it.seq }
            val pruned = db.pruneSupersededPushedOutbox(endSeq, keepSeqs)
            pruned shouldBe 2

            val remaining = db.getAllOutbox()
            remaining.map { it.opId } shouldContainExactly listOf("op-3", "op-4")
        }
}
