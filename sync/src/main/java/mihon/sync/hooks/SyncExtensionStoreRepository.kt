package mihon.sync.hooks

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import mihon.data.extension.repository.ExtensionStoreRepositoryImpl
import mihon.domain.extension.model.ExtensionStore
import mihon.domain.extension.repository.ExtensionStoreRepository
import mihon.sync.engine.SyncApplyContext
import mihon.sync.engine.SyncEventRecorder

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, replaces = [ExtensionStoreRepositoryImpl::class])
class SyncExtensionStoreRepository(
    private val delegate: ExtensionStoreRepositoryImpl,
    private val recorder: SyncEventRecorder,
) : ExtensionStoreRepository by delegate {

    override suspend fun insert(indexUrl: String): Result<Unit> {
        val result = delegate.insert(indexUrl)
        if (result.isSuccess && !SyncApplyContext.isSuppressed()) {
            val store = delegate.getAll().firstOrNull { it.indexUrl == indexUrl }
            recorder.recordExtensionStoreUpsert(indexUrl = indexUrl, name = store?.name ?: indexUrl)
        }
        return result
    }

    override suspend fun insertFromPreference(indexUrl: String, name: String) {
        delegate.insertFromPreference(indexUrl, name)
        if (SyncApplyContext.isSuppressed()) return
        recorder.recordExtensionStoreUpsert(indexUrl = indexUrl, name = name)
    }

    override suspend fun upsert(store: ExtensionStore) {
        delegate.upsert(store)
        if (SyncApplyContext.isSuppressed()) return
        recorder.recordExtensionStoreUpsert(indexUrl = store.indexUrl, name = store.name)
    }

    override suspend fun remove(indexUrl: String) {
        delegate.remove(indexUrl)
        if (SyncApplyContext.isSuppressed()) return
        recorder.recordExtensionStoreDelete(indexUrl = indexUrl)
    }
}
