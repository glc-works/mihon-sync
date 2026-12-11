package mihon.feature.tracking

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.core.navigation.GlobalSearchRoute
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Folder
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.rounded.SwapCalls
import tachiyomi.domain.category.model.Category
import kotlin.math.roundToInt
import mihon.i18n.fork.R as ForkR

private enum class ImportStep {
    PICK_TITLES,
    REVIEW_MATCHES,
}

/**
 * Clean, spacious 2-step "Import from Tracker" sheet:
 * - Step 1: Compact search pill, single status chip strip, collapsible Target Source/Category bar,
 *   and full-height breathable manga checklist.
 * - Step 2: Live streaming source matches with source switcher, 1-tap manual search fallback,
 *   and 1-tap Library import + chapter progress restoration + tracker binding.
 */
@Composable
fun TrackerLibraryImportDialog(
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val trackerManager = remember { context.appGraph.trackerManager }
    val importService = remember { context.appGraph.trackerLibraryImportService }
    val getCategories = remember { context.appGraph.getCategories }
    val profileManager = remember { context.appGraph.profileManager }

    val importableTrackers = remember {
        trackerManager.loggedInTrackers().filter { it is TrackerListImportable }
    }

    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(ImportStep.PICK_TITLES) }
    var selectedTracker by remember { mutableStateOf<Tracker?>(importableTrackers.firstOrNull()) }

    var isLoadingRemote by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var remoteEntries by remember { mutableStateOf<List<TrackerRemoteListEntry>>(emptyList()) }

    var enabledStatuses by remember {
        mutableStateOf(
            setOf(
                TrackerImportStatus.READING,
                TrackerImportStatus.PLAN_TO_READ,
                TrackerImportStatus.REREADING,
            ),
        )
    }
    var searchQuery by remember { mutableStateOf("") }
    var selectedRemoteIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    var eligibleSources by remember { mutableStateOf<List<Source>>(emptyList()) }
    var selectedSourceIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    var visibleCategories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var selectedCategoryIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showSourcePicker by remember { mutableStateOf(false) }
    var showCategoryPicker by remember { mutableStateOf(false) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var isMatching by remember { mutableStateOf(false) }
    var matchDone by remember { mutableIntStateOf(0) }
    var matchTotal by remember { mutableIntStateOf(0) }
    var matchResults by remember { mutableStateOf<List<TrackerImportMatchResult>>(emptyList()) }
    var importCheckedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    var isImporting by remember { mutableStateOf(false) }
    var importDone by remember { mutableIntStateOf(0) }
    var importTotal by remember { mutableIntStateOf(0) }

    fun cancelActiveWork() {
        activeJob?.cancel()
        activeJob = null
    }

    DisposableEffect(Unit) {
        onDispose { cancelActiveWork() }
    }

    LaunchedEffect(Unit) {
        eligibleSources = importService.getEligibleSources()
        val profileState = profileManager.state.value
        val cats = getCategories.await()
            .filterNot { it.isSystemCategory }
            .filter { profileState.isCategoryVisible(it.id) }
        visibleCategories = cats
        if (!profileState.activeProfile.isDefault && cats.isNotEmpty()) {
            selectedCategoryIds = setOf(cats.first().id)
        }
    }

    LaunchedEffect(selectedTracker?.id) {
        val tracker = selectedTracker ?: return@LaunchedEffect
        cancelActiveWork()
        step = ImportStep.PICK_TITLES
        showSourcePicker = false
        showCategoryPicker = false
        isLoadingRemote = true
        loadError = null
        remoteEntries = emptyList()
        selectedRemoteIds = emptySet()
        matchResults = emptyList()
        importCheckedIds = emptySet()

        try {
            remoteEntries = importService.fetchMissingRemoteEntries(tracker)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e.message ?: e::class.simpleName
        } finally {
            isLoadingRemote = false
        }
    }

    val filteredEntries = remember(remoteEntries, enabledStatuses, searchQuery) {
        val q = searchQuery.trim().lowercase()
        remoteEntries.filter { entry ->
            entry.status in enabledStatuses &&
                (
                    q.isEmpty() ||
                        entry.title.lowercase().contains(q) ||
                        entry.altTitles.any { it.lowercase().contains(q) }
                    )
        }
    }

    fun startMatching() {
        val picked = filteredEntries
            .filter { it.remoteId in selectedRemoteIds }
            .take(TrackerLibraryImportService.MAX_BATCH_MATCH_ITEMS)
        if (picked.isEmpty()) return

        val explicitSources = selectedSourceIds.isNotEmpty()
        val sourcesToSearch = if (explicitSources) {
            eligibleSources.filter { it.id in selectedSourceIds }
        } else {
            eligibleSources
        }
        if (sourcesToSearch.isEmpty()) return

        cancelActiveWork()
        showSourcePicker = false
        showCategoryPicker = false
        step = ImportStep.REVIEW_MATCHES
        matchResults = emptyList()
        importCheckedIds = emptySet()
        matchDone = 0
        matchTotal = picked.size
        isMatching = true

        activeJob = scope.launch {
            try {
                val finalSorted = importService.findSourceMatches(
                    entries = picked,
                    targetSources = sourcesToSearch,
                    explicitSelection = explicitSources,
                    onProgress = { done, total ->
                        scope.launch(Dispatchers.Main.immediate) {
                            matchDone = done
                            matchTotal = total
                        }
                    },
                    onItemResolved = { item ->
                        scope.launch(Dispatchers.Main.immediate) {
                            val updated = (matchResults.filterNot { it.entry.remoteId == item.entry.remoteId } + item)
                                .sortedWith(
                                    compareByDescending<TrackerImportMatchResult> { it.selectedCandidate != null }
                                        .thenByDescending { it.selectedCandidate?.confidence ?: 0.0 },
                                )
                            matchResults = updated
                            val best = item.selectedCandidate
                            if (best != null && best.confidence >= TrackerAutoSyncService.AUTO_SELECT_CONFIDENCE) {
                                importCheckedIds = importCheckedIds + item.entry.remoteId
                            }
                        }
                    },
                )
                val existingById = matchResults.associateBy { it.entry.remoteId }
                matchResults = finalSorted.map { existingById[it.entry.remoteId] ?: it }
            } catch (_: CancellationException) {
                // Stopped early; keep already matched items for review.
            } finally {
                isMatching = false
                activeJob = null
            }
        }
    }

    fun startImport(tracker: Tracker) {
        val picked = matchResults.filter {
            it.entry.remoteId in importCheckedIds && it.selectedCandidate != null
        }
        if (picked.isEmpty()) return
        cancelActiveWork()
        importDone = 0
        importTotal = picked.size
        isImporting = true

        activeJob = scope.launch {
            try {
                val summary = importService.importMatchedEntries(
                    tracker = tracker,
                    matches = picked,
                    categoryIds = selectedCategoryIds.toList(),
                    onProgress = { done, total ->
                        scope.launch(Dispatchers.Main.immediate) {
                            importDone = done
                            importTotal = total
                        }
                    },
                )
                withContext(Dispatchers.Main) {
                    context.toast(
                        context.getString(
                            ForkR.string.tracker_import_done_toast,
                            summary.importedCount,
                            summary.chaptersMarkedRead,
                        ),
                    )
                    onDismissRequest()
                }
            } catch (_: CancellationException) {
                // Cancelled cleanly by user
            } finally {
                isImporting = false
                activeJob = null
            }
        }
    }

    Dialog(
        onDismissRequest = {
            cancelActiveWork()
            onDismissRequest()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.88f),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Clean Header with Step Indicator
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = if (step == ImportStep.PICK_TITLES) {
                                stringResource(ForkR.string.tracker_import_step_pick)
                            } else {
                                stringResource(ForkR.string.tracker_import_step_review)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(ForkR.string.tracker_import_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val tracker = selectedTracker
                        if (
                            step == ImportStep.PICK_TITLES &&
                            tracker != null &&
                            !isLoadingRemote &&
                            loadError == null &&
                            remoteEntries.isNotEmpty()
                        ) {
                            Text(
                                text = stringResource(
                                    ForkR.string.tracker_import_missing_count,
                                    remoteEntries.size,
                                    tracker.name,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            cancelActiveWork()
                            onDismissRequest()
                        },
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Close,
                            contentDescription = stringResource(ForkR.string.tracker_bulk_autotrack_close),
                        )
                    }
                }

                if (importableTrackers.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(ForkR.string.tracker_import_no_supported_tracker),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (step == ImportStep.PICK_TITLES) {
                    // Only show tracker switcher when 2+ importable trackers are logged in
                    if (importableTrackers.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(importableTrackers, key = { it.id }) { tracker ->
                                FilterChip(
                                    selected = selectedTracker?.id == tracker.id,
                                    enabled = !isLoadingRemote,
                                    onClick = { selectedTracker = tracker },
                                    label = { Text(tracker.name) },
                                )
                            }
                        }
                    }

                    when {
                        isLoadingRemote -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                                    Text(
                                        text = stringResource(
                                            ForkR.string.tracker_import_loading_list,
                                            selectedTracker?.name.orEmpty(),
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        loadError != null -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(
                                        ForkR.string.tracker_import_load_error,
                                        selectedTracker?.name.orEmpty(),
                                        loadError.orEmpty(),
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        eligibleSources.isEmpty() -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(ForkR.string.tracker_import_no_sources),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        remoteEntries.isEmpty() -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(
                                        ForkR.string.tracker_import_all_present,
                                        selectedTracker?.name.orEmpty(),
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        else -> {
                            // Compact Search Pill
                            CompactSearchField(
                                query = searchQuery,
                                onQueryChange = { searchQuery = it },
                                placeholder = stringResource(ForkR.string.tracker_import_filter_placeholder),
                            )

                            // Single clean row of Status Filter Chips
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(TrackerImportStatus.entries, key = { it.name }) { status ->
                                    val count = remoteEntries.count { it.status == status }
                                    if (count > 0) {
                                        FilterChip(
                                            selected = status in enabledStatuses,
                                            onClick = {
                                                enabledStatuses = if (status in enabledStatuses) {
                                                    enabledStatuses - status
                                                } else {
                                                    enabledStatuses + status
                                                }
                                            },
                                            label = { Text("${statusLabel(status)} ($count)") },
                                        )
                                    }
                                }
                            }

                            // Always-visible labeled Target Source & Destination Category selector cards
                            val sourceSummary = when {
                                selectedSourceIds.isEmpty() -> stringResource(ForkR.string.tracker_import_source_all)
                                selectedSourceIds.size == 1 ->
                                    eligibleSources
                                        .firstOrNull { it.id in selectedSourceIds }?.name
                                        ?: stringResource(ForkR.string.tracker_import_source_all)
                                else -> stringResource(
                                    ForkR.string.tracker_import_sources_selected_count,
                                    selectedSourceIds.size,
                                )
                            }
                            val categorySummary = formatSelectedCategories(
                                selectedCategoryIds = selectedCategoryIds,
                                visibleCategories = visibleCategories,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TargetSelectorCard(
                                    modifier = Modifier.weight(1f),
                                    icon = MaterialSymbols.Rounded.Public,
                                    label = stringResource(ForkR.string.tracker_import_target_source_label),
                                    value = sourceSummary,
                                    onClick = { showSourcePicker = true },
                                )
                                TargetSelectorCard(
                                    modifier = Modifier.weight(1f),
                                    icon = MaterialSymbols.Rounded.Folder,
                                    label = stringResource(ForkR.string.tracker_import_target_category_label),
                                    value = categorySummary,
                                    onClick = { showCategoryPicker = true },
                                )
                            }

                            // Selection summary strip
                            val selectedVisibleCount = filteredEntries.count { it.remoteId in selectedRemoteIds }
                            val batchSize = filteredEntries.size.coerceAtMost(
                                TrackerLibraryImportService.MAX_BATCH_MATCH_ITEMS,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(
                                        ForkR.string.tracker_import_selected_count,
                                        selectedVisibleCount,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (batchSize > 0) {
                                    TextButton(
                                        onClick = {
                                            selectedRemoteIds = if (selectedVisibleCount == 0) {
                                                filteredEntries.take(batchSize).map { it.remoteId }.toSet()
                                            } else {
                                                emptySet()
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.heightIn(min = 32.dp),
                                    ) {
                                        Text(
                                            text = if (selectedVisibleCount == 0) {
                                                stringResource(ForkR.string.tracker_import_select_batch, batchSize)
                                            } else {
                                                stringResource(ForkR.string.tracker_bulk_autotrack_select_none)
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                }
                            }

                            // Full-height breathable list
                            if (filteredEntries.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(ForkR.string.tracker_import_not_found),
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
                                    items(filteredEntries, key = { it.remoteId }) { entry ->
                                        val checked = entry.remoteId in selectedRemoteIds
                                        RemoteEntryPickRow(
                                            entry = entry,
                                            checked = checked,
                                            onToggle = { next ->
                                                selectedRemoteIds = if (next) {
                                                    selectedRemoteIds + entry.remoteId
                                                } else {
                                                    selectedRemoteIds - entry.remoteId
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // STEP 2: Review matched sources & import
                    if (isMatching) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (matchTotal > 0) {
                                LinearProgressIndicator(
                                    progress = { (matchDone.toFloat() / matchTotal.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                val foundCount = matchResults.count { it.selectedCandidate != null }
                                Text(
                                    text = stringResource(
                                        ForkR.string.tracker_import_matching_live,
                                        matchDone,
                                        matchTotal,
                                        foundCount,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                OutlinedButton(onClick = { cancelActiveWork() }) {
                                    Text(stringResource(ForkR.string.tracker_bulk_autotrack_stop))
                                }
                            }
                        }
                    } else if (isImporting) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (importTotal > 0) {
                                LinearProgressIndicator(
                                    progress = { (importDone.toFloat() / importTotal.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(
                                        ForkR.string.tracker_import_importing_live,
                                        importDone,
                                        importTotal,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                OutlinedButton(onClick = { cancelActiveWork() }) {
                                    Text(stringResource(ForkR.string.tracker_bulk_autotrack_cancel))
                                }
                            }
                        }
                    }

                    if (!isImporting) {
                        val step2CategorySummary = formatSelectedCategories(
                            selectedCategoryIds = selectedCategoryIds,
                            visibleCategories = visibleCategories,
                        )
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .clickable { showCategoryPicker = true },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = MaterialSymbols.Rounded.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(
                                        ForkR.string.tracker_import_into_category,
                                        step2CategorySummary,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(ForkR.string.tracker_import_change_target),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(matchResults, key = { it.entry.remoteId }) { item ->
                            val checked = item.entry.remoteId in importCheckedIds
                            ImportMatchReviewRow(
                                item = item,
                                checked = checked,
                                enabled = !isImporting,
                                onToggle = { next ->
                                    importCheckedIds = if (next) {
                                        importCheckedIds + item.entry.remoteId
                                    } else {
                                        importCheckedIds - item.entry.remoteId
                                    }
                                },
                                onCycleSource = {
                                    if (item.candidates.size > 1) {
                                        val nextIdx = (item.selectedIndex + 1) % item.candidates.size
                                        matchResults = matchResults.map { existing ->
                                            if (existing.entry.remoteId == item.entry.remoteId) {
                                                existing.copy(selectedIndex = nextIdx)
                                            } else {
                                                existing
                                            }
                                        }
                                    }
                                },
                                onManualSearch = {
                                    cancelActiveWork()
                                    onDismissRequest()
                                    navigator.push(
                                        GlobalSearchRoute(
                                            searchQuery = item.entry.title,
                                            searchAllSources = true,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }

                HorizontalDivider()

                // Sticky Bottom CTA Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tracker = selectedTracker
                    if (step == ImportStep.PICK_TITLES) {
                        OutlinedButton(
                            onClick = {
                                cancelActiveWork()
                                onDismissRequest()
                            },
                        ) {
                            Text(stringResource(ForkR.string.tracker_bulk_autotrack_close))
                        }
                        if (tracker != null && filteredEntries.isNotEmpty() && eligibleSources.isNotEmpty()) {
                            val selectedVisibleCount = filteredEntries.count { it.remoteId in selectedRemoteIds }
                            Button(
                                onClick = { startMatching() },
                                enabled = selectedVisibleCount > 0,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = stringResource(
                                        ForkR.string.tracker_import_find_sources_action,
                                        selectedVisibleCount.coerceAtMost(
                                            TrackerLibraryImportService.MAX_BATCH_MATCH_ITEMS,
                                        ),
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else if (!isImporting) {
                        OutlinedButton(
                            onClick = {
                                cancelActiveWork()
                                isMatching = false
                                step = ImportStep.PICK_TITLES
                            },
                        ) {
                            Text(stringResource(ForkR.string.tracker_import_back))
                        }
                        val importableCount = matchResults.count {
                            it.entry.remoteId in importCheckedIds && it.selectedCandidate != null
                        }
                        if (!isMatching && tracker != null) {
                            Button(
                                onClick = { startImport(tracker) },
                                enabled = importableCount > 0,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = stringResource(ForkR.string.tracker_import_action_import, importableCount),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSourcePicker) {
        ImportSourcePickerDialog(
            sources = eligibleSources,
            selectedIds = selectedSourceIds,
            onToggleSource = { sourceId ->
                selectedSourceIds = if (sourceId in selectedSourceIds) {
                    selectedSourceIds - sourceId
                } else {
                    selectedSourceIds + sourceId
                }
            },
            onSelectAuto = { selectedSourceIds = emptySet() },
            onDismiss = { showSourcePicker = false },
        )
    }

    if (showCategoryPicker) {
        ImportCategoryPickerDialog(
            categories = visibleCategories,
            selectedIds = selectedCategoryIds,
            allowDefault = profileManager.activeProfile.isDefault,
            onToggleCategory = { catId ->
                selectedCategoryIds = if (catId in selectedCategoryIds) {
                    selectedCategoryIds - catId
                } else {
                    selectedCategoryIds + catId
                }
            },
            onSelectDefault = { selectedCategoryIds = emptySet() },
            onDismiss = { showCategoryPicker = false },
        )
    }
}

@Composable
private fun formatSelectedCategories(
    selectedCategoryIds: Set<Long>,
    visibleCategories: List<Category>,
): String {
    val activeSelected = visibleCategories.filter { it.id in selectedCategoryIds }
    return when {
        activeSelected.isEmpty() -> stringResource(ForkR.string.tracker_import_category_default)
        activeSelected.size == 1 -> activeSelected.first().name
        else -> stringResource(ForkR.string.tracker_import_categories_selected_count, activeSelected.size)
    }
}

@Composable
private fun TargetSelectorCard(
    icon: ImageVector,
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ImportSourcePickerDialog(
    sources: List<Source>,
    selectedIds: Set<Long>,
    onToggleSource: (Long) -> Unit,
    onSelectAuto: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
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
                .fillMaxWidth(0.9f)
                .fillMaxHeight(0.75f),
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
                Text(
                    text = stringResource(ForkR.string.tracker_import_source_picker_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                CompactSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(ForkR.string.tracker_import_source_picker_search),
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = if (selectedIds.isEmpty()) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(onClick = onSelectAuto),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(ForkR.string.tracker_import_source_picker_auto),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Checkbox(checked = selectedIds.isEmpty(), onCheckedChange = { onSelectAuto() })
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(filtered, key = { it.id }) { source ->
                        val checked = source.id in selectedIds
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
                                .clickable { onToggleSource(source.id) },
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
                                Checkbox(checked = checked, onCheckedChange = { onToggleSource(source.id) })
                            }
                        }
                    }
                }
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

@Composable
private fun ImportCategoryPickerDialog(
    categories: List<Category>,
    selectedIds: Set<Long>,
    allowDefault: Boolean,
    onToggleCategory: (Long) -> Unit,
    onSelectDefault: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .heightIn(max = 520.dp),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 8.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(ForkR.string.tracker_import_category_picker_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (categories.isEmpty()) {
                    Text(
                        text = stringResource(ForkR.string.tracker_import_category_empty_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (allowDefault) {
                            item(key = "cat_default_opt") {
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = if (selectedIds.isEmpty()) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable(onClick = onSelectDefault),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = stringResource(ForkR.string.tracker_import_category_default),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Checkbox(
                                            checked = selectedIds.isEmpty(),
                                            onCheckedChange = { onSelectDefault() },
                                        )
                                    }
                                }
                            }
                        }
                        items(categories, key = { it.id }) { category ->
                            val checked = category.id in selectedIds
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
                                    .clickable { onToggleCategory(category.id) },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = category.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Checkbox(checked = checked, onCheckedChange = { onToggleCategory(category.id) })
                                }
                            }
                        }
                    }
                }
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

@Composable
private fun CompactSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp),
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
private fun RemoteEntryPickRow(
    entry: TrackerRemoteListEntry,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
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
            .clickable { onToggle(!checked) },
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
                    .width(40.dp)
                    .aspectRatio(2f / 3f)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                AsyncImage(
                    model = entry.coverUrl,
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = statusLabel(entry.status),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    if (entry.lastChapterRead > 0.0) {
                        val formatted = if (entry.lastChapterRead % 1.0 == 0.0) {
                            entry.lastChapterRead.toInt().toString()
                        } else {
                            entry.lastChapterRead.toString()
                        }
                        Text(
                            text = stringResource(ForkR.string.tracker_import_progress_badge, formatted),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            Checkbox(checked = checked, onCheckedChange = onToggle)
        }
    }
}

@Composable
private fun ImportMatchReviewRow(
    item: TrackerImportMatchResult,
    checked: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onCycleSource: () -> Unit,
    onManualSearch: () -> Unit,
) {
    val candidate = item.selectedCandidate
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (checked && candidate != null) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled && candidate != null) {
                if (item.candidates.size > 1) {
                    onCycleSource()
                } else {
                    onToggle(!checked)
                }
            },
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
                    .width(42.dp)
                    .aspectRatio(2f / 3f)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                AsyncImage(
                    model = candidate?.manga?.thumbnailUrl ?: item.entry.coverUrl,
                    contentDescription = item.entry.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (candidate != null) {
                    val pct = (candidate.confidence * 100).roundToInt()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.weight(1f, fill = false),
                        ) {
                            Text(
                                text = "${candidate.sourceName} · $pct%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        if (item.entry.lastChapterRead > 0.0) {
                            val chStr = if (item.entry.lastChapterRead % 1.0 == 0.0) {
                                item.entry.lastChapterRead.toInt().toString()
                            } else {
                                item.entry.lastChapterRead.toString()
                            }
                            Text(
                                text = stringResource(ForkR.string.tracker_import_progress_badge, chStr),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    if (item.candidates.size > 1) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.SwapCalls,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(ForkR.string.tracker_import_switch_source, item.candidates.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                } else {
                    Text(
                        text = stringResource(ForkR.string.tracker_import_not_found),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            if (candidate != null) {
                Checkbox(
                    checked = checked,
                    enabled = enabled,
                    onCheckedChange = onToggle,
                )
            } else {
                OutlinedButton(onClick = onManualSearch, enabled = enabled) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(ForkR.string.tracker_import_search_manual))
                }
            }
        }
    }
}

@Composable
private fun statusLabel(status: TrackerImportStatus): String = when (status) {
    TrackerImportStatus.READING -> stringResource(ForkR.string.tracker_import_status_reading)
    TrackerImportStatus.PLAN_TO_READ -> stringResource(ForkR.string.tracker_import_status_planning)
    TrackerImportStatus.REREADING -> stringResource(ForkR.string.tracker_import_status_rereading)
    TrackerImportStatus.ON_HOLD -> stringResource(ForkR.string.tracker_import_status_on_hold)
    TrackerImportStatus.COMPLETED -> stringResource(ForkR.string.tracker_import_status_completed)
    TrackerImportStatus.DROPPED -> stringResource(ForkR.string.tracker_import_status_dropped)
}
