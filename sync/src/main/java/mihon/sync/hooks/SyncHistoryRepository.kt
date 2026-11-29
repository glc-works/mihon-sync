package mihon.sync.hooks

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import mihon.sync.engine.SyncApplyContext
import mihon.sync.engine.SyncEventRecorder
import tachiyomi.data.chapter.ChapterRepositoryImpl
import tachiyomi.data.history.HistoryRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.history.repository.HistoryRepository

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, replaces = [HistoryRepositoryImpl::class])
class SyncHistoryRepository(
    private val delegate: HistoryRepositoryImpl,
    private val chapterRepository: ChapterRepositoryImpl,
    private val mangaRepository: MangaRepositoryImpl,
    private val recorder: SyncEventRecorder,
) : HistoryRepository by delegate {

    override suspend fun upsertHistory(historyUpdate: HistoryUpdate) {
        delegate.upsertHistory(historyUpdate)
        if (SyncApplyContext.isSuppressed()) return
        val chapter = chapterRepository.getChapterById(historyUpdate.chapterId) ?: return
        val manga = runCatching { mangaRepository.getMangaById(chapter.mangaId) }.getOrNull() ?: return
        val totalDuration = delegate.getHistoryByMangaId(manga.id)
            .firstOrNull { it.chapterId == chapter.id }
            ?.readDuration
            ?: historyUpdate.sessionReadDuration
        recorder.recordHistoryUpsert(
            manga = manga,
            chapter = chapter,
            readAtMs = historyUpdate.readAt.toEpochMilliseconds(),
            readDurationMs = totalDuration,
        )
    }

    override suspend fun resetHistory(historyId: Long) {
        val target = if (!SyncApplyContext.isSuppressed()) {
            delegate.getHistory("").first().firstOrNull { it.id == historyId }
        } else {
            null
        }
        delegate.resetHistory(historyId)
        if (target == null) return
        val manga = runCatching { mangaRepository.getMangaById(target.mangaId) }.getOrNull() ?: return
        val chapter = chapterRepository.getChapterById(target.chapterId)
        recorder.recordHistoryDelete(manga = manga, chapter = chapter)
    }

    override suspend fun resetHistoryByMangaId(mangaId: Long) {
        val manga = if (!SyncApplyContext.isSuppressed()) {
            runCatching { mangaRepository.getMangaById(mangaId) }.getOrNull()
        } else {
            null
        }
        delegate.resetHistoryByMangaId(mangaId)
        if (manga != null) {
            recorder.recordHistoryDelete(manga = manga, chapter = null)
        }
    }

    override suspend fun deleteAllHistory(): Boolean {
        val result = delegate.deleteAllHistory()
        if (result && !SyncApplyContext.isSuppressed()) {
            recorder.recordHistoryClearAll()
        }
        return result
    }
}
