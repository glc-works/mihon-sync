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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Security
import kotlin.math.roundToInt
import mihon.i18n.fork.R as ForkR

/**
 * Spacious, non-blocking Bulk Auto-Track sheet:
 * - Shows exact untracked SFW count immediately on open
 * - Streams matched titles live with covers and confidence badges while scanning
 * - Always cancellable at any stage (scan or bind) so the user is never stuck
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BulkAutoTrackDialog(
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val trackerManager = remember { context.appGraph.trackerManager }
    val autoSyncService = remember { context.appGraph.trackerAutoSyncService }
    val isVaultProfile = remember { context.appGraph.profileManager.activeProfile.isNsfwVault }
    val loggedInTrackers = remember {
        trackerManager.loggedInTrackers().filterNot { it is EnhancedTracker }
    }

    val scope = rememberCoroutineScope()
    var selectedTracker by remember { mutableStateOf<Tracker?>(loggedInTrackers.firstOrNull()) }
    var untrackedCount by remember { mutableStateOf<Int?>(null) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    var isBinding by remember { mutableStateOf(false) }
    var scannedCount by remember { mutableIntStateOf(0) }
    var scanTotal by remember { mutableIntStateOf(0) }
    var boundProgress by remember { mutableIntStateOf(0) }
    var boundTotal by remember { mutableIntStateOf(0) }
    var hasScanned by remember { mutableStateOf(false) }
    var stoppedEarly by remember { mutableStateOf(false) }
    var wasRateLimited by remember { mutableStateOf(false) }

    var candidates by remember { mutableStateOf<List<AutoTrackCandidate>>(emptyList()) }
    var checkedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    fun cancelActiveWork() {
        activeJob?.cancel()
        activeJob = null
    }

    DisposableEffect(Unit) {
        onDispose { cancelActiveWork() }
    }

    LaunchedEffect(selectedTracker?.id, isVaultProfile) {
        val tracker = selectedTracker
        if (isVaultProfile || tracker == null) {
            untrackedCount = 0
        } else {
            untrackedCount = null
            untrackedCount = autoSyncService.countUntrackedCandidates(tracker.id)
        }
    }

    fun startScan(tracker: Tracker) {
        cancelActiveWork()
        candidates = emptyList()
        checkedIds = emptySet()
        scannedCount = 0
        scanTotal = (untrackedCount ?: 0).coerceAtMost(60)
        hasScanned = false
        stoppedEarly = false
        wasRateLimited = false
        isScanning = true

        activeJob = scope.launch {
            try {
                val finalSorted = autoSyncService.scanUntrackedLibrary(
                    tracker = tracker,
                    onProgress = { done, total ->
                        scope.launch(Dispatchers.Main.immediate) {
                            scannedCount = done
                            scanTotal = total
                        }
                    },
                    onMatchFound = { match ->
                        scope.launch(Dispatchers.Main.immediate) {
                            val updated = (candidates.filterNot { it.manga.id == match.manga.id } + match)
                                .sortedByDescending { it.confidence }
                            candidates = updated
                            if (match.preSelected) {
                                checkedIds = checkedIds + match.manga.id
                            }
                        }
                    },
                    onRateLimited = {
                        scope.launch(Dispatchers.Main.immediate) {
                            wasRateLimited = true
                        }
                    },
                )
                candidates = finalSorted
                hasScanned = true
            } catch (_: CancellationException) {
                stoppedEarly = true
                hasScanned = true
            } finally {
                isScanning = false
                activeJob = null
            }
        }
    }

    fun startBind(tracker: Tracker) {
        val picked = candidates.filter { it.manga.id in checkedIds }
        if (picked.isEmpty()) return
        cancelActiveWork()
        boundProgress = 0
        boundTotal = picked.size
        isBinding = true

        activeJob = scope.launch {
            try {
                val bound = autoSyncService.applyBulkBindings(
                    tracker = tracker,
                    selected = picked,
                    onProgress = { done, total ->
                        scope.launch(Dispatchers.Main.immediate) {
                            boundProgress = done
                            boundTotal = total
                        }
                    },
                )
                withContext(Dispatchers.Main) {
                    context.toast(
                        context.getString(
                            ForkR.string.tracker_bulk_autotrack_done,
                            bound,
                            tracker.name,
                        ),
                    )
                    onDismissRequest()
                }
            } catch (_: CancellationException) {
                // User cancelled mid-bind; refresh remaining count and stay open cleanly.
                untrackedCount = autoSyncService.countUntrackedCandidates(tracker.id)
            } finally {
                isBinding = false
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
                .heightIn(max = 640.dp),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header with always-responsive close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(ForkR.string.tracker_bulk_autotrack_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val tracker = selectedTracker
                        val readyCount = untrackedCount
                        if (!isVaultProfile && tracker != null && readyCount != null) {
                            Text(
                                text = if (readyCount == 0) {
                                    stringResource(ForkR.string.tracker_bulk_autotrack_all_tracked, tracker.name)
                                } else {
                                    stringResource(
                                        ForkR.string.tracker_bulk_autotrack_ready_count,
                                        readyCount,
                                        tracker.name,
                                    )
                                },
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

                when {
                    isVaultProfile -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
                                .padding(12.dp),
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = stringResource(ForkR.string.tracker_bulk_autotrack_vault_blocked),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                    loggedInTrackers.isEmpty() -> {
                        Text(
                            text = stringResource(ForkR.string.tracker_bulk_autotrack_no_login),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        Text(
                            text = stringResource(ForkR.string.tracker_bulk_autotrack_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        // Wrapping tracker selector chips (never clips on 3+ trackers)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            loggedInTrackers.forEach { tracker ->
                                FilterChip(
                                    selected = selectedTracker?.id == tracker.id,
                                    enabled = !isBinding,
                                    onClick = {
                                        if (selectedTracker?.id != tracker.id) {
                                            cancelActiveWork()
                                            isScanning = false
                                            selectedTracker = tracker
                                            hasScanned = false
                                            stoppedEarly = false
                                            wasRateLimited = false
                                            candidates = emptyList()
                                            checkedIds = emptySet()
                                        }
                                    },
                                    label = { Text(tracker.name) },
                                )
                            }
                        }

                        // Live progress bar for scanning or binding
                        if (isScanning) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (scanTotal > 0) {
                                    LinearProgressIndicator(
                                        progress = { (scannedCount.toFloat() / scanTotal.toFloat()).coerceIn(0f, 1f) },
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
                                            ForkR.string.tracker_bulk_autotrack_scan_live,
                                            scannedCount,
                                            scanTotal,
                                            candidates.size,
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    OutlinedButton(onClick = { cancelActiveWork() }) {
                                        Text(stringResource(ForkR.string.tracker_bulk_autotrack_stop))
                                    }
                                }
                            }
                        } else if (isBinding) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (boundTotal > 0) {
                                    LinearProgressIndicator(
                                        progress = {
                                            (boundProgress.toFloat() / boundTotal.toFloat()).coerceIn(0f, 1f)
                                        },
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
                                            ForkR.string.tracker_bulk_autotrack_binding,
                                            boundProgress,
                                            boundTotal,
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

                        // Notice if stopped early or rate-limited
                        if (!isScanning && wasRateLimited) {
                            Text(
                                text = stringResource(
                                    ForkR.string.tracker_bulk_autotrack_rate_limited,
                                    candidates.size,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else if (!isScanning && stoppedEarly && candidates.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    ForkR.string.tracker_bulk_autotrack_stopped_notice,
                                    candidates.size,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        // Quick select bar + streaming match list
                        if (candidates.isNotEmpty()) {
                            val exactIds = remember(candidates) {
                                candidates.filter { it.preSelected }.map { it.manga.id }.toSet()
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                AssistChip(
                                    onClick = { checkedIds = candidates.map { it.manga.id }.toSet() },
                                    enabled = !isBinding,
                                    label = {
                                        Text(
                                            stringResource(
                                                ForkR.string.tracker_bulk_autotrack_select_all,
                                                candidates.size,
                                            ),
                                        )
                                    },
                                )
                                if (exactIds.isNotEmpty()) {
                                    AssistChip(
                                        onClick = { checkedIds = exactIds },
                                        enabled = !isBinding,
                                        label = {
                                            Text(
                                                stringResource(
                                                    ForkR.string.tracker_bulk_autotrack_select_exact,
                                                    exactIds.size,
                                                ),
                                            )
                                        },
                                    )
                                }
                                AssistChip(
                                    onClick = { checkedIds = emptySet() },
                                    enabled = !isBinding && checkedIds.isNotEmpty(),
                                    label = { Text(stringResource(ForkR.string.tracker_bulk_autotrack_select_none)) },
                                )
                            }

                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .heightIn(max = 320.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(candidates, key = { it.manga.id }) { item ->
                                    val checked = item.manga.id in checkedIds
                                    AutoTrackMatchRow(
                                        item = item,
                                        checked = checked,
                                        enabled = !isBinding,
                                        onToggle = { next ->
                                            checkedIds = if (next) {
                                                checkedIds + item.manga.id
                                            } else {
                                                checkedIds - item.manga.id
                                            }
                                        },
                                    )
                                }
                            }
                        } else if (hasScanned && !isScanning) {
                            Text(
                                text = stringResource(ForkR.string.tracker_bulk_autotrack_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    }
                }

                HorizontalDivider()

                // Sticky bottom action bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tracker = selectedTracker
                    if (!isVaultProfile && tracker != null && !isBinding) {
                        if (hasScanned && !isScanning) {
                            OutlinedButton(
                                onClick = { startScan(tracker) },
                                enabled = (untrackedCount ?: 1) > 0,
                            ) {
                                Icon(
                                    imageVector = MaterialSymbols.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(ForkR.string.tracker_bulk_autotrack_rescan))
                            }
                        }

                        if (!isScanning && !hasScanned) {
                            Button(
                                onClick = { startScan(tracker) },
                                enabled = (untrackedCount ?: 0) > 0,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(ForkR.string.tracker_bulk_autotrack_scan_action))
                            }
                        } else if (!isScanning && checkedIds.isNotEmpty()) {
                            Button(
                                onClick = { startBind(tracker) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(ForkR.string.tracker_bulk_autotrack_bind_action, checkedIds.size))
                            }
                        }
                    } else if (isVaultProfile || loggedInTrackers.isEmpty()) {
                        OutlinedButton(onClick = onDismissRequest) {
                            Text(stringResource(ForkR.string.tracker_bulk_autotrack_close))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoTrackMatchRow(
    item: AutoTrackCandidate,
    checked: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val pct = (item.confidence * 100).roundToInt()
    val isHighConfidence = item.preSelected
    val coverModel = item.bestMatch.cover_url.takeIf { it.isNotBlank() } ?: item.manga.thumbnailUrl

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
            .clickable(enabled = enabled) { onToggle(!checked) },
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
                    model = coverModel,
                    contentDescription = item.bestMatch.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = item.manga.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "→ ${item.bestMatch.title}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (isHighConfidence) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer
                        },
                    ) {
                        Text(
                            text = if (isHighConfidence) {
                                stringResource(ForkR.string.tracker_bulk_autotrack_badge_exact, pct)
                            } else {
                                stringResource(ForkR.string.tracker_bulk_autotrack_badge_review, pct)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isHighConfidence) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            },
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }

                    val meta = listOf(
                        item.bestMatch.publishing_type.trim(),
                        item.bestMatch.start_date.trim().take(4),
                    ).filter { it.isNotEmpty() }.joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Checkbox(
                checked = checked,
                enabled = enabled,
                onCheckedChange = onToggle,
            )
        }
    }
}
