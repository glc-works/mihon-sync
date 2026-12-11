package mihon.feature.library

import androidx.compose.runtime.Immutable
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.library.model.LibraryManga

enum class LibraryFilterKey {
    DOWNLOADED,
    UNREAD,
    STARTED,
    BOOKMARKED,
    COMPLETED,
    INTERVAL_CUSTOM,
    CLOUD_SYNC,
    NSFW,
    TRACKER,
}

@Immutable
data class ActiveLibraryFilterChip(
    val key: LibraryFilterKey,
    val state: TriState,
    val trackerId: Int? = null,
    val trackerName: String? = null,
) {
    val isExcluded: Boolean
        get() = state == TriState.ENABLED_NOT
}

object LibraryFlowInsights {

    const val DEFAULT_CONTINUE_READING_LIMIT = 6

    fun collectActiveFilters(
        filterDownloaded: TriState,
        filterUnread: TriState,
        filterStarted: TriState,
        filterBookmarked: TriState,
        filterCompleted: TriState,
        filterIntervalCustom: TriState,
        filterCloudSync: TriState,
        filterNsfw: TriState,
        trackerFilters: List<Triple<Int, String, TriState>> = emptyList(),
    ): List<ActiveLibraryFilterChip> {
        val result = mutableListOf<ActiveLibraryFilterChip>()
        fun addIfActive(key: LibraryFilterKey, state: TriState) {
            if (state != TriState.DISABLED) {
                result.add(ActiveLibraryFilterChip(key = key, state = state))
            }
        }
        addIfActive(LibraryFilterKey.DOWNLOADED, filterDownloaded)
        addIfActive(LibraryFilterKey.UNREAD, filterUnread)
        addIfActive(LibraryFilterKey.STARTED, filterStarted)
        addIfActive(LibraryFilterKey.BOOKMARKED, filterBookmarked)
        addIfActive(LibraryFilterKey.COMPLETED, filterCompleted)
        addIfActive(LibraryFilterKey.INTERVAL_CUSTOM, filterIntervalCustom)
        addIfActive(LibraryFilterKey.CLOUD_SYNC, filterCloudSync)
        addIfActive(LibraryFilterKey.NSFW, filterNsfw)
        for ((trackerId, trackerName, state) in trackerFilters) {
            if (state != TriState.DISABLED) {
                result.add(
                    ActiveLibraryFilterChip(
                        key = LibraryFilterKey.TRACKER,
                        state = state,
                        trackerId = trackerId,
                        trackerName = trackerName,
                    ),
                )
            }
        }
        return result
    }

    /**
     * Selects up to [limit] most recently read titles that still have unread chapters,
     * deduplicated by manga id and ordered newest-read first.
     */
    fun selectContinueReadingItems(
        items: List<LibraryManga>,
        limit: Int = DEFAULT_CONTINUE_READING_LIMIT,
    ): List<LibraryManga> {
        if (items.isEmpty() || limit <= 0) return emptyList()
        return items
            .asSequence()
            .filter { it.lastRead != null && it.totalChapters > 0 && it.unreadCount > 0 }
            .distinctBy { it.id }
            .sortedByDescending { it.lastRead }
            .take(limit)
            .toList()
    }

    /**
     * Returns the reading progress fraction in `(0f, 1f]` for a library cover card,
     * or `null` when the title has no chapters or 0 chapters read so unread covers stay clean.
     */
    fun computeCoverProgressFraction(libraryManga: LibraryManga): Float? {
        if (libraryManga.totalChapters <= 0L || libraryManga.readCount <= 0L) return null
        return (libraryManga.readCount.toFloat() / libraryManga.totalChapters.toFloat()).coerceIn(0f, 1f)
    }
}
