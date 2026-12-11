package mihon.feature.common

import android.os.Build
import android.view.HapticFeedbackConstants
import eu.kanade.tachiyomi.data.updater.AppUpdateErrorKind
import eu.kanade.tachiyomi.data.updater.AppUpdateResumePolicy
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.EOFException
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class WaveDCraftAndSearchTest {

    @Test
    fun `ReducedMotionPolicy treats zero or negative animator scale as reduced motion`() {
        assertTrue(ReducedMotionPolicy.isReducedMotion(0f))
        assertTrue(ReducedMotionPolicy.isReducedMotion(-1f))
        assertFalse(ReducedMotionPolicy.isReducedMotion(0.5f))
        assertFalse(ReducedMotionPolicy.isReducedMotion(1f))
        assertFalse(ReducedMotionPolicy.isReducedMotion(2f))
    }

    @Test
    fun `MihonHapticsPolicy maps modern API 30+ constants and graceful fallbacks`() {
        assertEquals(
            HapticFeedbackConstants.CLOCK_TICK,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.CHIP_TOGGLE, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.CLOCK_TICK,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.SNAP, Build.VERSION_CODES.Q),
        )
        assertEquals(
            HapticFeedbackConstants.CONTEXT_CLICK,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.ACTION_CONFIRM, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.CONFIRM,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.SUCCESS, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.CONTEXT_CLICK,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.SUCCESS, Build.VERSION_CODES.Q),
        )
        assertEquals(
            HapticFeedbackConstants.REJECT,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.DESTRUCTIVE, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.LONG_PRESS,
            MihonHapticsPolicy.feedbackConstant(MihonHapticKind.DESTRUCTIVE, Build.VERSION_CODES.Q),
        )
    }

    @Test
    fun `AppUpdateResumePolicy computes Range header, partial total bytes, and truncation accurately`() {
        assertNull(AppUpdateResumePolicy.rangeHeaderFor(0L))
        assertEquals("bytes=1024-", AppUpdateResumePolicy.rangeHeaderFor(1024L))

        assertEquals(
            40_000_000L,
            AppUpdateResumePolicy.resolveTotalBytes(
                httpCode = HttpURLConnection.HTTP_PARTIAL,
                existingBytes = 15_000_000L,
                contentLength = 25_000_000L,
            ),
        )
        assertEquals(
            40_000_000L,
            AppUpdateResumePolicy.resolveTotalBytes(
                httpCode = HttpURLConnection.HTTP_OK,
                existingBytes = 15_000_000L,
                contentLength = 40_000_000L,
            ),
        )
        assertEquals(
            -1L,
            AppUpdateResumePolicy.resolveTotalBytes(
                httpCode = HttpURLConnection.HTTP_OK,
                existingBytes = 0L,
                contentLength = -1L,
            ),
        )

        assertTrue(AppUpdateResumePolicy.isTruncated(writtenBytes = 999L, expectedTotalBytes = 1000L))
        assertFalse(AppUpdateResumePolicy.isTruncated(writtenBytes = 1000L, expectedTotalBytes = 1000L))
        assertFalse(AppUpdateResumePolicy.isTruncated(writtenBytes = 500L, expectedTotalBytes = -1L))
    }

    @Test
    fun `AppUpdateResumePolicy classifies EOF, timeout, DNS errors and HTTP1 fallback`() {
        val eof = EOFException("unexpected end of stream")
        assertTrue(AppUpdateResumePolicy.isTransientNetworkError(eof))
        assertTrue(AppUpdateResumePolicy.shouldFallbackToHttp1(eof))
        assertEquals(AppUpdateErrorKind.INTERRUPTED_EOF, AppUpdateResumePolicy.classifyError(eof))

        val proto = ProtocolException("unexpected end of stream")
        assertTrue(AppUpdateResumePolicy.shouldFallbackToHttp1(proto))
        assertEquals(AppUpdateErrorKind.INTERRUPTED_EOF, AppUpdateResumePolicy.classifyError(proto))

        assertEquals(
            AppUpdateErrorKind.TIMEOUT,
            AppUpdateResumePolicy.classifyError(SocketTimeoutException("read timed out")),
        )
        assertEquals(
            AppUpdateErrorKind.NO_INTERNET,
            AppUpdateResumePolicy.classifyError(UnknownHostException("github.com")),
        )
        assertFalse(AppUpdateResumePolicy.isTransientNetworkError(CancellationException("cancelled")))
        assertEquals(1_500L, AppUpdateResumePolicy.retryDelayMs(1))
        assertEquals(3_000L, AppUpdateResumePolicy.retryDelayMs(2))
    }
}
