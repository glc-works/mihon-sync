package mihon.feature.tracking

import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TrackerAutoSyncLogicTest {

    @Test
    fun `computeTargetChapter converges local and multiple trackers to highest progress`() {
        TrackerSyncLogic.computeTargetChapter(
            localMaxRead = 42.0,
            remoteChapters = listOf(38.0, 55.5),
        ) shouldBe 55.5

        TrackerSyncLogic.computeTargetChapter(
            localMaxRead = 80.0,
            remoteChapters = listOf(65.0, 72.0),
        ) shouldBe 80.0

        TrackerSyncLogic.computeTargetChapter(
            localMaxRead = -1.0,
            remoteChapters = emptyList(),
        ) shouldBe 0.0
    }

    @Test
    fun `scoreAutoTrackCandidate matches normalized titles accurately and rejects unrelated titles`() {
        TrackerSyncLogic.scoreAutoTrackCandidate("Solo Leveling", "solo leveling!") shouldBe 1.0
        TrackerSyncLogic.scoreAutoTrackCandidate("Solo Leveling", "Solo Leveling: Arise")
            .shouldBeGreaterThanOrEqual(TrackerAutoSyncService.MIN_REVIEW_CONFIDENCE)
        TrackerSyncLogic.scoreAutoTrackCandidate("One Piece", "Vagabond")
            .shouldBeLessThan(0.35)
    }

    @Test
    fun `isAuthFailure identifies HTTP 401 and expired token errors without false positives`() {
        TrackerSyncLogic.isAuthFailure(IllegalStateException("HTTP 401 Unauthorized")) shouldBe true
        TrackerSyncLogic.isAuthFailure(RuntimeException("invalid_token from AniList")) shouldBe true
        TrackerSyncLogic.isAuthFailure(RuntimeException("Access token has expired")) shouldBe true
        TrackerSyncLogic.isAuthFailure(RuntimeException("HTTP 503 Service Unavailable")) shouldBe false
    }

    @Test
    fun `cleanSummary strips HTML tags and decodes common entities cleanly`() {
        val raw = "<i>A hunter&#039;s</i> journey.<br><br/>&quot;Arise&quot; &amp; conquer!"
        TrackerSyncLogic.cleanSummary(raw) shouldBe "A hunter's journey.\n\n\"Arise\" & conquer!"
        TrackerSyncLogic.cleanSummary(null) shouldBe ""
    }
}
