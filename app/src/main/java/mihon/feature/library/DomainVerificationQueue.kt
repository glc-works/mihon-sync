package mihon.feature.library

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
data class PendingDomainVerification(
    val domain: String,
    val sampleUrl: String,
    val sourceId: Long,
    val sourceName: String,
    val affectedMangaIds: List<Long>,
    val affectedTitles: List<String>,
    val detectedAtMs: Long,
)

/**
 * User-driven Guided Per-Domain WebView Verification Queue (issue #26).
 *
 * Strictly uses the standard visible Android WebView for manual user verification:
 * - Zero automated CAPTCHA/anti-bot solving or bypassing.
 * - Multiple failed titles from the same domain collapse into a single actionable domain entry.
 * - Once the user completes verification in the visible WebView and closes it, calling
 *   [markVerifiedAndConsumeMangaIds] removes the domain and returns the exact paused manga IDs
 *   for targeted 1-tap retry.
 */
@Inject
@SingleIn(AppScope::class)
class DomainVerificationQueue {

    private val lock = Any()
    private val entries = linkedMapOf<String, PendingDomainVerification>()

    private val _pendingDomains = MutableStateFlow<List<PendingDomainVerification>>(emptyList())
    val pendingDomains: StateFlow<List<PendingDomainVerification>> = _pendingDomains.asStateFlow()

    fun enqueue(
        sourceId: Long,
        sourceName: String,
        url: String,
        mangaId: Long,
        mangaTitle: String,
        nowMs: Long = System.currentTimeMillis(),
    ): PendingDomainVerification? {
        val domain = extractNormalizedDomain(url) ?: return null
        val safeUrl = sanitizeWebViewUrl(url) ?: return null
        synchronized(lock) {
            val existing = entries[domain]
            val updated = if (existing == null) {
                PendingDomainVerification(
                    domain = domain,
                    sampleUrl = safeUrl,
                    sourceId = sourceId,
                    sourceName = sourceName,
                    affectedMangaIds = listOf(mangaId),
                    affectedTitles = listOf(mangaTitle),
                    detectedAtMs = nowMs,
                )
            } else {
                val ids = (existing.affectedMangaIds + mangaId).distinct()
                val titles = (existing.affectedTitles + mangaTitle).distinct()
                existing.copy(
                    affectedMangaIds = ids,
                    affectedTitles = titles,
                    detectedAtMs = maxOf(existing.detectedAtMs, nowMs),
                )
            }
            entries[domain] = updated
            _pendingDomains.value = entries.values.toList()
            return updated
        }
    }

    /**
     * Marks [domain] as verified after the user manually finishes interactive WebView verification,
     * removing it from the queue and returning the affected manga IDs to retry.
     */
    fun markVerifiedAndConsumeMangaIds(domain: String): List<Long> {
        val normalized = domain.trim().lowercase()
        synchronized(lock) {
            val removed = entries.remove(normalized) ?: return emptyList()
            _pendingDomains.value = entries.values.toList()
            return removed.affectedMangaIds
        }
    }

    fun dismiss(domain: String) {
        val normalized = domain.trim().lowercase()
        synchronized(lock) {
            if (entries.remove(normalized) != null) {
                _pendingDomains.value = entries.values.toList()
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            _pendingDomains.value = emptyList()
        }
    }

    companion object {
        fun extractNormalizedDomain(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return null
            val candidate = if ("://" in trimmed) trimmed else "https://$trimmed"
            val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.trim()?.lowercase()?.removePrefix("www.") ?: return null
            return host.takeIf { it.isNotEmpty() && !it.any(Char::isWhitespace) }
        }

        fun sanitizeWebViewUrl(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            val candidate = if ("://" in trimmed) trimmed else "https://$trimmed"
            val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null
            return candidate
        }
    }
}
