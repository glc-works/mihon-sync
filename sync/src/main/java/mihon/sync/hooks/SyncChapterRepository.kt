package mihon.sync.hooks

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import mihon.sync.engine.SyncApplyContext
import mihon.sync.engine.SyncEventRecorder
import tachiyomi.data.chapter.ChapterRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, replaces = [ChapterRepositoryImpl::class])
class SyncChapterRepository(
    private val delegate: ChapterRepositoryImpl,
    private val mangaRepository: MangaRepositoryImpl,
    private val recorder: SyncEventRecorder,
) : ChapterRepository by delegate {

    override suspend fun update(chapterUpdate: ChapterUpdate) {
        delegate.update(chapterUpdate)
        if (SyncApplyContext.isSuppressed()) return
        emitIfSyncRelevant(chapterUpdate)
    }

    override suspend fun updateAll(chapterUpdates: List<ChapterUpdate>) {
        delegate.updateAll(chapterUpdates)
        if (SyncApplyContext.isSuppressed()) return
        for (update in chapterUpdates) {
            emitIfSyncRelevant(update)
        }
    }

    private suspend fun emitIfSyncRelevant(update: ChapterUpdate) {
        val readChanged = update.isSet(ChapterUpdate::read)
        val bookmarkChanged = update.isSet(ChapterUpdate::bookmark)
        val pageChanged = update.isSet(ChapterUpdate::lastPageRead)
        if (!readChanged && !bookmarkChanged && !pageChanged) return

        val chapter = delegate.getChapterById(update.id) ?: return
        val manga = runCatching { mangaRepository.getMangaById(chapter.mangaId) }.getOrNull() ?: return
        // Mid-chapter page turns debounce; explicit read/unread or bookmark changes flush immediately.
        val shouldDebounce = pageChanged && !readChanged && !bookmarkChanged
        recorder.recordChapterProgress(
            manga = manga,
            chapter = chapter,
            debounce = shouldDebounce,
        )
    }
}
