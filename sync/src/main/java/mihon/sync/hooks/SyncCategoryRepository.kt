package mihon.sync.hooks

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import mihon.sync.engine.SyncApplyContext
import mihon.sync.engine.SyncEventRecorder
import tachiyomi.data.category.CategoryRepositoryImpl
import tachiyomi.domain.category.model.NewCategory
import tachiyomi.domain.category.repository.CategoryRepository

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, replaces = [CategoryRepositoryImpl::class])
class SyncCategoryRepository(
    private val delegate: CategoryRepositoryImpl,
    private val recorder: SyncEventRecorder,
) : CategoryRepository by delegate {

    override suspend fun insert(category: NewCategory) {
        delegate.insert(category)
        if (SyncApplyContext.isSuppressed()) return
        recorder.recordCategoryUpsert(name = category.name, flags = category.flags)
    }

    override suspend fun insertAll(categories: List<NewCategory>) {
        delegate.insertAll(categories)
        if (SyncApplyContext.isSuppressed()) return
        for (cat in categories) {
            recorder.recordCategoryUpsert(name = cat.name, flags = cat.flags)
        }
    }

    override suspend fun updateName(categoryId: Long, name: String) {
        val oldName = if (!SyncApplyContext.isSuppressed()) delegate.get(categoryId)?.name else null
        delegate.updateName(categoryId, name)
        if (SyncApplyContext.isSuppressed()) return
        val updated = delegate.get(categoryId)
        recorder.recordCategoryUpsert(
            name = name,
            previousName = oldName,
            order = updated?.order,
            flags = updated?.flags,
        )
    }

    override suspend fun updateFlags(categoryId: Long, flags: Long) {
        delegate.updateFlags(categoryId, flags)
        if (SyncApplyContext.isSuppressed()) return
        val cat = delegate.get(categoryId) ?: return
        if (!cat.isSystemCategory) {
            recorder.recordCategoryUpsert(name = cat.name, order = cat.order, flags = flags)
        }
    }

    override suspend fun updateAllOrders(orderedIds: List<Long>) {
        delegate.updateAllOrders(orderedIds)
        if (SyncApplyContext.isSuppressed()) return
        val orderedNames = delegate.getAll()
            .filterNot { it.isSystemCategory }
            .sortedBy { it.order }
            .map { it.name }
        recorder.recordCategoryReorder(orderedNames)
    }

    override suspend fun delete(categoryId: Long) {
        val existing = if (!SyncApplyContext.isSuppressed()) delegate.get(categoryId) else null
        delegate.delete(categoryId)
        if (existing != null && !existing.isSystemCategory) {
            recorder.recordCategoryDelete(existing.name)
        }
    }
}
