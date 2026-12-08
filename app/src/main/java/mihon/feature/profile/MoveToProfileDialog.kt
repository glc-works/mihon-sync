package mihon.feature.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import mihon.i18n.fork.R as ForkR

/**
 * Shared profile picker dialog for moving selected manga/history items OR bulk-transferring an
 * active profile's contents to another profile. Stealth/hidden profiles are never listed; they can
 * only be targeted after verifying their PIN via [onVerifyPin].
 */
@Composable
fun MoveToProfileDialog(
    profileState: ProfileState,
    itemCount: Int? = null,
    bulkCounts: TransferableCounts? = null,
    isMoving: Boolean = false,
    onVerifyPin: (String) -> ProfileConfig?,
    onDismiss: () -> Unit,
    onConfirm: (targetProfileId: String, includeLibrary: Boolean, includeNonLibraryHistory: Boolean) -> Unit,
) {
    val active = profileState.activeProfile
    val visibleTargets = remember(profileState) {
        profileState.visibleProfiles.filter { it.profileId != active.profileId }
    }

    var selectedProfile by remember(visibleTargets) {
        mutableStateOf<ProfileConfig?>(visibleTargets.firstOrNull())
    }
    var unlockedHiddenProfile by remember { mutableStateOf<ProfileConfig?>(null) }
    var showPinDialog by remember { mutableStateOf(false) }
    var includeLibrary by remember { mutableStateOf(true) }
    var includeNonLibraryHistory by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val isBulk = bulkCounts != null
    val hasBulkSelection = !isBulk ||
        (includeLibrary && bulkCounts.libraryCount > 0) ||
        (includeNonLibraryHistory && bulkCounts.nonLibraryHistoryCount > 0)

    AlertDialog(
        onDismissRequest = { if (!isMoving) onDismiss() },
        title = {
            Text(
                text = if (isBulk) {
                    stringResource(ForkR.string.profile_transfer_dialog_title, active.displayName)
                } else {
                    stringResource(ForkR.string.profile_move_dialog_title)
                },
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = if (isBulk) {
                        stringResource(ForkR.string.profile_transfer_dialog_subtitle)
                    } else {
                        stringResource(ForkR.string.profile_move_dialog_subtitle, itemCount ?: 1)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (bulkCounts != null) {
                    if (bulkCounts.totalCount == 0) {
                        Text(
                            text = stringResource(ForkR.string.profile_transfer_nothing_to_move),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        if (bulkCounts.libraryCount > 0) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isMoving) { includeLibrary = !includeLibrary }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = includeLibrary,
                                    onCheckedChange = { includeLibrary = it },
                                    enabled = !isMoving,
                                )
                                Text(
                                    text = stringResource(
                                        ForkR.string.profile_transfer_include_library,
                                        bulkCounts.libraryCount,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        if (bulkCounts.nonLibraryHistoryCount > 0) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !isMoving) {
                                        includeNonLibraryHistory = !includeNonLibraryHistory
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = includeNonLibraryHistory,
                                    onCheckedChange = { includeNonLibraryHistory = it },
                                    enabled = !isMoving,
                                )
                                Text(
                                    text = stringResource(
                                        ForkR.string.profile_transfer_include_history_only,
                                        bulkCounts.nonLibraryHistoryCount,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (includeNonLibraryHistory) {
                                Text(
                                    text = stringResource(ForkR.string.profile_transfer_history_only_note),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                }

                Text(
                    text = stringResource(ForkR.string.profile_move_destination_label),
                    style = MaterialTheme.typography.labelLarge,
                )

                if (visibleTargets.isEmpty() && unlockedHiddenProfile == null) {
                    Text(
                        text = stringResource(ForkR.string.profile_move_no_visible_targets),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    visibleTargets.forEach { profile ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isMoving) {
                                    selectedProfile = profile
                                    errorText = null
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selectedProfile?.profileId == profile.profileId,
                                onClick = {
                                    selectedProfile = profile
                                    errorText = null
                                },
                                enabled = !isMoving,
                            )
                            Text(
                                text = profile.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }

                unlockedHiddenProfile?.let { hidden ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isMoving) {
                                selectedProfile = hidden
                                errorText = null
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedProfile?.profileId == hidden.profileId,
                            onClick = {
                                selectedProfile = hidden
                                errorText = null
                            },
                            enabled = !isMoving,
                        )
                        Text(
                            text = stringResource(ForkR.string.profile_move_hidden_pin_selected, hidden.displayName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                OutlinedButton(
                    onClick = { showPinDialog = true },
                    enabled = !isMoving,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(ForkR.string.profile_move_hidden_pin_action))
                }

                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            val target = selectedProfile
            val sameProfileErr = stringResource(ForkR.string.profile_move_same_profile_error)
            TextButton(
                enabled = !isMoving && target != null && hasBulkSelection,
                onClick = {
                    val chosen = selectedProfile ?: return@TextButton
                    if (chosen.profileId == active.profileId) {
                        errorText = sameProfileErr
                        return@TextButton
                    }
                    onConfirm(chosen.profileId, includeLibrary, includeNonLibraryHistory)
                },
            ) {
                Text(
                    text = stringResource(
                        if (isMoving) ForkR.string.profile_move_moving else ForkR.string.profile_move_confirm,
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isMoving,
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )

    if (showPinDialog) {
        val sameProfileErr = stringResource(ForkR.string.profile_move_same_profile_error)
        ProfilePinDialog(
            onDismiss = { showPinDialog = false },
            onVerifyPin = onVerifyPin,
            onUnlocked = { matched ->
                showPinDialog = false
                if (matched.profileId == active.profileId) {
                    errorText = sameProfileErr
                } else {
                    if (visibleTargets.none { it.profileId == matched.profileId }) {
                        unlockedHiddenProfile = matched
                    }
                    selectedProfile = matched
                    errorText = null
                }
            },
        )
    }
}
