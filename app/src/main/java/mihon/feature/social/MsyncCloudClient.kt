package mihon.feature.social

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mihon.sync.config.SyncCredentialStore
import mihon.sync.config.SyncPreferences
import mihon.sync.model.CanonicalWorkFingerprint
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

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
 * Opt-in client for `glc-works/msync-cloud` canonical catalog, ratings, and per-manga/chapter
 * spoiler-tagged comments. Zero chapters or manga pages are ever transmitted or hosted.
 */
@Inject
@SingleIn(AppScope::class)
class MsyncCloudClient(
    private val networkHelper: NetworkHelper,
    private val syncPreferences: SyncPreferences,
    private val credentialStore: SyncCredentialStore,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun isEnabled(): Boolean = syncPreferences.communityCatalogEnabled.get()

    private fun authToken(): String? =
        credentialStore.getSecret(SyncCredentialStore.KEY_OIDC_REFRESH_TOKEN)?.takeIf { it.isNotBlank() }
            ?: credentialStore.getSecret(SyncCredentialStore.KEY_WEBDAV_PASSWORD)?.takeIf { it.isNotBlank() }

    fun hasAuthToken(): Boolean = authToken() != null

    private fun baseUrl(): String =
        syncPreferences.msyncCloudBaseUrl.get().trim().trimEnd('/').ifEmpty {
            SyncPreferences.DEFAULT_MSYNC_CLOUD_URL
        }

    suspend fun resolveWork(
        title: String,
        author: String?,
        fingerprint: CanonicalWorkFingerprint,
    ): CloudWorkSummary? {
        if (!isEnabled()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val payload = json.encodeToString(
                    CloudWorkResolveRequest.serializer(),
                    CloudWorkResolveRequest(title = title, author = author, fingerprint = fingerprint),
                )
                val reqBuilder = Request.Builder()
                    .url("${baseUrl()}/v1/works/resolve")
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Accept", "application/json")
                authToken()?.let { token ->
                    reqBuilder.header("Authorization", "Bearer $token")
                }
                networkHelper.client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    json.decodeFromString(CloudWorkSummary.serializer(), resp.body.string())
                }
            }.getOrNull()
        }
    }

    suspend fun fetchComments(workId: String, chapterNumber: Double? = null): List<CloudComment> {
        if (!isEnabled()) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching {
                val query = if (chapterNumber != null) "?chapter=$chapterNumber" else ""
                val req = Request.Builder()
                    .url("${baseUrl()}/v1/works/$workId/comments$query")
                    .get()
                    .header("Accept", "application/json")
                    .build()
                networkHelper.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching emptyList()
                    json.decodeFromString(CloudCommentsResponse.serializer(), resp.body.string()).comments
                }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun submitRating(workId: String, stars: Int, review: String? = null): CloudWorkSummary? {
        if (!isEnabled()) return null
        val token = authToken() ?: return null
        val clamped = stars.coerceIn(1, 5)
        return withContext(Dispatchers.IO) {
            runCatching {
                val payload = json.encodeToString(
                    CloudRateRequest.serializer(),
                    CloudRateRequest(stars = clamped, review = review?.trim()?.ifEmpty { null }),
                )
                val req = Request.Builder()
                    .url("${baseUrl()}/v1/works/$workId/rating")
                    .put(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/json")
                    .build()
                networkHelper.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    json.decodeFromString(CloudWorkSummary.serializer(), resp.body.string())
                }
            }.getOrNull()
        }
    }

    suspend fun postComment(
        workId: String,
        body: String,
        chapterNumber: Double? = null,
        isSpoiler: Boolean = false,
    ): CloudComment? {
        if (!isEnabled()) return null
        val token = authToken() ?: return null
        val clean = body.trim()
        if (clean.isEmpty()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val payload = json.encodeToString(
                    CloudPostCommentRequest.serializer(),
                    CloudPostCommentRequest(
                        body = clean,
                        chapterNumber = chapterNumber,
                        isSpoiler = isSpoiler,
                    ),
                )
                val req = Request.Builder()
                    .url("${baseUrl()}/v1/works/$workId/comments")
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/json")
                    .build()
                networkHelper.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    json.decodeFromString(CloudComment.serializer(), resp.body.string())
                }
            }.getOrNull()
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
