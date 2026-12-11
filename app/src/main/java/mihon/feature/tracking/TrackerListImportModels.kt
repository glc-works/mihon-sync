package mihon.feature.tracking

import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import tachiyomi.domain.manga.model.Manga

enum class TrackerImportStatus {
    READING,
    PLAN_TO_READ,
    REREADING,
    ON_HOLD,
    COMPLETED,
    DROPPED,
}

@Immutable
data class TrackerRemoteListEntry(
    val trackerId: Long,
    val remoteId: Long,
    val libraryId: Long? = null,
    val title: String,
    val altTitles: List<String> = emptyList(),
    val coverUrl: String? = null,
    val trackingUrl: String? = null,
    val status: TrackerImportStatus,
    val rawTrackerStatus: Long,
    val lastChapterRead: Double = 0.0,
    val totalChapters: Long = 0L,
    val score: Double = 0.0,
    val isAdult: Boolean = false,
)

/**
 * Implemented by trackers that support pulling the authenticated user's remote manga list
 * for guided import into the device library.
 */
interface TrackerListImportable {
    suspend fun fetchUserMangaList(): List<TrackerRemoteListEntry>
}

@Immutable
data class TrackerImportSourceCandidate(
    val sourceId: Long,
    val sourceName: String,
    val sourceLang: String,
    val manga: Manga,
    val confidence: Double,
)

@Immutable
data class TrackerImportMatchResult(
    val entry: TrackerRemoteListEntry,
    val candidates: List<TrackerImportSourceCandidate>,
    val selectedIndex: Int = 0,
) {
    val selectedCandidate: TrackerImportSourceCandidate?
        get() = candidates.getOrNull(selectedIndex)
}

/**
 * Pure JVM parsers for AniList GraphQL `MediaListCollection` and MyAnimeList `/users/@me/mangalist`
 * payloads so remote list import logic can be thoroughly unit-tested without network mocks.
 */
object TrackerListParsers {

    private val json = Json { ignoreUnknownKeys = true }

