package mihon.domain.migration.usecases

import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.domain.manga.model.hasCustomCover
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.domain.migration.models.MigrationFlag
import mihon.domain.source.interactor.UpdateMangaFromRemote
import mihon.sync.engine.SyncApplyContext
import mihon.sync.engine.SyncEventRecorder
import mihon.sync.engine.SyncEventRecorder.Companion.toMeta
import mihon.sync.migration.ChapterMigrationMatcher
import mihon.sync.model.MigratedChapterState
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.interactor.SetMangaCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.UpsertTrack
import kotlin.time.Clock

@Inject
class MigrateMangaUseCase(
    @AppCoroutineScope private val scope: CoroutineScope,
    private val sourcePreferences: SourcePreferences,
    private val trackerManager: TrackerManager,
    private val sourceManager: SourceManager,
    private val downloadManager: DownloadManager,
    private val updateManga: UpdateManga,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val updateChapter: UpdateChapter,
    private val getCategories: GetCategories,
    private val setMangaCategories: SetMangaCategories,
    private val getTracks: GetTracks,
    private val upsertTrack: UpsertTrack,
    private val coverCache: CoverCache,
    private val updateMangaFromRemote: UpdateMangaFromRemote,
    // FORK -->
    private val historyRepository: HistoryRepository,
    private val syncEventRecorder: SyncEventRecorder,
    // <-- FORK
) {
    private val enhancedServices by lazy { trackerManager.trackers.filterIsInstance<EnhancedTracker>() }

    suspend operator fun invoke(current: Manga, target: Manga, replace: Boolean) {
        val targetSource = sourceManager.get(target.source) ?: return
        val currentSource = sourceManager.get(current.source)
        val flags = sourcePreferences.migrationFlags.get()

        try {
            updateMangaFromRemote(target, fetchChapters = true).getOrThrow()

            // FORK -->
            val migratedChapterStates = mutableListOf<MigratedChapterState>()
            var migratedCategoryNames: List<String> = emptyList()
            val targetFavoriteAt = current.favoriteAt?.takeIf { replace } ?: Clock.System.now()

            // Suppress individual repository outbox ops so migration publishes one atomic MANGA_MIGRATED event.
            SyncApplyContext.suppress {
                // Update chapters read, lastPageRead, bookmark, dateFetch, and reading history
                if (MigrationFlag.CHAPTER in flags) {
                    val prevMangaChapters = getChaptersByMangaId.await(current.id)
                    val mangaChapters = getChaptersByMangaId.await(target.id)
                    val prevHistoryByChapterId = historyRepository.getHistoryByMangaId(current.id)
                        .associateBy { it.chapterId }

                    val matches = ChapterMigrationMatcher.matchChapters(prevMangaChapters, mangaChapters)
                    val chapterUpdates = mutableListOf<ChapterUpdate>()
                    val historyUpdates = mutableListOf<HistoryUpdate>()

                    for (match in matches) {
                        val prevChapter = match.source
                        val targetChapter = match.target
                        val shouldRead = (prevChapter?.read == true) || match.markReadFromMax
                        val shouldBookmark = prevChapter?.bookmark == true
                        val migratedLastPage = prevChapter?.lastPageRead ?: 0
                        val migratedDateFetch = prevChapter?.dateFetch
                        val prevHistory = prevChapter?.let { prevHistoryByChapterId[it.id] }

                        if (prevChapter != null || match.markReadFromMax) {
                            chapterUpdates += ChapterUpdate(targetChapter.id) {
                                if (migratedDateFetch != null) {
                                    dateFetch = migratedDateFetch
                                }
                                if (shouldBookmark) {
                                    bookmark = true
                                }
                                if (shouldRead) {
                                    read = true
                                }
                                if (migratedLastPage > 0) {
                                    lastPageRead = migratedLastPage
                                }
                            }
                        }

                        val readAt = prevHistory?.readAt
                        if (readAt != null) {
                            historyUpdates += HistoryUpdate(
                                chapterId = targetChapter.id,
                                readAt = readAt,
                                sessionReadDuration = prevHistory.readDuration,
                            )
                        }

                        if (shouldRead || shouldBookmark || migratedLastPage > 0 || readAt != null) {
                            migratedChapterStates += MigratedChapterState(
                                chapter = targetChapter.toMeta(),
                                read = shouldRead,
                                bookmark = shouldBookmark,
                                lastPageRead = migratedLastPage,
                                dateFetchMs = (migratedDateFetch ?: targetChapter.dateFetch).toEpochMilliseconds(),
                                readAtMs = readAt?.toEpochMilliseconds(),
                                readDurationMs = prevHistory?.readDuration ?: 0L,
                            )
                        }
                    }

                    if (chapterUpdates.isNotEmpty()) {
                        updateChapter.awaitAll(chapterUpdates)
                    }
                    for (historyUpdate in historyUpdates) {
                        historyRepository.upsertHistory(historyUpdate)
                    }
                    if (replace && prevHistoryByChapterId.isNotEmpty()) {
                        historyRepository.resetHistoryByMangaId(current.id)
                    }
                }

                // Update categories
                if (MigrationFlag.CATEGORY in flags) {
                    val categories = getCategories.await(current.id)
                    migratedCategoryNames = categories.filterNot { it.isSystemCategory }.map { it.name }
                    setMangaCategories.await(target.id, categories.map { it.id })
                }

                // Update track (non-fatal so a failing tracker never aborts chapter/history migration)
                runCatching {
                    getTracks.await(current.id).mapNotNull { track ->
                        val updatedTrack = track.copy(mangaId = target.id)

                        val service = enhancedServices
                            .firstOrNull { it.isTrackFrom(updatedTrack, current, currentSource) }

                        if (service != null) {
                            service.migrateTrack(updatedTrack, target, targetSource)
                        } else {
                            updatedTrack
                        }
                    }
                        .takeIf { it.isNotEmpty() }
                        ?.let { upsertTrack.awaitAll(it) }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    logcat(LogPriority.WARN, e) { "Track migration failed for manga ${current.id} -> ${target.id}" }
                }

                // Delete downloaded
                if (MigrationFlag.REMOVE_DOWNLOAD in flags && currentSource != null) {
                    // Not awaited, so a slow storage delete doesn't hold up the migration
                    scope.launch { downloadManager.deleteManga(current, currentSource) }
                }

                // Update custom cover (non-fatal if custom cover read fails)
                if (MigrationFlag.CUSTOM_COVER in flags && current.hasCustomCover(coverCache)) {
                    runCatching {
                        coverCache.getCustomCoverFile(current.id).inputStream().use {
                            coverCache.setCustomCoverToCache(target, it)
                        }
                    }.onFailure { e ->
                        logcat(LogPriority.WARN, e) {
                            "Custom cover migration failed for manga ${current.id} -> ${target.id}"
                        }
                    }
                }

                val currentMangaUpdate = MangaUpdate(current.id) {
                    favoriteAt = null
                }
                    .takeIf { replace }
                val targetMangaUpdate = MangaUpdate(target.id) {
                    favoriteAt = targetFavoriteAt
                    chapterFlags = current.chapterFlags
                    viewerFlags = current.viewerFlags
                    if (MigrationFlag.NOTES in flags) notes = current.notes
                }

                updateManga.awaitAll(listOfNotNull(currentMangaUpdate, targetMangaUpdate))
            }

            syncEventRecorder.recordMangaMigrated(
                oldManga = current,
                newManga = target,
                replaceOld = replace,
                categoryNames = migratedCategoryNames,
                migratedChapters = migratedChapterStates,
                favoriteAtMs = targetFavoriteAt.toEpochMilliseconds(),
            )
            // <-- FORK
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            }
            // FORK -->
            logcat(LogPriority.ERROR, e) {
                "Manga migration failed for ${current.title} (${current.source} -> ${target.source})"
            }
            // <-- FORK
        }
    }
}
