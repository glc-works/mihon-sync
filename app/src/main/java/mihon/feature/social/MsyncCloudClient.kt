package mihon.feature.social

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mihon.sync.auth.GlcOidcAuthClient
import mihon.sync.config.SyncCredentialStore
import mihon.sync.config.SyncPreferences
import mihon.sync.di.SyncHttpClient
import mihon.sync.model.CanonicalWorkFingerprint
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

@Serializable
data class CloudWorkResolveRequest(
    val title: String,
    val author: String? = null,
    val fingerprint: CanonicalWorkFingerprint,
)

@Serializable
data class CloudWorkSummary(
    val workId: String,
    val canonicalTitle: String,
    val averageRating: Double = 0.0,
    val ratingCount: Int = 0,
    val commentCount: Int = 0,
    val userRating: Int? = null,
)

@Serializable
data class CloudReview(
    val workId: String,
    val authorHandle: String,
    val stars: Int,
    val review: String,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class CloudReviewsResponse(
    val reviews: List<CloudReview> = emptyList(),
)

@Serializable
data class CloudComment(
    val id: String,
    val workId: String,
    val chapterNumber: Double? = null,
    val authorHandle: String,
    val body: String,
    val isSpoiler: Boolean = false,
    val createdAtMs: Long = 0L,
)

@Serializable
data class CloudCommentsResponse(
    val comments: List<CloudComment> = emptyList(),
)

@Serializable
data class CloudRateRequest(
    val stars: Int,
    val review: String? = null,
)

@Serializable
data class CloudPostCommentRequest(
    val body: String,
    val chapterNumber: Double? = null,
    val isSpoiler: Boolean = false,
)

/**
 * Opt-in client for `glc-works/msync-cloud` canonical catalog, ratings, reviews, and
 * per-manga/chapter spoiler-tagged comments. Zero chapters or manga pages are ever transmitted.
 *
 * Security: sends ONLY short-lived GLC OIDC access JWTs (automatically refreshed via
 * [GlcOidcAuthClient.obtainFreshAccessToken]); never transmits refresh tokens or WebDAV passwords.
 */
@Inject
@SingleIn(AppScope::class)
class MsyncCloudClient(
    @SyncHttpClient private val httpClient: OkHttpClient,
    private val syncPreferences: SyncPreferences,
    private val credentialStore: SyncCredentialStore,
    private val glcOidcAuthClient: GlcOidcAuthClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun isEnabled(): Boolean = syncPreferences.communityCatalogEnabled.get()

    fun hasAuthToken(): Boolean =
        credentialStore.getSecret(SyncCredentialStore.KEY_OIDC_ACCESS_TOKEN)?.isNotBlank() == true ||
            credentialStore.getSecret(SyncCredentialStore.KEY_OIDC_REFRESH_TOKEN)?.isNotBlank() == true

    private fun baseUrl(): String? {
        val raw = syncPreferences.msyncCloudBaseUrl.get().trim().trimEnd('/').ifEmpty {
            SyncPreferences.DEFAULT_MSYNC_CLOUD_URL
        }
        return raw.takeIf {
            it.startsWith("https://") ||
                it.startsWith("http://127.0.0.1") ||
                it.startsWith("http://10.0.2.2") ||
                it.startsWith("http://localhost")
        }
    }

    private fun encodedWorkId(workId: String): String =
        URLEncoder.encode(workId, Charsets.UTF_8.name()).replace("+", "%20")

    private suspend fun executeWithAuthRetry(
        requireAuth: Boolean,
        buildRequest: (token: String?) -> Request,
    ): Pair<Int, String>? {
        val initialToken = glcOidcAuthClient.obtainFreshAccessToken(forceRefresh = false)
        if (requireAuth && initialToken == null) return null

        val first = runCatching {
            httpClient.newCall(buildRequest(initialToken)).execute().use { resp ->
                resp.code to resp.body.string()
            }
        }.getOrNull() ?: return null

        if (first.first == 401) {
            val refreshed = glcOidcAuthClient.obtainFreshAccessToken(forceRefresh = true) ?: return first
            return runCatching {
                httpClient.newCall(buildRequest(refreshed)).execute().use { resp ->
                    resp.code to resp.body.string()
                }
            }.getOrNull()
        }
        return first
    }

    suspend fun resolveWork(
        title: String,
        author: String?,
        fingerprint: CanonicalWorkFingerprint,
    ): CloudWorkSummary? {
        if (!isEnabled()) return null
        val base = baseUrl() ?: return null
        return withContext(Dispatchers.IO) {
            val payload = json.encodeToString(
                CloudWorkResolveRequest.serializer(),
                CloudWorkResolveRequest(title = title, author = author, fingerprint = fingerprint),
            )
            val (code, body) = executeWithAuthRetry(requireAuth = false) { token ->
                Request.Builder()
                    .url("$base/v1/works/resolve")
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Accept", "application/json")
                    .apply { if (token != null) header("Authorization", "Bearer $token") }
                    .build()
            } ?: return@withContext null
            if (code !in 200..299) return@withContext null
            runCatching { json.decodeFromString(CloudWorkSummary.serializer(), body) }.getOrNull()
        }
    }

    suspend fun fetchReviews(workId: String): List<CloudReview> {
        if (!isEnabled()) return emptyList()
        val base = baseUrl() ?: return emptyList()
        val safeId = encodedWorkId(workId)
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$base/v1/works/$safeId/reviews")
                    .get()
                    .header("Accept", "application/json")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching emptyList()
                    json.decodeFromString(CloudReviewsResponse.serializer(), resp.body.string()).reviews
                }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun fetchComments(workId: String, chapterNumber: Double? = null): List<CloudComment> {
        if (!isEnabled()) return emptyList()
        val base = baseUrl() ?: return emptyList()
        val safeId = encodedWorkId(workId)
        return withContext(Dispatchers.IO) {
            runCatching {
                val query = if (chapterNumber != null) "?chapter=$chapterNumber" else ""
                val req = Request.Builder()
                    .url("$base/v1/works/$safeId/comments$query")
                    .get()
                    .header("Accept", "application/json")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching emptyList()
                    json.decodeFromString(CloudCommentsResponse.serializer(), resp.body.string()).comments
                }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun submitRating(workId: String, stars: Int, review: String? = null): CloudWorkSummary? {
        if (!isEnabled()) return null
        val base = baseUrl() ?: return null
        val safeId = encodedWorkId(workId)
        val clamped = stars.coerceIn(1, 5)
        return withContext(Dispatchers.IO) {
            val payload = json.encodeToString(
                CloudRateRequest.serializer(),
                CloudRateRequest(stars = clamped, review = review?.trim()?.ifEmpty { null }),
            )
            val (code, body) = executeWithAuthRetry(requireAuth = true) { token ->
                Request.Builder()
                    .url("$base/v1/works/$safeId/rating")
                    .put(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/json")
                    .build()
            } ?: return@withContext null
            if (code !in 200..299) return@withContext null
            runCatching { json.decodeFromString(CloudWorkSummary.serializer(), body) }.getOrNull()
        }
    }

    suspend fun postComment(
        workId: String,
        body: String,
        chapterNumber: Double? = null,
        isSpoiler: Boolean = false,
    ): CloudComment? {
        if (!isEnabled()) return null
        val base = baseUrl() ?: return null
        val safeId = encodedWorkId(workId)
        val clean = body.trim()
        if (clean.isEmpty()) return null
        return withContext(Dispatchers.IO) {
            val payload = json.encodeToString(
                CloudPostCommentRequest.serializer(),
                CloudPostCommentRequest(
                    body = clean,
                    chapterNumber = chapterNumber,
                    isSpoiler = isSpoiler,
                ),
            )
            val (code, respBody) = executeWithAuthRetry(requireAuth = true) { token ->
                Request.Builder()
                    .url("$base/v1/works/$safeId/comments")
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/json")
                    .build()
            } ?: return@withContext null
            if (code !in 200..299) return@withContext null
            runCatching { json.decodeFromString(CloudComment.serializer(), respBody) }.getOrNull()
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
