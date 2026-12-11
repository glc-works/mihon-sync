package mihon.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import coil3.compose.AsyncImage
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Refresh
import tachiyomi.presentation.core.components.material.Scaffold
import mihon.i18n.fork.R as ForkR

@Serializable
data object LibraryDuplicatesScreen : NavKey {

    @Composable
    fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.current
        val resolver = remember { context.appGraph.libraryDuplicateResolverService }
        val scope = rememberCoroutineScope()

        var isLoading by remember { mutableStateOf(true) }
        var isResolvingKey by remember { mutableStateOf<String?>(null) }
        var groups by remember { mutableStateOf<List<LibraryDuplicateGroup>>(emptyList()) }
        var ignoredKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
        var saveAsFallback by remember { mutableStateOf(true) }
        var refreshTick by remember { mutableIntStateOf(0) }
        val selectedKeepByGroup = remember { mutableStateMapOf<String, Long>() }

        LaunchedEffect(refreshTick) {
            isLoading = true
            try {
                val detected = resolver.scanActiveProfileDuplicates()
                groups = detected
                detected.forEach { g ->
                    if (g.groupKey !in selectedKeepByGroup) {
                        selectedKeepByGroup[g.groupKey] = g.recommendedKeepId
                    }
                }
            } finally {
                isLoading = false
            }
        }

        val visibleGroups = remember(groups, ignoredKeys) {
            groups.filterNot { it.groupKey in ignoredKeys }
        }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(ForkR.string.library_duplicates_title),
                    subtitle = if (!isLoading && visibleGroups.isNotEmpty()) {
                        stringResource(ForkR.string.library_duplicates_group_count, visibleGroups.size)
                    } else {
                        null
                    },
                    navigateUp = navigator::pop,
                    actions = {
                        AppBarActions(
                            listOf(
                                AppBar.Action(
                                    title = stringResource(ForkR.string.library_duplicates_rescan),
                                    icon = MaterialSymbols.Rounded.Refresh,
                                    enabled = !isLoading && isResolvingKey == null,
                                    onClick = {
                                        ignoredKeys = emptySet()
                                        refreshTick++
                                    },
                                ),
                            ),
                        )
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { contentPadding ->
            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(contentPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 2.5.dp)
                            Text(
                                text = stringResource(ForkR.string.library_duplicates_scanning),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                visibleGroups.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(contentPadding)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(ForkR.string.library_duplicates_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = contentPadding.calculateTopPadding() + 10.dp,
                            bottom = contentPadding.calculateBottomPadding() + 20.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        item(key = "fallback_toggle_card") {
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = stringResource(ForkR.string.library_duplicates_fallback_toggle),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = stringResource(ForkR.string.library_duplicates_fallback_subtitle),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = saveAsFallback,
                                        onCheckedChange = { saveAsFallback = it },
                                    )
                                }
                            }
                        }

                        items(visibleGroups, key = { it.groupKey }) { group ->
                            val selectedId = selectedKeepByGroup[group.groupKey] ?: group.recommendedKeepId
                            val busy = isResolvingKey == group.groupKey
                            DuplicateGroupCard(
                                group = group,
                                selectedKeepId = selectedId,
                                busy = busy,
                                enabled = isResolvingKey == null,
                                onSelectKeep = { selectedKeepByGroup[group.groupKey] = it },
                                onOpenManga = { navigator.push(MangaRoute(it)) },
                                onIgnore = { ignoredKeys = ignoredKeys + group.groupKey },
                                onResolve = { mode ->
                                    scope.launch {
                                        isResolvingKey = group.groupKey
                                        try {
                                            val summary = resolver.resolveGroup(
                                                group = group,
                                                keepMangaId = selectedId,
                                                mode = mode,
                                                saveRemovedAsFallback = saveAsFallback,
                                            )
                                            groups = groups.filterNot { it.groupKey == group.groupKey }
                                            val msg = if (mode == DuplicateResolutionMode.SMART_MERGE) {
                                                context.getString(
                                                    ForkR.string.library_duplicates_merged_toast,
                                                    summary.removedCount,
                                                    summary.chaptersMarkedRead,
                                                    summary.trackersTransferred,
                                                )
                                            } else {
                                                context.getString(
                                                    ForkR.string.library_duplicates_removed_toast,
                                                    summary.removedCount,
                                                )
                                            }
                                            context.toast(msg)
                                        } finally {
                                            isResolvingKey = null
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DuplicateGroupCard(
    group: LibraryDuplicateGroup,
    selectedKeepId: Long,
    busy: Boolean,
    enabled: Boolean,
    onSelectKeep: (Long) -> Unit,
    onOpenManga: (Long) -> Unit,
    onIgnore: () -> Unit,
    onResolve: (DuplicateResolutionMode) -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (group.reason == DuplicateMatchReason.SHARED_TRACKER) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                ) {
                    Text(
                        text = when (group.reason) {
                            DuplicateMatchReason.SHARED_TRACKER ->
                                stringResource(ForkR.string.library_duplicates_reason_tracker)
                            DuplicateMatchReason.EXACT_NORMALIZED_TITLE ->
                                stringResource(ForkR.string.library_duplicates_reason_exact_title)
                            DuplicateMatchReason.SIMILAR_TITLE ->
                                stringResource(ForkR.string.library_duplicates_reason_similar_title)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (group.reason == DuplicateMatchReason.SHARED_TRACKER) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                TextButton(
                    onClick = onIgnore,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(ForkR.string.library_duplicates_ignore),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                group.items.forEach { item ->
                    val selected = item.mangaId == selectedKeepId
                    val recommended = item.mangaId == group.recommendedKeepId
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(enabled = enabled) { onSelectKeep(item.mangaId) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(44.dp)
                                    .aspectRatio(2f / 3f)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { onOpenManga(item.mangaId) },
                            ) {
                                AsyncImage(
                                    model = item.thumbnailUrl,
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.matchParentSize(),
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (recommended) {
                                        Surface(
                                            shape = RoundedCornerShape(50),
                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                        ) {
                                            Text(
                                                text = stringResource(ForkR.string.library_duplicates_recommended),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = item.sourceName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val progressText = if (item.maxReadChapter > 0.0) {
                                    stringResource(
                                        ForkR.string.library_duplicates_meta_with_read,
                                        formatChapterNumber(item.maxReadChapter),
                                        item.readChapters,
                                        item.totalChapters,
                                        item.trackerCount,
                                    )
                                } else {
                                    stringResource(
                                        ForkR.string.library_duplicates_meta_no_read,
                                        item.totalChapters,
                                        item.trackerCount,
                                    )
                                }
                                Text(
                                    text = progressText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.categoryNames.isNotEmpty()) {
                                    Text(
                                        text = item.categoryNames.joinToString(", "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            RadioButton(
                                selected = selected,
                                enabled = enabled,
                                onClick = { onSelectKeep(item.mangaId) },
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { onResolve(DuplicateResolutionMode.KEEP_ONLY) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = stringResource(ForkR.string.library_duplicates_keep_only_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = { onResolve(DuplicateResolutionMode.SMART_MERGE) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(
                            text = stringResource(ForkR.string.library_duplicates_merge_action),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