    fun parseAniListCollection(
        responseBody: String,
        trackerId: Long,
    ): List<TrackerRemoteListEntry> {
        val root = runCatching { json.parseToJsonElement(responseBody).jsonObject }.getOrNull()
            ?: return emptyList()
        val lists = root["data"]?.jsonObject
            ?.get("MediaListCollection")?.jsonObject
            ?.get("lists") as? JsonArray
            ?: return emptyList()

        val seenRemoteIds = HashSet<Long>()
        val results = mutableListOf<TrackerRemoteListEntry>()

        for (listElem in lists) {
            val entries = (listElem as? JsonObject)?.get("entries") as? JsonArray ?: continue
            for (entryElem in entries) {
                val entryObj = entryElem as? JsonObject ?: continue
                val media = entryObj["media"] as? JsonObject ?: continue
                val remoteId = media["id"]?.jsonPrimitive?.longOrNull ?: continue
                if (!seenRemoteIds.add(remoteId)) continue

                val titleObj = media["title"] as? JsonObject
                val english = titleObj?.get("english")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val romaji = titleObj?.get("romaji")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val nativeTitle = titleObj?.get("native")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val primaryTitle = english ?: romaji ?: nativeTitle ?: continue
                val altTitles = listOfNotNull(romaji, english, nativeTitle)
                    .filterNot { it.equals(primaryTitle, ignoreCase = true) }
                    .distinct()

                val statusStr = entryObj["status"]?.jsonPrimitive?.contentOrNull?.uppercase().orEmpty()
                val (importStatus, rawStatus) = mapAniListStatus(statusStr)
                val coverObj = media["coverImage"] as? JsonObject
                val coverUrl = coverObj?.get("large")?.jsonPrimitive?.contentOrNull
                    ?: coverObj?.get("medium")?.jsonPrimitive?.contentOrNull

                results.add(
                    TrackerRemoteListEntry(
                        trackerId = trackerId,
                        remoteId = remoteId,
                        libraryId = entryObj["id"]?.jsonPrimitive?.longOrNull,
                        title = primaryTitle,
                        altTitles = altTitles,
                        coverUrl = coverUrl,
                        trackingUrl = media["siteUrl"]?.jsonPrimitive?.contentOrNull
                            ?: "https://anilist.co/manga/$remoteId",
                        status = importStatus,
                        rawTrackerStatus = rawStatus,
                        lastChapterRead = entryObj["progress"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                        totalChapters = media["chapters"]?.jsonPrimitive?.longOrNull ?: 0L,
                        score = entryObj["score"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                        isAdult = media["isAdult"]?.jsonPrimitive?.booleanOrNull == true,
                    ),
                )
            }
        }
        return results
    }

    data class MalPageParseResult(
        val entries: List<TrackerRemoteListEntry>,
        val hasNextPage: Boolean,
    )

    fun parseMalUserListPage(
        responseBody: String,
        trackerId: Long,
    ): MalPageParseResult {
        val root = runCatching { json.parseToJsonElement(responseBody).jsonObject }.getOrNull()
            ?: return MalPageParseResult(emptyList(), hasNextPage = false)
        val data = root["data"] as? JsonArray ?: return MalPageParseResult(emptyList(), hasNextPage = false)
        val hasNext = !root["paging"]?.jsonObject?.get("next")?.jsonPrimitive?.contentOrNull.isNullOrBlank()

        val results = data.mapNotNull { elem ->
            val itemObj = elem as? JsonObject ?: return@mapNotNull null
            val node = itemObj["node"] as? JsonObject ?: return@mapNotNull null
            val remoteId = node["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val title = node["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null

            val listStatus = itemObj["list_status"] as? JsonObject
            val statusStr = listStatus?.get("status")?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val isRereading = listStatus?.get("is_rereading")?.jsonPrimitive?.booleanOrNull == true
            val (importStatus, rawStatus) = mapMalStatus(statusStr, isRereading)

            val picObj = node["main_picture"] as? JsonObject
            val coverUrl = picObj?.get("large")?.jsonPrimitive?.contentOrNull
                ?: picObj?.get("medium")?.jsonPrimitive?.contentOrNull
            val nsfwStr = node["nsfw"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()

            TrackerRemoteListEntry(
                trackerId = trackerId,
                remoteId = remoteId,
                title = title,
                coverUrl = coverUrl,
                trackingUrl = "https://myanimelist.net/manga/$remoteId",
                status = importStatus,
                rawTrackerStatus = rawStatus,
                lastChapterRead = listStatus?.get("num_chapters_read")?.jsonPrimitive?.doubleOrNull ?: 0.0,
                totalChapters = node["num_chapters"]?.jsonPrimitive?.longOrNull ?: 0L,
                score = listStatus?.get("score")?.jsonPrimitive?.doubleOrNull ?: 0.0,
                isAdult = nsfwStr == "black",
            )
        }
        return MalPageParseResult(entries = results, hasNextPage = hasNext)
    }

    private fun mapAniListStatus(status: String): Pair<TrackerImportStatus, Long> = when (status) {
        "CURRENT" -> TrackerImportStatus.READING to Anilist.READING
        "PLANNING" -> TrackerImportStatus.PLAN_TO_READ to Anilist.PLAN_TO_READ
        "COMPLETED" -> TrackerImportStatus.COMPLETED to Anilist.COMPLETED
        "PAUSED" -> TrackerImportStatus.ON_HOLD to Anilist.ON_HOLD
        "DROPPED" -> TrackerImportStatus.DROPPED to Anilist.DROPPED
        "REPEATING" -> TrackerImportStatus.REREADING to Anilist.REREADING
        else -> TrackerImportStatus.PLAN_TO_READ to Anilist.PLAN_TO_READ
    }

    private fun mapMalStatus(status: String, isRereading: Boolean): Pair<TrackerImportStatus, Long> {
        if (isRereading) return TrackerImportStatus.REREADING to MyAnimeList.REREADING
        return when (status) {
            "reading" -> TrackerImportStatus.READING to MyAnimeList.READING
            "completed" -> TrackerImportStatus.COMPLETED to MyAnimeList.COMPLETED
            "on_hold" -> TrackerImportStatus.ON_HOLD to MyAnimeList.ON_HOLD
            "dropped" -> TrackerImportStatus.DROPPED to MyAnimeList.DROPPED
            "plan_to_read" -> TrackerImportStatus.PLAN_TO_READ to MyAnimeList.PLAN_TO_READ
            else -> TrackerImportStatus.PLAN_TO_READ to MyAnimeList.PLAN_TO_READ
        }
    }
}
