package mihon.feature.social

import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import mihon.sync.model.CanonicalWorkFingerprint
import mihon.sync.model.WireExternalIds
import org.junit.jupiter.api.Test

class MsyncCloudClientTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `serializes work resolve request and deserializes summary and comments cleanly`() {
        val req = CloudWorkResolveRequest(
            title = "Solo Leveling",
            author = "Chugong",
            fingerprint = CanonicalWorkFingerprint(
                normalizedTitle = "solo leveling",
                normalizedAuthor = "chugong",
                externalIds = WireExternalIds(anilist = 105398L),
                canonicalTags = listOf("action", "fantasy"),
            ),
        )
        val encoded = json.encodeToString(CloudWorkResolveRequest.serializer(), req)
        encoded.contains("\"normalizedTitle\":\"solo leveling\"") shouldBe true
        encoded.contains("\"anilist\":105398") shouldBe true

        val summary = json.decodeFromString(
            CloudWorkSummary.serializer(),
            """{"workId":"wrk_123","canonicalTitle":"Solo Leveling","averageRating":4.7,"ratingCount":84,"commentCount":12,"userRating":5}""",
        )
        summary.workId shouldBe "wrk_123"
        summary.averageRating shouldBe 4.7
        summary.userRating shouldBe 5

        val comments = json.decodeFromString(
            CloudCommentsResponse.serializer(),
            """{"comments":[{"id":"c1","workId":"wrk_123","chapterNumber":110.0,"authorHandle":"cid","body":"Peak fight!","isSpoiler":true,"createdAtMs":1700000000000}]}""",
        )
        comments.comments.size shouldBe 1
        comments.comments.first().isSpoiler shouldBe true
        comments.comments.first().chapterNumber shouldBe 110.0
    }
}
