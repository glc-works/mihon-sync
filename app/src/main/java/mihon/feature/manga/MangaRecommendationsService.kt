package mihon.feature.manga

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class MangaRecommendation(
    val id: Long,
    val title: String,
    val coverUrl: String?,
    val meanScore: Int?,
    val ratingVotes: Int = 0,
)

/**
 * Fetches similar/recommended manga from AniList's public read-only GraphQL API (no login needed).
 */
@Inject
@SingleIn(AppScope::class)
class MangaRecommendationsService(
    private val networkHelper: NetworkHelper,
) {
    private val cache = ConcurrentHashMap<String, List<MangaRecommendation>>()

    suspend fun getRecommendations(mangaTitle: String): List<MangaRecommendation> {
        val cleanTitle = mangaTitle.trim()
        if (cleanTitle.length < 2) return emptyList()
        val cacheKey = cleanTitle.lowercase()
        cache[cacheKey]?.let { return it }

        return withContext(Dispatchers.IO) {
            runCatching {
                val payload = buildGraphQlPayload(cleanTitle)
                val request = Request.Builder()
                    .url(ANILIST_ENDPOINT)
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .header("Accept", "application/json")
                    .build()

                networkHelper.client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@runCatching emptyList()
                    val body = response.body.string()
                    parseRecommendationsResponse(body, excludeTitle = cleanTitle)
                }
            }.getOrDefault(emptyList()).also { parsed ->
                if (cache.size > 120) cache.clear()
                cache[cacheKey] = parsed
            }
        }
    }

    companion object {
        private const val ANILIST_ENDPOINT = "https://graphql.anilist.co"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val json = Json { ignoreUnknownKeys = true }

        private const val QUERY = """
            query (${'$'}search: String) {
              Media(search: ${'$'}search, type: MANGA) {
                recommendations(sort: RATING_DESC, perPage: 10) {
                  nodes {
                    rating
                    mediaRecommendation {
                      id
                      title { romaji english native }
                      coverImage { large medium }
                      meanScore
                    }
                  }
                }
              }
            }
        """

        internal fun buildGraphQlPayload(title: String): String {
            val escapedTitle = title
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", " ")
            val compactQuery = QUERY.trimIndent().replace("\n", " ").replace("\"", "\\\"")
            return """{"query":"$compactQuery","variables":{"search":"$escapedTitle"}}"""
        }

        internal fun parseRecommendationsResponse(
            responseBody: String,
            excludeTitle: String = "",
        ): List<MangaRecommendation> {
            val root = runCatching { json.parseToJsonElement(responseBody).jsonObject }.getOrNull()
                ?: return emptyList()
            val media = root["data"]?.jsonObject?.get("Media") as? JsonObject ?: return emptyList()
            val nodes = media["recommendations"]?.jsonObject?.get("nodes") as? JsonArray ?: return emptyList()

            val normalizedExclude = excludeTitle.trim().lowercase()
            val seen = HashSet<Long>()
            return nodes.mapNotNull { elem ->
                val node = elem as? JsonObject ?: return@mapNotNull null
                val rating = node["rating"]?.jsonPrimitive?.intOrNull ?: 0
                val rec = node["mediaRecommendation"] as? JsonObject ?: return@mapNotNull null
                val id = rec["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
                if (!seen.add(id)) return@mapNotNull null

                val titleObj = rec["title"] as? JsonObject
                val title = titleObj?.get("english")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: titleObj?.get("romaji")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: titleObj?.get("native")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                if (normalizedExclude.isNotEmpty() && title.trim().lowercase() == normalizedExclude) {
                    return@mapNotNull null
                }

                val coverObj = rec["coverImage"] as? JsonObject
                val cover = coverObj?.get("large")?.jsonPrimitive?.contentOrNull
                    ?: coverObj?.get("medium")?.jsonPrimitive?.contentOrNull
                val meanScore = rec["meanScore"]?.jsonPrimitive?.intOrNull

                MangaRecommendation(
                    id = id,
                    title = title,
                    coverUrl = cover,
                    meanScore = meanScore,
                    ratingVotes = rating,
                )
            }
        }
    }
}
