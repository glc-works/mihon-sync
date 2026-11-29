package mihon.sync.engine

import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Re-entrancy guard attached to the coroutine context while applying incoming remote sync operations or
 * performing an atomic manga migration, so repository decorators never re-emit those writes to `sync_outbox`.
 */
object SyncApplyContext {
    private object Key : CoroutineContext.Key<Element>

    private class Element : AbstractCoroutineContextElement(Key)

    suspend fun isSuppressed(): Boolean = coroutineContext[Key] != null

    suspend fun <T> suppress(block: suspend () -> T): T = withContext(Element()) {
        block()
    }
}
