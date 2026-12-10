package mihon.feature.manga

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import mihon.feature.discovery.ReadingTasteEngine
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap

@Immutable
@Serializable
data class MangaRecommendation(
    val id: Long,
    val title: String,
    val coverUrl: String?,
    val meanScore: Int?,
    val ratingVotes: Int = 0,
    val genres: List<String> = emptyList(),
    val format: String? = null,
)

/**
 * Fetches similar/recommended and genre-matched SFW manga from AniList's public read-only
 * GraphQL API (no login needed).
 */
@Inject
@SingleIn(AppScope::class)
class MangaRecommendationsService(
    private val networkHelper: NetworkHelper,
) {
    private val cache = ConcurrentHashMap<String, List<MangaRecommendation>>()

    fun clearCache() {
        cache.clear()
    }

    suspend fun getRecommendations(
        mangaTitle: String,
        forceRefresh: Boolean = false,
    ): List<MangaRecommendation> {
        val cleanTitle = mangaTitle.trim()
        if (cleanTitle.length < 2) return emptyList()
        val cacheKey = "rec:${cleanTitle.lowercase()}"
        if (!forceRefresh) {
            cache[cacheKey]?.let { return it }
        }

        return executeGraphQl(
            cacheKey = cacheKey,
            payload = buildGraphQlPayload(cleanTitle),
        ) { body ->
            parseRecommendationsResponse(body, excludeTitle = cleanTitle)
        }
    }

    suspend fun discoverByGenres(
        genres: List<String>,
        excludeNormalizedTitles: Set<String> = emptySet(),
        sort: String = "SCORE_DESC",
        perPage: Int = 20,
        forceRefresh: Boolean = false,
    ): List<MangaRecommendation> {
        val cleanGenres = genres.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(4)
        if (cleanGenres.isEmpty()) return emptyList()
        val cacheKey = "genre:${cleanGenres.joinToString(",")}:$sort:$perPage"
        val raw = if (!forceRefresh && cache.containsKey(cacheKey)) {
            cache[cacheKey].orEmpty()
        } else {
            executeGraphQl(
                cacheKey = cacheKey,
                payload = buildGenreDiscoveryPayload(cleanGenres, sort = sort, perPage = perPage),
            ) { body ->
                parsePageMediaResponse(body)
            }
        }
        return filterExcludedTitles(raw, excludeNormalizedTitles)
    }

    suspend fun discoverTrending(
        excludeNormalizedTitles: Set<String> = emptySet(),
        perPage: Int = 20,
        forceRefresh: Boolean = false,
    ): List<MangaRecommendation> {
        val cacheKey = "trending:$perPage"
        val raw = if (!forceRefresh && cache.containsKey(cacheKey)) {
            cache[cacheKey].orEmpty()
        } else {
            executeGraphQl(
                cacheKey = cacheKey,
                payload = buildTrendingDiscoveryPayload(perPage = perPage),
            ) { body ->
                parsePageMediaResponse(body)
            }
        }
        return filterExcludedTitles(raw, excludeNormalizedTitles)
    }

    private suspend fun executeGraphQl(
        cacheKey: String,
        payload: String,
        parser: (String) -> List<MangaRecommendation>,
    ): List<MangaRecommendation> {
        return withContext(Dispatchers.IO) {
            try {
                val parsed = withTimeout(REQUEST_TIMEOUT_MS) {
                    val request = Request.Builder()
                        .url(ANILIST_ENDPOINT)
                        .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                        .header("Accept", "application/json")
                        .build()

                    networkHelper.client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@withTimeout emptyList()
                        val body = response.body.string()
                        parser(body)
                    }
                }
                if (cache.size > MAX_CACHE_ENTRIES) cache.clear()
                if (parsed.isNotEmpty()) {
                    cache[cacheKey] = parsed
                }
                parsed
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    companion object {
        private const val ANILIST_ENDPOINT = "https://graphql.anilist.co"
        private const val REQUEST_TIMEOUT_MS = 12_000L
        private const val MAX_CACHE_ENTRIES = 160
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val json = Json { ignoreUnknownKeys = true }

        private const val QUERY_RECOMMENDATIONS = """
            query (${'$'}search: String) {
              Media(search: ${'$'}search, type: MANGA, isAdult: false) {
                recommendations(sort: RATING_DESC, perPage: 12) {
                  nodes {
                    rating
                    mediaRecommendation {
                      id
                      isAdult
                      format
                      genres
                      title { romaji english native }
                      coverImage { large medium }
                      meanScore
                    }
                  }
                }
              }
            }
        """

        private const val QUERY_DISCOVER_BY_GENRES = """
            query (${'$'}genres: [String], ${'$'}perPage: Int, ${'$'}sort: [MediaSort]) {
              Page(page: 1, perPage: ${'$'}perPage) {
                media(type: MANGA, isAdult: false, genre_in: ${'$'}genres, sort: ${'$'}sort) {
                  id
                  isAdult
                  format
                  genres
                  title { romaji english native }
                  coverImage { large medium }
                  meanScore
                }
              }
            }
        """

        private const val QUERY_DISCOVER_TRENDING = """
            query (${'$'}perPage: Int) {
              Page(page: 1, perPage: ${'$'}perPage) {
                media(type: MANGA, isAdult: false, sort: [TRENDING_DESC, SCORE_DESC]) {
                  id
                  isAdult
                  format
                  genres
                  title { romaji english native }
                  coverImage { large medium }
                  meanScore
                }
              }
            }
        """

        internal fun buildGraphQlPayload(title: String): String {
            return buildJsonObject {
                put("query", QUERY_RECOMMENDATIONS.trimIndent())
                putJsonObject("variables") {
                    put("search", title)
                }
            }.toString()
        }

        internal fun buildGenreDiscoveryPayload(
            genres: List<String>,
            sort: String = "SCORE_DESC",
            perPage: Int = 20,
        ): String {
            val safeSort = when (sort) {
                "TRENDING_DESC", "POPULARITY_DESC", "SCORE_DESC" -> sort
                else -> "SCORE_DESC"
            }
            return buildJsonObject {
                put("query", QUERY_DISCOVER_BY_GENRES.trimIndent())
                putJsonObject("variables") {
                    putJsonArray("genres") {
                        genres.forEach { add(it) }
                    }
                    put("perPage", perPage.coerceIn(5, 30))
                    putJsonArray("sort") {
                        add(safeSort)
                        if (safeSort != "POPULARITY_DESC") add("POPULARITY_DESC")
                    }
                }
            }.toString()
        }

        internal fun buildTrendingDiscoveryPayload(perPage: Int = 20): String {
            return buildJsonObject {
                put("query", QUERY_DISCOVER_TRENDING.trimIndent())
                putJsonObject("variables") {
                    put("perPage", perPage.coerceIn(5, 30))
                }
            }.toString()
        }

        internal fun filterExcludedTitles(
            items: List<MangaRecommendation>,
            excludeNormalizedTitles: Set<String>,
        ): List<MangaRecommendation> {
            if (excludeNormalizedTitles.isEmpty()) return items
            return items.filterNot { item ->
                ReadingTasteEngine.normalizeTitleForDedup(item.title) in excludeNormalizedTitles
            }
        }

        internal fun parseRecommendationsResponse(
            responseBody: String,
            excludeTitle: String = "",
        ): List<MangaRecommendation> {
            val root = runCatching { json.parseToJsonElement(responseBody).jsonObject }.getOrNull()
                ?: return emptyList()
            val media = root["data"]?.jsonObject?.get("Media") as? JsonObject ?: return emptyList()
            val nodes = media["recommendations"]?.jsonObject?.get("nodes") as? JsonArray ?: return emptyList()

            val normalizedExclude = ReadingTasteEngine.normalizeTitleForDedup(excludeTitle)
            val seen = HashSet<Long>()
            return nodes.mapNotNull { elem ->
                val node = elem as? JsonObject ?: return@mapNotNull null
                val rating = node["rating"]?.jsonPrimitive?.intOrNull ?: 0
                val rec = node["mediaRecommendation"] as? JsonObject ?: return@mapNotNull null
                parseMediaObject(
                    mediaObj = rec,
                    seen = seen,
                    ratingVotes = rating,
                    normalizedExcludeTitle = normalizedExclude,
                )
            }
        }

        internal fun parsePageMediaResponse(
            responseBody: String,
            excludeNormalizedTitles: Set<String> = emptySet(),
        ): List<MangaRecommendation> {
            val root = runCatching { json.parseToJsonElement(responseBody).jsonObject }.getOrNull()
                ?: return emptyList()
            val page = root["data"]?.jsonObject?.get("Page") as? JsonObject ?: return emptyList()
            val mediaArray = page["media"] as? JsonArray ?: return emptyList()

            val seen = HashSet<Long>()
            val parsed = mediaArray.mapNotNull { elem ->
                val mediaObj = elem as? JsonObject ?: return@mapNotNull null
                parseMediaObject(mediaObj = mediaObj, seen = seen)
            }
            return filterExcludedTitles(parsed, excludeNormalizedTitles)
        }

        private fun parseMediaObject(
            mediaObj: JsonObject,
            seen: MutableSet<Long>,
            ratingVotes: Int = 0,
            normalizedExcludeTitle: String = "",
        ): MangaRecommendation? {
            if (mediaObj["isAdult"]?.jsonPrimitive?.booleanOrNull == true) return null
            val id = mediaObj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return null
            if (!seen.add(id)) return null

            val titleObj = mediaObj["title"] as? JsonObject
            val title = titleObj?.get("english")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: titleObj?.get("romaji")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: titleObj?.get("native")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return null
            if (normalizedExcludeTitle.isNotEmpty() &&
                ReadingTasteEngine.normalizeTitleForDedup(title) == normalizedExcludeTitle
            ) {
                return null
            }

            val coverObj = mediaObj["coverImage"] as? JsonObject
            val cover = coverObj?.get("large")?.jsonPrimitive?.contentOrNull
                ?: coverObj?.get("medium")?.jsonPrimitive?.contentOrNull
            val meanScore = mediaObj["meanScore"]?.jsonPrimitive?.intOrNull
            val genres = (mediaObj["genres"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf { g -> g.isNotBlank() } }
                ?.filterNot { it.equals("Hentai", ignoreCase = true) }
                .orEmpty()
            val format = mediaObj["format"]?.jsonPrimitive?.contentOrNull

            return MangaRecommendation(
                id = id,
                title = title,
                coverUrl = cover,
                meanScore = meanScore,
                ratingVotes = ratingVotes,
                genres = genres,
                format = format,
            )
        }
    }
}
