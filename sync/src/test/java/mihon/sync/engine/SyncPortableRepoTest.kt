package mihon.sync.engine

import mihon.sync.model.SyncOpType
import mihon.sync.model.SyncOperation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SyncPortableRepoTest {

    @Test
    fun `DeltaCodec compacts portable repo upsert and delete ops cleanly`() {
        val url = "https://aidoku.example/index.min.json"
        val ops = listOf(
            SyncOperation(
                opId = "1",
                deviceId = "devA",
                seq = 1L,
                timestamp = 1000L,
                type = SyncOpType.PORTABLE_REPO_UPSERT,
                portableRepoUrl = url,
                portableRepoName = "Aidoku Community",
            ),
            SyncOperation(
                opId = "2",
                deviceId = "devA",
                seq = 2L,
                timestamp = 2000L,
                type = SyncOpType.PORTABLE_REPO_DELETE,
                portableRepoUrl = url,
            ),
            SyncOperation(
                opId = "3",
                deviceId = "devA",
                seq = 3L,
                timestamp = 3000L,
                type = SyncOpType.PORTABLE_REPO_UPSERT,
                portableRepoUrl = url,
                portableRepoName = "Aidoku Community v2",
                portableRepoSigningKey = "abcd",
            ),
        )

        val compacted = DeltaCodec.compactOperations(ops)
        assertEquals(1, compacted.size)
        assertEquals(SyncOpType.PORTABLE_REPO_UPSERT, compacted.first().type)
        assertEquals("Aidoku Community v2", compacted.first().portableRepoName)
        assertEquals("abcd", compacted.first().portableRepoSigningKey)
    }
}
