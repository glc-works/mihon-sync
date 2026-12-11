package mihon.feature.tracking

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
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
import androidx.compose.material3.OutlinedTextField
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
import mihon.icons.materialsymbols.rounded.Search
import tachiyomi.domain.category.model.Category
import kotlin.math.roundToInt
import mihon.i18n.fork.R as ForkR

private enum class ImportStep {
    PICK_TITLES,
    REVIEW_MATCHES,
}

/**
 * Guided 2-step "Import from Tracker" sheet:
 * 1) Pulls missing titles from AniList / MyAnimeList with status + text filters & source/category pickers
 * 2) Matches chosen titles across installed APK/non-APK sources with live streaming, source switching,
 *    1-tap manual search fallback, and 1-tap Library import + chapter progress restore + tracker bind
 */
@OptIn(ExperimentalLayoutApi::class)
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
    var selectedSourceId by remember { mutableStateOf<Long?>(null) } // null = All sources (top 6)

    var visibleCategories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var selectedCategoryId by remember { mutableStateOf<Long?>(null) }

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

    // Load eligible online sources & active profile categories once
    LaunchedEffect(Unit) {
        eligibleSources = importService.getEligibleSources()
        val profileState = profileManager.state.value
        val cats = getCategories.await()
            .filterNot { it.isSystemCategory }
            .filter { profileState.isCategoryVisible(it.id) }
        visibleCategories = cats
        if (!profileState.activeProfile.isDefault && cats.isNotEmpty()) {
            selectedCategoryId = cats.first().id
        }
    }

    // Load remote tracker list whenever selected tracker changes
    LaunchedEffect(selectedTracker?.id) {
        val tracker = selectedTracker ?: return@LaunchedEffect
        cancelActiveWork()
        step = ImportStep.PICK_TITLES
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

        val sourcesToSearch = selectedSourceId?.let { id ->
            eligibleSources.filter { it.id == id }
        } ?: eligibleSources
        if (sourcesToSearch.isEmpty()) return

        cancelActiveWork()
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
                    categoryId = selectedCategoryId,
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
                .fillMaxWidth(0.94f)
                .heightIn(max = 660.dp),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(ForkR.string.tracker_import_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val tracker = selectedTracker
                        if (tracker != null && !isLoadingRemote && loadError == null && remoteEntries.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    ForkR.string.tracker_import_missing_count,
                                    remoteEntries.size,
                                    tracker.name,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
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
                    Text(
                        text = stringResource(ForkR.string.tracker_import_no_supported_tracker),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (step == ImportStep.PICK_TITLES) {
                    // Tracker selector chips
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        importableTrackers.forEach { tracker ->
                            FilterChip(
                                selected = selectedTracker?.id == tracker.id,
                                enabled = !isLoadingRemote,
                                onClick = { selectedTracker = tracker },
                                label = { Text(tracker.name) },
                            )
                        }
                    }

                    when {
                        isLoadingRemote -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                Text(
                                    text = stringResource(
                                        ForkR.string.tracker_import_loading_list,
                                        selectedTracker?.name.orEmpty(),
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        loadError != null -> {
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
                        eligibleSources.isEmpty() -> {
                            Text(
                                text = stringResource(ForkR.string.tracker_import_no_sources),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        remoteEntries.isEmpty() -> {
                            Text(
                                text = stringResource(
                                    ForkR.string.tracker_import_all_present,
                                    selectedTracker?.name.orEmpty(),
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                        else -> {
                            // Status filter chips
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

                            // Target source picker strip
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                item(key = "src_all") {
                                    FilterChip(
                                        selected = selectedSourceId == null,
                                        onClick = { selectedSourceId = null },
                                        label = { Text(stringResource(ForkR.string.tracker_import_source_all)) },
                                    )
                                }
                                items(eligibleSources.take(12), key = { it.id }) { source ->
                                    FilterChip(
                                        selected = selectedSourceId == source.id,
                                        onClick = { selectedSourceId = source.id },
                                        label = { Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    )
                                }
                            }

                            // Optional destination category picker
                            if (visibleCategories.isNotEmpty()) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (profileManager.activeProfile.isDefault) {
                                        item(key = "cat_default") {
                                            FilterChip(
                                                selected = selectedCategoryId == null,
                                                onClick = { selectedCategoryId = null },
                                                label = {
                                                    Text(stringResource(ForkR.string.tracker_import_category_default))
                                                },
                                            )
                                        }
                                    }
                                    items(visibleCategories, key = { it.id }) { cat ->
                                        FilterChip(
                                            selected = selectedCategoryId == cat.id,
                                            onClick = { selectedCategoryId = cat.id },
                                            label = { Text(cat.name) },
                                        )
                                    }
                                }
                            }

                            // Quick search + pick batch row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = {
                                        Text(
                                            text = stringResource(ForkR.string.tracker_import_filter_placeholder),
                                            maxLines = 1,
                                        )
                                    },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                val batchSize = filteredEntries.size.coerceAtMost(
                                    TrackerLibraryImportService.MAX_BATCH_MATCH_ITEMS,
                                )
                                if (batchSize > 0) {
                                    AssistChip(
                                        onClick = {
                                            selectedRemoteIds = if (selectedRemoteIds.isEmpty()) {
                                                filteredEntries.take(batchSize).map { it.remoteId }.toSet()
                                            } else {
                                                emptySet()
                                            }
                                        },
                                        label = {
                                            Text(
                                                if (selectedRemoteIds.isEmpty()) {
                                                    stringResource(ForkR.string.tracker_import_select_batch, batchSize)
                                                } else {
                                                    stringResource(ForkR.string.tracker_bulk_autotrack_select_none)
                                                },
                                            )
                                        },
                                    )
                                }
                            }

                            // Selectable remote entries list
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .heightIn(max = 260.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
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

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 360.dp),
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

                // Bottom CTA bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tracker = selectedTracker
                    if (step == ImportStep.PICK_TITLES) {
                        OutlinedButton(onClick = {
                            cancelActiveWork()
                            onDismissRequest()
                        }) {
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
                                    stringResource(
                                        ForkR.string.tracker_import_find_sources_action,
                                        selectedVisibleCount.coerceAtMost(
                                            TrackerLibraryImportService.MAX_BATCH_MATCH_ITEMS,
                                        ),
                                    ),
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
                                Text(stringResource(ForkR.string.tracker_import_action_import, importableCount))
                            }
                        }
                    }
                }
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
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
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
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(34.dp)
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
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val chLabel = if (entry.lastChapterRead > 0.0) {
                    val formatted = if (entry.lastChapterRead % 1.0 == 0.0) {
                        entry.lastChapterRead.toInt().toString()
                    } else {
                        entry.lastChapterRead.toString()
                    }
                    " · " + stringResource(ForkR.string.tracker_import_progress_badge, formatted)
                } else {
                    ""
                }
                Text(
                    text = statusLabel(entry.status) + chLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                    .width(38.dp)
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

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = item.entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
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
                        ) {
                            Text(
                                text = "${candidate.sourceName} · $pct%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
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
                            )
                        }
                    }
                    if (item.candidates.size > 1) {
                        Text(
                            text = stringResource(ForkR.string.tracker_import_switch_source, item.candidates.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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
                TextButton(onClick = onManualSearch, enabled = enabled) {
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
