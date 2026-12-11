package eu.kanade.presentation.browse.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SourceFilter
import eu.kanade.tachiyomi.util.system.LocaleHelper
import mihon.feature.search.CanonicalTag
import mihon.feature.search.SourceGroup
import mihon.feature.search.TagNormalizer
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.DoneAll
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.icons.materialsymbols.rounded.Keep
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.TravelExplore
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import androidx.compose.ui.res.stringResource as androidStringResource
import mihon.i18n.fork.R as ForkR

@Composable
fun GlobalSearchToolbar(
    searchQuery: String?,
    progress: Int,
    total: Int,
    navigateUp: () -> Unit,
    onChangeSearchQuery: (String?) -> Unit,
    onSearch: (String) -> Unit,
    hideSourceFilter: Boolean,
    sourceFilter: SourceFilter,
    onChangeSearchFilter: (SourceFilter) -> Unit,
    onlyShowHasResults: Boolean,
    onToggleResults: () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior,
    includeTagIds: List<String> = emptyList(),
    excludeTagIds: List<String> = emptyList(),
    tagCatalog: Map<String, CanonicalTag> = emptyMap(),
    tagSuggestions: List<CanonicalTag> = emptyList(),
    showInlineTagSuggestions: Boolean = false,
    onSelectSuggestedTag: (CanonicalTag) -> Unit = {},
    onCycleActiveTag: (String) -> Unit = {},
    onClearTags: () -> Unit = {},
    selectedSourceCount: Int = 0,
    activeSourceGroupId: String? = null,
    selectedLanguage: String? = null,
    availableLanguages: List<String> = emptyList(),
    sourceGroups: List<SourceGroup> = emptyList(),
    sortByRelevance: Boolean = true,
    onOpenSourcePicker: (() -> Unit)? = null,
    onCycleLanguage: (() -> Unit)? = null,
    onSelectSourceGroup: ((SourceGroup) -> Unit)? = null,
    onOpenGroupManager: (() -> Unit)? = null,
    onToggleSortByRelevance: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
        Box {
            SearchToolbar(
                searchQuery = searchQuery,
                onChangeSearchQuery = onChangeSearchQuery,
                onSearch = onSearch,
                onClickCloseSearch = navigateUp,
                navigateUp = navigateUp,
                scrollBehavior = scrollBehavior,
            )
            if (total > 0 && progress < total) {
                if (progress == 0) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { progress / total.toFloat() },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth(),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = MaterialTheme.padding.small),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!hideSourceFilter) {
                val usingCustomOrGroup = selectedSourceCount > 0 || activeSourceGroupId != null
                FilterChip(
                    selected = !usingCustomOrGroup && sourceFilter == SourceFilter.PinnedOnly,
                    onClick = { onChangeSearchFilter(SourceFilter.PinnedOnly) },
                    leadingIcon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Keep,
                            contentDescription = null,
                            modifier = Modifier
                                .size(FilterChipDefaults.IconSize),
                        )
                    },
                    label = {
                        Text(text = stringResource(MR.strings.pinned_sources))
                    },
                )
                FilterChip(
                    selected = !usingCustomOrGroup && sourceFilter == SourceFilter.All,
                    onClick = { onChangeSearchFilter(SourceFilter.All) },
                    leadingIcon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.DoneAll,
                            contentDescription = null,
                            modifier = Modifier
                                .size(FilterChipDefaults.IconSize),
                        )
                    },
                    label = {
                        Text(text = stringResource(MR.strings.all))
                    },
                )
                if (onOpenSourcePicker != null) {
                    val customPicked = selectedSourceCount > 0 && activeSourceGroupId == null
                    FilterChip(
                        selected = customPicked,
                        onClick = onOpenSourcePicker,
                        leadingIcon = {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.TravelExplore,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        },
                        label = {
                            Text(
                                text = if (customPicked) {
                                    androidStringResource(
                                        ForkR.string.tracker_import_sources_selected_count,
                                        selectedSourceCount,
                                    )
                                } else {
                                    androidStringResource(ForkR.string.search_pick_sources_chip)
                                },
                            )
                        },
                    )
                }
                if (availableLanguages.size > 1 && onCycleLanguage != null) {
                    FilterChip(
                        selected = selectedLanguage != null,
                        onClick = onCycleLanguage,
                        leadingIcon = {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Public,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        },
                        label = {
                            Text(
                                text = selectedLanguage?.let {
                                    LocaleHelper.getSourceDisplayName(it, context)
                                } ?: androidStringResource(ForkR.string.search_language_all_chip),
                            )
                        },
                    )
                }
                if (onSelectSourceGroup != null) {
                    sourceGroups.forEach { group ->
                        FilterChip(
                            selected = activeSourceGroupId == group.id,
                            onClick = { onSelectSourceGroup(group) },
                            label = { Text("${group.name} (${group.sourceIds.size})") },
                        )
                    }
                }
                if (onOpenGroupManager != null) {
                    AssistChip(
                        onClick = onOpenGroupManager,
                        label = { Text(androidStringResource(ForkR.string.source_group_chip_manage)) },
                    )
                }

                VerticalDivider(modifier = Modifier.height(FilterChipDefaults.Height))
            }

            FilterChip(
                selected = onlyShowHasResults,
                onClick = { onToggleResults() },
                leadingIcon = {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.FilterList,
                        contentDescription = null,
                        modifier = Modifier
                            .size(FilterChipDefaults.IconSize),
                    )
                },
                label = {
                    Text(text = stringResource(MR.strings.has_results))
                },
            )
            if (onToggleSortByRelevance != null) {
                FilterChip(
                    selected = sortByRelevance,
                    onClick = onToggleSortByRelevance,
                    label = {
                        Text(text = androidStringResource(ForkR.string.search_sort_best_match))
                    },
                )
            }
        }

        if (includeTagIds.isNotEmpty() || excludeTagIds.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = MaterialTheme.padding.small),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                includeTagIds.forEach { tagId ->
                    val label = tagCatalog[tagId]?.displayName ?: TagNormalizer.displayNameFor(tagId, emptyList())
                    FilterChip(
                        selected = true,
                        onClick = { onCycleActiveTag(tagId) },
                        label = { Text(text = "+$label") },
                    )
                }
                excludeTagIds.forEach { tagId ->
                    val label = tagCatalog[tagId]?.displayName ?: TagNormalizer.displayNameFor(tagId, emptyList())
                    FilterChip(
                        selected = true,
                        onClick = { onCycleActiveTag(tagId) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                        label = { Text(text = "-$label") },
                    )
                }
                AssistChip(
                    onClick = onClearTags,
                    label = { Text(text = androidStringResource(ForkR.string.search_clear_tags)) },
                )
            }
        }

        val hasQueryOrTags = !searchQuery.isNullOrBlank() || includeTagIds.isNotEmpty() || excludeTagIds.isNotEmpty()
        if (!hideSourceFilter && showInlineTagSuggestions && hasQueryOrTags && tagSuggestions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = MaterialTheme.padding.small),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tagSuggestions.take(10).forEach { tag ->
                    SuggestionChip(
                        onClick = { onSelectSuggestedTag(tag) },
                        label = { Text(text = "+${tag.displayName} (${tag.supportedSourceCount})") },
                    )
                }
            }
        }

        HorizontalDivider()
    }
}
