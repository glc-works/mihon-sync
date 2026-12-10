package mihon.feature.tracking

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import kotlin.math.roundToInt
import mihon.i18n.fork.R as ForkR

/**
 * Guided Bulk Auto-Track dialog: lets the user pick a logged-in tracker, scans untracked SFW
 * library manga via normalized title + trigram similarity, lets them review/toggle matches,
 * and binds + syncs progress in one tap.
 */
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
    var isScanning by remember { mutableStateOf(false) }
    var isBinding by remember { mutableStateOf(false) }
    var scannedCount by remember { mutableIntStateOf(0) }
    var totalCount by remember { mutableIntStateOf(0) }
    var hasScanned by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf<List<AutoTrackCandidate>>(emptyList()) }
    var checkedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    AlertDialog(
        onDismissRequest = { if (!isScanning && !isBinding) onDismissRequest() },
        title = { Text(stringResource(ForkR.string.tracker_bulk_autotrack_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    isVaultProfile -> {
                        Text(
                            text = stringResource(ForkR.string.tracker_bulk_autotrack_vault_blocked),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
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
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            loggedInTrackers.take(4).forEach { tracker ->
                                FilterChip(
                                    selected = selectedTracker?.id == tracker.id,
                                    enabled = !isScanning && !isBinding,
                                    onClick = {
                                        selectedTracker = tracker
                                        hasScanned = false
                                        candidates = emptyList()
                                        checkedIds = emptySet()
                                    },
                                    label = { Text(tracker.name) },
                                )
                            }
                        }

                        if (isScanning) {
                            val progress = if (totalCount > 0) scannedCount.toFloat() / totalCount else 0f
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = stringResource(
                                    ForkR.string.tracker_bulk_autotrack_scanning,
                                    scannedCount,
                                    totalCount,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        } else if (hasScanned) {
                            if (candidates.isEmpty()) {
                                Text(
                                    text = stringResource(ForkR.string.tracker_bulk_autotrack_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Text(
                                    text = stringResource(
                                        ForkR.string.tracker_bulk_autotrack_found,
                                        candidates.size,
                                        checkedIds.size,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 260.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    items(candidates, key = { it.manga.id }) { item ->
                                        val checked = item.manga.id in checkedIds
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(enabled = !isBinding) {
                                                    checkedIds = if (checked) {
                                                        checkedIds - item.manga.id
                                                    } else {
                                                        checkedIds + item.manga.id
                                                    }
                                                },
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Checkbox(
                                                    checked = checked,
                                                    enabled = !isBinding,
                                                    onCheckedChange = { next ->
                                                        checkedIds = if (next) {
                                                            checkedIds + item.manga.id
                                                        } else {
                                                            checkedIds - item.manga.id
                                                        }
                                                    },
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = item.manga.title,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    val pct = (item.confidence * 100).roundToInt()
                                                    Text(
                                                        text = "→ ${item.bestMatch.title} ($pct%)",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    }
                }
            }
        },
        dismissButton = {
            OutlinedButton(
                enabled = !isScanning && !isBinding,
                onClick = onDismissRequest,
            ) {
                Text(stringResource(ForkR.string.tracker_bulk_autotrack_close))
            }
        },
        confirmButton = {
            val tracker = selectedTracker
            if (!isVaultProfile && tracker != null) {
                if (!hasScanned) {
                    Button(
                        enabled = !isScanning,
                        onClick = {
                            scope.launch {
                                isScanning = true
                                scannedCount = 0
                                totalCount = 0
                                try {
                                    val found = autoSyncService.scanUntrackedLibrary(tracker) { done, total ->
                                        scannedCount = done
                                        totalCount = total
                                    }
                                    candidates = found
                                    checkedIds = found.filter { it.preSelected }.map { it.manga.id }.toSet()
                                    hasScanned = true
                                } finally {
                                    isScanning = false
                                }
                            }
                        },
                    ) {
                        Text(stringResource(ForkR.string.tracker_bulk_autotrack_scan_action))
                    }
                } else if (checkedIds.isNotEmpty()) {
                    Button(
                        enabled = !isBinding,
                        onClick = {
                            scope.launch {
                                isBinding = true
                                try {
                                    val picked = candidates.filter { it.manga.id in checkedIds }
                                    val bound = autoSyncService.applyBulkBindings(tracker, picked)
                                    context.toast(
                                        context.getString(
                                            ForkR.string.tracker_bulk_autotrack_done,
                                            bound,
                                            tracker.name,
                                        ),
                                    )
                                    onDismissRequest()
                                } finally {
                                    isBinding = false
                                }
                            }
                        },
                    ) {
                        Text(
                            stringResource(
                                ForkR.string.tracker_bulk_autotrack_bind_action,
                                checkedIds.size,
                            ),
                        )
                    }
                }
            }
        },
    )
}
