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
import mihon.feature.search.SourceGroupStore
import mihon.feature.search.SourcePickerEntry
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
    private val sourceGroupStore: SourceGroupStore,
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
            val baseSources = getBaseEnabledSources()
            val pickerEntries = baseSources.map { src ->
                SourcePickerEntry(
                    id = src.id,
                    name = src.name,
                    lang = src.lang,
                    isPinned = "${src.id}" in pinnedSources,
                )
            }
            val langs = baseSources
                .mapNotNull { it.lang.takeIf { lang -> lang.isNotBlank() && lang != "other" } }
                .distinct()
                .sorted()
            updateState {
                it.copy(
                    availableSources = pickerEntries,
                    availableLanguages = langs,
                )
            }
        }

        viewModelScope.launch {
            searchHistoryStore.entries.collectLatest { history ->
                updateState { it.copy(recentSearches = history) }
            }
        }
        viewModelScope.launch {
            sourceGroupStore.groups.collectLatest { groups ->
                updateState { current ->
                    val activeStillExists = current.activeSourceGroupId != null &&
                        groups.any { it.id == current.activeSourceGroupId }
                    current.copy(
                        sourceGroups = groups,
                        activeSourceGroupId = if (activeStillExists) current.activeSourceGroupId else null,
                    )
                }
            }
        }
        if (initialQuery.isNotBlank() || !initialExtensionFilter.isNullOrBlank()) {
            viewModelScope.launch {
                // If user has pinned source IDs from uninstalled/disabled extensions, fall back to All so search actually runs.
                if (state.value.sourceFilter == SourceFilter.PinnedOnly && getEnabledSources().isEmpty()) {
                    updateState { it.copy(sourceFilter = SourceFilter.All) }
                }
                refreshTagCatalog()
                search()
            }
        } else {
            refreshTagCatalog()
        }
    }

    fun saveSourceGroup(name: String, sourceIds: Set<Long>, existingId: String?) {
        val saved = sourceGroupStore.saveGroup(name, sourceIds, existingId)
        if (saved != null) {
            selectSourceGroup(saved)
        }
    }

    fun deleteSourceGroup(groupId: String) {
        val wasActive = state.value.activeSourceGroupId == groupId
        sourceGroupStore.deleteGroup(groupId)
        if (wasActive) {
            selectSourceGroup(null)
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
        val current = state.value
        return super.getEnabledSources()
            .filter { source ->
                val matchesScope = if (current.selectedSourceIds.isNotEmpty()) {
                    source.id in current.selectedSourceIds
                } else {
                    current.sourceFilter != SourceFilter.PinnedOnly || "${source.id}" in pinnedSources
                }
                val matchesLanguage = current.selectedLanguage == null || source.lang == current.selectedLanguage
                matchesScope && matchesLanguage
            }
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
