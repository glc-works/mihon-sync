package mihon.feature.tracking

import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TrackerListImportTest {

    @Test
    fun `parseAniListCollection parses statuses, alt titles, progress, adult flag, and deduplicates`() {
        val sampleJson = """
            {
              "data": {
                "MediaListCollection": {
                  "lists": [
                    {
                      "entries": [
                        {
                          "id": 9001,
                          "status": "CURRENT",
                          "progress": 42,
                          "score": 88,
                          "media": {
                            "id": 105398,
                            "isAdult": false,
                            "chapters": 200,
                            "siteUrl": "https://anilist.co/manga/105398",
                            "title": {
                              "english": "Solo Leveling",
                              "romaji": "Ore dake Level Up na Ken",
                              "native": "나 혼자만 레벨업"
                            },
                            "coverImage": { "large": "https://img/sl.jpg" }
                          }
                        },
                        {
                          "id": 9002,
                          "status": "PLANNING",
                          "progress": 0,
                          "score": 0,
                          "media": {
                            "id": 999999,
                            "isAdult": true,
                            "chapters": null,
                            "siteUrl": "https://anilist.co/manga/999999",
                            "title": { "english": null, "romaji": "Adult Entry" },
                            "coverImage": { "medium": "https://img/adult.jpg" }
                          }
                        }
                      ]
                    },
                    {
                      "entries": [
                        {
                          "id": 9001,
                          "status": "CURRENT",
                          "progress": 42,
                          "score": 88,
                          "media": {
                            "id": 105398,
                            "isAdult": false,
                            "chapters": 200,
                            "siteUrl": "https://anilist.co/manga/105398",
                            "title": { "english": "Solo Leveling", "romaji": "Ore dake Level Up na Ken" },
                            "coverImage": { "large": "https://img/sl.jpg" }
                          }
                        }
                      ]
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val entries = TrackerListParsers.parseAniListCollection(sampleJson, trackerId = 2L)
        entries shouldHaveSize 2

        val sl = entries[0]
        sl.remoteId shouldBe 105398L
        sl.libraryId shouldBe 9001L
        sl.title shouldBe "Solo Leveling"
        sl.altTitles shouldContain "Ore dake Level Up na Ken"
        sl.status shouldBe TrackerImportStatus.READING
        sl.rawTrackerStatus shouldBe Anilist.READING
        sl.lastChapterRead shouldBe 42.0
        sl.totalChapters shouldBe 200L
        sl.score shouldBe 88.0
        sl.isAdult shouldBe false

        val adult = entries[1]
        adult.title shouldBe "Adult Entry"
        adult.status shouldBe TrackerImportStatus.PLAN_TO_READ
        adult.isAdult shouldBe true
    }

    @Test
    fun `parseMalUserListPage parses statuses, rereading, nsfw flag, and paging`() {
        val sampleJson = """
            {
              "data": [
                {
                  "node": {
                    "id": 2,
                    "title": "Berserk",
                    "main_picture": { "large": "https://img/berserk.jpg" },
                    "num_chapters": 376,
                    "nsfw": "white"
                  },
                  "list_status": {
                    "status": "reading",
                    "is_rereading": true,
                    "num_chapters_read": 150,
                    "score": 10
                  }
                },
                {
                  "node": {
                    "id": 777,
                    "title": "Restricted Work",
                    "main_picture": { "medium": "https://img/r.jpg" },
                    "num_chapters": 10,
                    "nsfw": "black"
                  },
                  "list_status": {
                    "status": "completed",
                    "is_rereading": false,
                    "num_chapters_read": 10,
                    "score": 7
                  }
                }
              ],
              "paging": {
                "next": "https://api.myanimelist.net/v2/users/@me/mangalist?offset=100"
              }
            }
        """.trimIndent()

        val parsed = TrackerListParsers.parseMalUserListPage(sampleJson, trackerId = 1L)
        parsed.hasNextPage shouldBe true
        parsed.entries shouldHaveSize 2

        val berserk = parsed.entries[0]
        berserk.remoteId shouldBe 2L
        berserk.title shouldBe "Berserk"
        berserk.status shouldBe TrackerImportStatus.REREADING
        berserk.rawTrackerStatus shouldBe MyAnimeList.REREADING
        berserk.lastChapterRead shouldBe 150.0
        berserk.score shouldBe 10.0
        berserk.isAdult shouldBe false

        val restricted = parsed.entries[1]
        restricted.status shouldBe TrackerImportStatus.COMPLETED
        restricted.rawTrackerStatus shouldBe MyAnimeList.COMPLETED
        restricted.isAdult shouldBe true
    }
}
