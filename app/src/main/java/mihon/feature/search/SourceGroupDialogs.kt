package mihon.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Edit
import mihon.icons.materialsymbols.rounded.Search
import mihon.i18n.fork.R as ForkR

data class SourcePickerEntry(
    val id: Long,
    val name: String,
    val lang: String,
    val isPinned: Boolean = false,
)

/**
 * Searchable multi-select source picker dialog for Global Search.
 */
@Composable
fun MultiSourcePickerDialog(
    sources: List<SourcePickerEntry>,
    initialSelectedIds: Set<Long>,
    onApply: (Set<Long>) -> Unit,
    onSaveAsGroup: ((Set<Long>) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedIds by remember(initialSelectedIds) { mutableStateOf(initialSelectedIds) }

    val filtered = remember(sources, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            sources
        } else {
            sources.filter { it.name.lowercase().contains(q) || it.lang.lowercase().contains(q) }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.80f),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 8.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(ForkR.string.search_pick_sources_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (selectedIds.isNotEmpty()) {
                        TextButton(
                            onClick = { selectedIds = emptySet() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(stringResource(ForkR.string.search_pick_sources_clear))
                        }
                    }
                }

                InlineSourceSearchPill(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(ForkR.string.tracker_import_source_picker_search),
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(filtered, key = { it.id }) { source ->
                        val checked = source.id in selectedIds
                        SourceChecklistRow(
                            source = source,
                            checked = checked,
                            onToggle = {
                                selectedIds = if (checked) selectedIds - source.id else selectedIds + source.id
                            },
                        )
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onSaveAsGroup != null && selectedIds.isNotEmpty()) {
                        TextButton(
                            onClick = { onSaveAsGroup(selectedIds) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = stringResource(ForkR.string.source_group_save_preset),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    OutlinedButton(onClick = onDismiss) {
                        Text(stringResource(ForkR.string.tracker_bulk_autotrack_close))
                    }
                    Button(
                        onClick = {
                            onApply(selectedIds)
                            onDismiss()
                        },
                    ) {
                        Text(
                            text = if (selectedIds.isEmpty()) {
                                stringResource(ForkR.string.source_group_use_default)
                            } else {
                                stringResource(ForkR.string.search_pick_sources_apply, selectedIds.size)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Dialog to create, edit, or delete reusable Source Group presets (e.g. "Manhwa", "Indo", "Manga EN").
 */
@Composable
fun SourceGroupManagerDialog(
    groups: List<SourceGroup>,
    sources: List<SourcePickerEntry>,
    prefillSourceIds: Set<Long>? = null,
    onSaveGroup: (name: String, sourceIds: Set<Long>, existingId: String?) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var editingId by remember { mutableStateOf<String?>(null) }
    var isEditing by remember(prefillSourceIds) { mutableStateOf(prefillSourceIds != null) }
    var draftName by remember { mutableStateOf("") }
    var draftSourceIds by remember(prefillSourceIds) { mutableStateOf(prefillSourceIds ?: emptySet()) }
    var searchQuery by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.82f),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 8.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (isEditing) {
                            stringResource(ForkR.string.source_group_editor_title)
                        } else {
                            stringResource(ForkR.string.source_group_manager_title)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!isEditing) {
                        TextButton(
                            onClick = {
                                editingId = null
                                draftName = ""
                                draftSourceIds = emptySet()
                                searchQuery = ""
                                isEditing = true
                            },
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(stringResource(ForkR.string.source_group_new))
                        }
                    }
                }

                if (isEditing) {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it },
                        singleLine = true,
                        label = { Text(stringResource(ForkR.string.source_group_name_label)) },
                        placeholder = { Text(stringResource(ForkR.string.source_group_name_placeholder)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    InlineSourceSearchPill(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        placeholder = stringResource(ForkR.string.tracker_import_source_picker_search),
                    )
                    val filtered = remember(sources, searchQuery) {
                        val q = searchQuery.trim().lowercase()
                        if (q.isEmpty()) {
                            sources
                        } else {
                            sources.filter { it.name.lowercase().contains(q) || it.lang.lowercase().contains(q) }
                        }
                    }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(filtered, key = { it.id }) { source ->
                            val checked = source.id in draftSourceIds
                            SourceChecklistRow(
                                source = source,
                                checked = checked,
                                onToggle = {
                                    draftSourceIds = if (checked) {
                                        draftSourceIds - source.id
                                    } else {
                                        draftSourceIds + source.id
                                    }
                                },
                            )
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (prefillSourceIds != null) {
                                    onDismiss()
                                } else {
                                    isEditing = false
                                }
                            },
                        ) {
                            Text(stringResource(ForkR.string.tracker_import_back))
                        }
                        Button(
                            enabled = draftName.trim().isNotEmpty() && draftSourceIds.isNotEmpty(),
                            onClick = {
                                onSaveGroup(draftName.trim(), draftSourceIds, editingId)
                                if (prefillSourceIds != null) {
                                    onDismiss()
                                } else {
                                    isEditing = false
                                }
                            },
                        ) {
                            Text(stringResource(ForkR.string.source_group_save_action, draftSourceIds.size))
                        }
                    }
                } else {
                    if (groups.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(ForkR.string.source_group_empty_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(groups, key = { it.id }) { group ->
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = group.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Text(
                                                text = stringResource(
                                                    ForkR.string.tracker_import_sources_selected_count,
                                                    group.sourceIds.size,
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                editingId = group.id
                                                draftName = group.name
                                                draftSourceIds = group.sourceIds
                                                searchQuery = ""
                                                isEditing = true
                                            },
                                        ) {
                                            Icon(
                                                imageVector = MaterialSymbols.Rounded.Edit,
                                                contentDescription = null,
                                            )
                                        }
                                        IconButton(onClick = { onDeleteGroup(group.id) }) {
                                            Icon(
                                                imageVector = MaterialSymbols.Rounded.Delete,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Button(onClick = onDismiss) {
                            Text(stringResource(ForkR.string.tracker_import_hide_target))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun InlineSourceSearchPill(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Close,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { onQueryChange("") },
                )
            }
        }
    }
}

@Composable
private fun SourceChecklistRow(
    source: SourcePickerEntry,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (checked) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggle),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = source.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = source.lang.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Checkbox(checked = checked, onCheckedChange = { onToggle() })
        }
    }
}
