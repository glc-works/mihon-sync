package mihon.sync.hooks

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import mihon.sync.engine.SyncApplyContext
import mihon.sync.engine.SyncEventRecorder
import tachiyomi.data.manga.MangaRepositoryImpl
import tachiyomi.data.track.TrackRepositoryImpl
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, replaces = [TrackRepositoryImpl::class])
class SyncTrackRepository(
    private val delegate: TrackRepositoryImpl,
    private val mangaRepository: MangaRepositoryImpl,
    private val recorder: SyncEventRecorder,
) : TrackRepository by delegate {

    override suspend fun upsert(track: Track) {
        delegate.upsert(track)
        if (SyncApplyContext.isSuppressed()) return
        val manga = runCatching { mangaRepository.getMangaById(track.mangaId) }.getOrNull() ?: return
        recorder.recordTrackUpsert(manga, track)
    }

    override suspend fun upsertAll(tracks: List<Track>) {
        delegate.upsertAll(tracks)
        if (SyncApplyContext.isSuppressed() || tracks.isEmpty()) return
        val mangaCache = hashMapOf<Long, tachiyomi.domain.manga.model.Manga?>()
        for (track in tracks) {
            val manga = mangaCache.getOrPut(track.mangaId) {
                runCatching { mangaRepository.getMangaById(track.mangaId) }.getOrNull()
            } ?: continue
            recorder.recordTrackUpsert(manga, track)
        }
    }

    override suspend fun delete(mangaId: Long, trackerId: Long) {
        delegate.delete(mangaId, trackerId)
        if (SyncApplyContext.isSuppressed()) return
        val manga = runCatching { mangaRepository.getMangaById(mangaId) }.getOrNull() ?: return
        recorder.recordTrackDelete(manga, trackerId)
    }
}
