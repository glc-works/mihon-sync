package eu.kanade.presentation.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.browse.components.BaseSourceItem
import eu.kanade.tachiyomi.ui.browse.source.SourcesViewModel
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceViewModel.Listing
import eu.kanade.tachiyomi.util.system.LocaleHelper
import mihon.feature.common.ContextualEmptyState
import mihon.feature.common.MihonHapticKind
import mihon.feature.common.rememberMihonHaptics
import mihon.feature.search.InlineSourceSearchPill
import mihon.feature.search.SourceGroup
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Explore
import mihon.icons.materialsymbols.rounded.Keep
import mihon.icons.materialsymbols.roundedfilled.Keep
import tachiyomi.domain.source.model.Pin
import tachiyomi.domain.source.model.Source
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ScrollbarLazyColumn
import tachiyomi.presentation.core.components.material.SECONDARY_ALPHA
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.components.material.topSmallPaddingValues
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.theme.header
import tachiyomi.presentation.core.util.plus
import tachiyomi.source.local.isLocal
import androidx.compose.ui.res.stringResource as androidStringResource
import mihon.i18n.fork.R as ForkR

@Composable
fun SourcesScreen(
    state: SourcesViewModel.State,
    contentPadding: PaddingValues,
    onClickItem: (Source, Listing) -> Unit,
    onClickPin: (Source) -> Unit,
    onLongClickItem: (Source) -> Unit,
    sourceGroups: List<SourceGroup> = emptyList(),
    portableSourceIds: Set<Long> = emptySet(),
    onManageGroups: (() -> Unit)? = null,
    onOpenExtensions: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val haptics = rememberMihonHaptics()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filterKey by rememberSaveable { mutableStateOf("ALL") }

    val allSourceItems = remember(state.items) {
        state.items.mapNotNull { (it as? SourceUiModel.Item)?.source }.distinctBy { it.id }
    }
    val availableLanguages = remember(allSourceItems) {
        allSourceItems
            .mapNotNull { it.lang.takeIf { lang -> lang.isNotBlank() && lang != "other" } }
            .distinct()
            .sorted()
    }
    val hasPinned = remember(allSourceItems) { allSourceItems.any { Pin.Pinned in it.pin } }
    val hasPortable = remember(allSourceItems, portableSourceIds) {
        allSourceItems.any { it.id in portableSourceIds }
    }

    val filteredModels = remember(state.items, searchQuery, filterKey, sourceGroups, portableSourceIds) {
        val q = searchQuery.trim().lowercase()
        val isFiltered = q.isNotEmpty() || filterKey != "ALL"
        if (!isFiltered) {
            state.items
        } else {
            val activeGroup = filterKey.removePrefix("GROUP:").takeIf { filterKey.startsWith("GROUP:") }
                ?.let { gid -> sourceGroups.firstOrNull { it.id == gid } }
            val activeLang = filterKey.removePrefix("LANG:").takeIf { filterKey.startsWith("LANG:") }
            val matching = allSourceItems.filter { source ->
                val matchesQuery = q.isEmpty() ||
                    source.name.lowercase().contains(q) ||
                    source.lang.lowercase().contains(q)
                val matchesFilter = when {
                    filterKey == "PINNED" -> Pin.Pinned in source.pin
                    filterKey == "PORTABLE" -> source.id in portableSourceIds
                    activeGroup != null -> source.id in activeGroup.sourceIds
                    activeLang != null -> source.lang == activeLang
                    else -> true
                }
                matchesQuery && matchesFilter
            }
            matching.map { SourceUiModel.Item(it) }
        }
    }

    when {
        state.isLoading -> mihon.feature.common.ListRowSkeleton(contentPadding = contentPadding)
        state.isEmpty -> ContextualEmptyState(
            icon = MaterialSymbols.Rounded.Explore,
            title = stringResource(MR.strings.source_empty_screen),
            actionLabel = if (onOpenExtensions != null) {
                androidStringResource(ForkR.string.empty_action_open_extensions)
            } else {
                null
            },
            onAction = onOpenExtensions,
            modifier = Modifier.padding(contentPadding),
        )
        else -> {
            ScrollbarLazyColumn(
                contentPadding = contentPadding + topSmallPaddingValues,
            ) {
                if (allSourceItems.size > 2) {
                    item(key = "sources_quick_search") {
                        InlineSourceSearchPill(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            placeholder = androidStringResource(ForkR.string.sources_search_placeholder),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    item(key = "sources_quick_filters") {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item(key = "sf_all") {
                                FilterChip(
                                    selected = filterKey == "ALL",
                                    onClick = {
                                        haptics(MihonHapticKind.CHIP_TOGGLE)
                                        filterKey = "ALL"
                                    },
                                    label = { Text(stringResource(MR.strings.all)) },
                                )
                            }
                            if (hasPinned) {
                                item(key = "sf_pinned") {
                                    FilterChip(
                                        selected = filterKey == "PINNED",
                                        onClick = {
                                            haptics(MihonHapticKind.CHIP_TOGGLE)
                                            filterKey = if (filterKey == "PINNED") "ALL" else "PINNED"
                                        },
                                        label = { Text(stringResource(MR.strings.pinned_sources)) },
                                    )
                                }
                            }
                            if (hasPortable) {
                                item(key = "sf_portable") {
                                    FilterChip(
                                        selected = filterKey == "PORTABLE",
                                        onClick = {
                                            haptics(MihonHapticKind.CHIP_TOGGLE)
                                            filterKey = if (filterKey == "PORTABLE") "ALL" else "PORTABLE"
                                        },
                                        label = { Text(androidStringResource(ForkR.string.sources_filter_non_apk)) },
                                    )
                                }
                            }
                            items(sourceGroups, key = { "sf_grp_${it.id}" }) { group ->
                                val key = "GROUP:${group.id}"
                                FilterChip(
                                    selected = filterKey == key,
                                    onClick = { filterKey = if (filterKey == key) "ALL" else key },
                                    label = { Text("${group.name} (${group.sourceIds.size})") },
                                )
                            }
                            if (availableLanguages.size > 1) {
                                items(availableLanguages, key = { "sf_lang_$it" }) { lang ->
                                    val key = "LANG:$lang"
                                    FilterChip(
                                        selected = filterKey == key,
                                        onClick = { filterKey = if (filterKey == key) "ALL" else key },
                                        label = { Text(LocaleHelper.getSourceDisplayName(lang, context)) },
                                    )
                                }
                            }
                            if (onManageGroups != null) {
                                item(key = "sf_add_group") {
                                    AssistChip(
                                        onClick = onManageGroups,
                                        label = { Text(androidStringResource(ForkR.string.source_group_chip_manage)) },
                                    )
                                }
                            }
                        }
                    }
                }

                items(
                    items = filteredModels,
                    contentType = {
                        when (it) {
                            is SourceUiModel.Header -> "header"
                            is SourceUiModel.Item -> "item"
                        }
                    },
                    key = {
                        when (it) {
                            is SourceUiModel.Header -> it.hashCode()
                            is SourceUiModel.Item -> "source-${it.source.key()}"
                        }
                    },
                ) { model ->
                    when (model) {
                        is SourceUiModel.Header -> {
                            SourceHeader(
                                modifier = Modifier.animateItem(),
                                language = model.language,
                            )
                        }
                        is SourceUiModel.Item -> SourceItem(
                            modifier = Modifier.animateItem(),
                            source = model.source,
                            onClickItem = onClickItem,
                            onLongClickItem = onLongClickItem,
                            onClickPin = onClickPin,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceHeader(
    language: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Text(
        text = LocaleHelper.getSourceDisplayName(language, context),
        modifier = modifier
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        style = MaterialTheme.typography.header,
    )
}

@Composable
private fun SourceItem(
    source: Source,
    onClickItem: (Source, Listing) -> Unit,
    onLongClickItem: (Source) -> Unit,
    onClickPin: (Source) -> Unit,
    modifier: Modifier = Modifier,
) {
    BaseSourceItem(
        modifier = modifier,
        source = source,
        onClickItem = { onClickItem(source, Listing.Popular) },
        onLongClickItem = { onLongClickItem(source) },
        action = {
            if (source.supportsLatest) {
                TextButton(onClick = { onClickItem(source, Listing.Latest) }) {
                    Text(
                        text = stringResource(MR.strings.latest),
                        style = LocalTextStyle.current.copy(
                            color = MaterialTheme.colorScheme.primary,
                        ),
                    )
                }
            }
            SourcePinButton(
                isPinned = Pin.Pinned in source.pin,
                onClick = { onClickPin(source) },
            )
        },
    )
}

@Composable
private fun SourcePinButton(
    isPinned: Boolean,
    onClick: () -> Unit,
) {
    val icon = if (isPinned) MaterialSymbols.RoundedFilled.Keep else MaterialSymbols.Rounded.Keep
    val tint = if (isPinned) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onBackground.copy(
            alpha = SECONDARY_ALPHA,
        )
    }
    val description = if (isPinned) MR.strings.action_unpin else MR.strings.action_pin
    IconButton(onClick = onClick) {
        Icon(
            imageVector = icon,
            tint = tint,
            contentDescription = stringResource(description),
        )
    }
}

@Composable
fun SourceOptionsDialog(
    source: Source,
    onClickPin: () -> Unit,
    onClickDisable: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        title = {
            Text(text = source.visualName)
        },
        text = {
            Column {
                val textId = if (Pin.Pinned in source.pin) MR.strings.action_unpin else MR.strings.action_pin
                Text(
                    text = stringResource(textId),
                    modifier = Modifier
                        .clickable(onClick = onClickPin)
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                )
                if (!source.isLocal()) {
                    Text(
                        text = stringResource(MR.strings.action_disable),
                        modifier = Modifier
                            .clickable(onClick = onClickDisable)
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                    )
                }
            }
        },
        onDismissRequest = onDismiss,
        confirmButton = {},
    )
}

sealed interface SourceUiModel {
    data class Item(val source: Source) : SourceUiModel
    data class Header(val language: String) : SourceUiModel
}
