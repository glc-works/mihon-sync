package mihon.sync.hooks

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import mihon.sync.engine.SyncApplyContext
import mihon.sync.engine.SyncEventRecorder
import tachiyomi.data.category.CategoryRepositoryImpl
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, replaces = [MangaRepositoryImpl::class])
class SyncMangaRepository(
    private val delegate: MangaRepositoryImpl,
    private val categoryRepository: CategoryRepositoryImpl,
    private val recorder: SyncEventRecorder,
) : MangaRepository by delegate {

    override suspend fun update(update: MangaUpdate): Boolean {
        val updated = delegate.update(update)
        if (updated && !SyncApplyContext.isSuppressed()) {
            emitIfFavoriteChanged(update)
        }
        return updated
    }

    override suspend fun updateAll(mangaUpdates: List<MangaUpdate>): Boolean {
        val updated = delegate.updateAll(mangaUpdates)
        if (updated && !SyncApplyContext.isSuppressed()) {
            for (update in mangaUpdates) {
                emitIfFavoriteChanged(update)
            }
        }
        return updated
    }

    override suspend fun setMangaCategories(mangaId: Long, categoryIds: List<Long>) {
        delegate.setMangaCategories(mangaId, categoryIds)
        if (SyncApplyContext.isSuppressed()) return
        val manga = runCatching { delegate.getMangaById(mangaId) }.getOrNull() ?: return
        val names = categoryRepository.getCategoriesByMangaId(mangaId)
            .filterNot { it.isSystemCategory }
            .map { it.name }
        recorder.recordMangaCategories(manga = manga, categoryNames = names)
    }

    private suspend fun emitIfFavoriteChanged(update: MangaUpdate) {
        if (!update.isSet(MangaUpdate::favoriteAt)) return
        val manga = runCatching { delegate.getMangaById(update.id) }.getOrNull() ?: return
        recorder.recordMangaFavorite(
            manga = manga,
            favorite = manga.favorite,
            favoriteAtMs = manga.favoriteAt?.toEpochMilliseconds(),
        )
    }
}
