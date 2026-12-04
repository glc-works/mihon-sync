package eu.kanade.tachiyomi.ui.browse.source.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import mihon.feature.search.TagNormalizer
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.CollapsibleBox
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.SelectItem
import tachiyomi.presentation.core.components.SortItem
import tachiyomi.presentation.core.components.TextItem
import tachiyomi.presentation.core.components.TriStateItem
import tachiyomi.presentation.core.components.material.Button
import tachiyomi.presentation.core.i18n.stringResource
import androidx.compose.ui.res.stringResource as androidStringResource
import mihon.i18n.fork.R as ForkR

@Composable
fun SourceFilterDialog(
    onDismissRequest: () -> Unit,
    filters: FilterList,
    onReset: () -> Unit,
    onFilter: () -> Unit,
    onUpdate: (FilterList) -> Unit,
) {
    val updateFilters = { onUpdate(filters) }
    var filterQuery by remember { mutableStateOf("") }
    val normalizedQuery = remember(filterQuery) { filterQuery.trim() }

    AdaptiveSheet(onDismissRequest = onDismissRequest) {
        LazyColumn {
            stickyHeader {
                Column(
                    modifier = Modifier.background(MaterialTheme.colorScheme.background),
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                    ) {
                        TextButton(onClick = {
                            filterQuery = ""
                            onReset()
                        }) {
                            Text(
                                text = stringResource(MR.strings.action_reset),
                                style = LocalTextStyle.current.copy(
                                    color = MaterialTheme.colorScheme.primary,
                                ),
                            )
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        Button(onClick = {
                            onFilter()
                            onDismissRequest()
                        }) {
                            Text(stringResource(MR.strings.action_filter))
                        }
                    }

                    OutlinedTextField(
                        value = filterQuery,
                        onValueChange = { filterQuery = it },
                        placeholder = { Text(androidStringResource(ForkR.string.search_filter_tags_hint)) },
                        singleLine = true,
                        trailingIcon = if (filterQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { filterQuery = "" }) {
                                    Icon(imageVector = MaterialSymbols.Rounded.Close, contentDescription = null)
                                }
                            }
                        } else {
                            null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                    HorizontalDivider()
                }
            }

            items(filters) {
                FilterItem(
                    filter = it,
                    searchQuery = normalizedQuery,
                    onUpdate = updateFilters,
                )
            }
        }
    }
}

@Composable
private fun FilterItem(
    filter: Filter<*>,
    searchQuery: String,
    onUpdate: () -> Unit,
) {
    if (searchQuery.isNotEmpty()) {
        when (filter) {
            is Filter.Header, is Filter.Separator -> return
            is Filter.Group<*> -> {
                val children = filter.state.filterIsInstance<Filter<*>>()
                val matchingChildren = if (matchesFilterLabel(filter.name, searchQuery)) {
                    children
                } else {
                    children.filter { matchesFilterLabel(it.name, searchQuery) }
                }
                if (matchingChildren.isEmpty()) return
                Column {
                    HeadingItem(filter.name)
                    matchingChildren.forEach { child ->
                        FilterItem(filter = child, searchQuery = "", onUpdate = onUpdate)
                    }
                }
                return
            }
            is Filter.Select<*> -> {
                val matchesSelf = matchesFilterLabel(filter.name, searchQuery) ||
                    filter.values.any { matchesFilterLabel(it?.toString().orEmpty(), searchQuery) }
                if (!matchesSelf) return
            }
            else -> {
                if (!matchesFilterLabel(filter.name, searchQuery)) return
            }
        }
    }

    when (filter) {
        is Filter.Header -> {
            HeadingItem(filter.name)
        }
        is Filter.Separator -> {
            HorizontalDivider()
        }
        is Filter.CheckBox -> {
            CheckboxItem(
                label = filter.name,
                checked = filter.state,
            ) {
                filter.state = !filter.state
                onUpdate()
            }
        }
        is Filter.TriState -> {
            TriStateItem(
                label = filter.name,
                state = filter.state.toTriStateFilter(),
            ) {
                filter.state = filter.state.toTriStateFilter().next().toTriStateInt()
                onUpdate()
            }
        }
        is Filter.Text -> {
            TextItem(
                label = filter.name,
                value = filter.state,
            ) {
                filter.state = it
                onUpdate()
            }
        }
        is Filter.Select<*> -> {
            SelectItem(
                label = filter.name,
                options = filter.values,
                selectedIndex = filter.state,
            ) {
                filter.state = it
                onUpdate()
            }
        }
        is Filter.Sort -> {
            CollapsibleBox(
                heading = filter.name,
            ) {
                Column {
                    filter.values.mapIndexed { index, item ->
                        val sortAscending = filter.state?.ascending
                            ?.takeIf { index == filter.state?.index }
                        SortItem(
                            label = item,
                            sortDescending = if (sortAscending != null) !sortAscending else null,
                            onClick = {
                                val ascending = if (index == filter.state?.index) {
                                    !filter.state!!.ascending
                                } else {
                                    filter.state?.ascending ?: true
                                }
                                filter.state = Filter.Sort.Selection(
                                    index = index,
                                    ascending = ascending,
                                )
                                onUpdate()
                            },
                        )
                    }
                }
            }
        }
        is Filter.Group<*> -> {
            CollapsibleBox(
                heading = filter.name,
            ) {
                Column {
                    filter.state
                        .filterIsInstance<Filter<*>>()
                        .map { FilterItem(filter = it, searchQuery = "", onUpdate = onUpdate) }
                }
            }
        }
    }
}

private fun matchesFilterLabel(label: String, query: String): Boolean {
    if (label.contains(query, ignoreCase = true)) return true
    val lowerQuery = query.lowercase()
    val normQuery = TagNormalizer.normalizeKey(query)
    val canonicalQuery = TagNormalizer.canonicalize(query)
    val canonicalLabel = TagNormalizer.canonicalize(label) ?: return false
    if (canonicalQuery != null && canonicalLabel.id == canonicalQuery.id) return true
    if (canonicalLabel.displayName.contains(query, ignoreCase = true)) return true
    if (normQuery.isNotEmpty() && canonicalLabel.id.contains(normQuery)) return true
    val synonyms = TagNormalizer.knownSynonymsFor(canonicalLabel.id)
    return synonyms.any { it.contains(lowerQuery) || (normQuery.isNotEmpty() && it.contains(normQuery)) }
}

private fun Int.toTriStateFilter(): TriState {
    return when (this) {
        Filter.TriState.STATE_IGNORE -> TriState.DISABLED
        Filter.TriState.STATE_INCLUDE -> TriState.ENABLED_IS
        Filter.TriState.STATE_EXCLUDE -> TriState.ENABLED_NOT
        else -> TriState.DISABLED
    }
}

private fun TriState.toTriStateInt(): Int {
    return when (this) {
        TriState.DISABLED -> Filter.TriState.STATE_IGNORE
        TriState.ENABLED_IS -> Filter.TriState.STATE_INCLUDE
        TriState.ENABLED_NOT -> Filter.TriState.STATE_EXCLUDE
    }
}
