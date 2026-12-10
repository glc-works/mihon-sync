package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import mihon.feature.search.SearchHistoryStore
import mihon.feature.search.SourceTagHandoff
import mihon.feature.search.TagCatalogService
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.source.service.SourceManager

@AssistedInject
class GlobalSearchViewModel(
    @Assisted initialQuery: String,
    @Assisted initialExtensionFilter: String?,
    @Assisted initialSearchAllSources: Boolean = false,
    sourcePreferences: SourcePreferences,
    sourceManager: SourceManager,
    extensionManager: ExtensionManager,
    networkToLocalManga: NetworkToLocalManga,
    getManga: GetManga,
    preferences: SourcePreferences,
    override val tagCatalogService: TagCatalogService,
    override val searchHistoryStore: SearchHistoryStore,
) : SearchViewModel(
    initialState = State(
        searchQuery = initialQuery,
        sourceFilter = resolveInitialSourceFilter(
            extensionFilter = initialExtensionFilter,
            searchAllSources = initialSearchAllSources,
            hasPinnedSources = sourcePreferences.pinnedSources.get().isNotEmpty(),
        ),
    ),
    sourcePreferences = sourcePreferences,
    sourceManager = sourceManager,
    extensionManager = extensionManager,
    networkToLocalManga = networkToLocalManga,
    getManga = getManga,
    preferences = preferences,
) {

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(
            initialQuery: String,
            initialExtensionFilter: String?,
            initialSearchAllSources: Boolean = false,
        ): GlobalSearchViewModel
    }

    init {
        extensionFilter = initialExtensionFilter
        viewModelScope.launch {
            searchHistoryStore.entries.collectLatest { history ->
                updateState { it.copy(recentSearches = history) }
            }
        }
        if (initialQuery.isNotBlank() || !initialExtensionFilter.isNullOrBlank()) {
            viewModelScope.launch {
                // If user has pinned source IDs from uninstalled/disabled extensions, fall back to All so search actually runs.
                if (state.value.sourceFilter == SourceFilter.PinnedOnly && getEnabledSources().isEmpty()) {
                    updateState { it.copy(sourceFilter = SourceFilter.All) }
                }
                if (extensionFilter == null) {
                    refreshTagCatalog()
                }
                search()
            }
        } else {
            refreshTagCatalog()
        }
    }

    fun prepareSourceHandoff(source: Source) {
        val current = state.value
        tagCatalogService.stashHandoff(
            sourceId = source.id,
            handoff = SourceTagHandoff(
                query = current.searchQuery?.takeIf { it.isNotBlank() },
                includeTagIds = current.includeTagIds,
                excludeTagIds = current.excludeTagIds,
            ),
        )
    }

    override suspend fun getEnabledSources(): List<Source> {
        return super.getEnabledSources()
            .filter { state.value.sourceFilter != SourceFilter.PinnedOnly || "${it.id}" in pinnedSources }
    }

    companion object {
        internal fun resolveInitialSourceFilter(
            extensionFilter: String?,
            searchAllSources: Boolean,
            hasPinnedSources: Boolean,
        ): SourceFilter {
            return if (!extensionFilter.isNullOrEmpty() || searchAllSources || !hasPinnedSources) {
                SourceFilter.All
            } else {
                SourceFilter.PinnedOnly
            }
        }
    }
}
