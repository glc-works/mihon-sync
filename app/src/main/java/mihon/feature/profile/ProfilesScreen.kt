package mihon.feature.profile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil.authenticate
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil.isAuthenticationSupported
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Edit
import tachiyomi.domain.category.model.Category
import tachiyomi.presentation.core.components.material.Scaffold
import mihon.i18n.fork.R as ForkR

@Serializable
data object ProfilesScreen : NavKey {

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.current
        val scope = rememberCoroutineScope()
        val viewModel = metroViewModel<ProfilesViewModel>()

        val profileState by viewModel.profileState.collectAsState()
        val scopeRevision by viewModel.scopeRevision.collectAsState()
        val categories by viewModel.userCategories.collectAsState()
        val activeProfile = profileState.activeProfile

        var showPinDialog by remember { mutableStateOf(false) }
        var showCreateDialog by remember { mutableStateOf(false) }
        var editingProfile by remember { mutableStateOf<ProfileConfig?>(null) }
        var deletingProfile by remember { mutableStateOf<ProfileConfig?>(null) }
        var isSaving by remember { mutableStateOf(false) }
        var transferCounts by remember { mutableStateOf<TransferableCounts?>(null) }
        var isTransferring by remember { mutableStateOf(false) }

        LaunchedEffect(activeProfile.profileId) {
            if (editingProfile?.requiresAuth == true && editingProfile?.profileId != activeProfile.profileId) {
                editingProfile = null
            }
            if (deletingProfile?.requiresAuth == true && deletingProfile?.profileId != activeProfile.profileId) {
                deletingProfile = null
            }
            transferCounts = null
        }

        fun activateProfile(target: ProfileConfig) {
            if (target.profileId == activeProfile.profileId) return
            when (target.authPolicy) {
                ProfileAuthPolicy.NONE -> {
                    viewModel.profileManager.switchToOpenProfile(target.profileId)
                    Toast.makeText(
                        context,
                        context.getString(ForkR.string.profile_switched_toast, target.displayName),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                ProfileAuthPolicy.APP_PIN -> {
                    showPinDialog = true
                }
                ProfileAuthPolicy.BIOMETRIC_OR_DEVICE,
                ProfileAuthPolicy.BIOMETRIC_OR_PIN,
                -> {
                    val activity = context.findFragmentActivity()
                    if (activity != null && activity.isAuthenticationSupported()) {
                        scope.launch {
                            val ok = activity.authenticate(
                                title = context.getString(
                                    ForkR.string.profile_biometric_prompt_title,
                                    target.displayName,
                                ),
                                subtitle = null,
                            )
                            if (ok) {
                                viewModel.profileManager.activateAfterBiometric(target.profileId)
                                Toast.makeText(
                                    context,
                                    context.getString(ForkR.string.profile_switched_toast, target.displayName),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else if (target.supportsPin) {
                                showPinDialog = true
                            }
                        }
                    } else if (target.supportsPin) {
                        showPinDialog = true
                    } else {
                        Toast.makeText(
                            context,
                            context.getString(ForkR.string.profile_biometric_unavailable),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(ForkR.string.profile_section_title),
                    navigateUp = { navigator.pop() },
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { contentPadding ->
            LazyColumn(
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { showCreateDialog = true },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(MaterialSymbols.Rounded.Add, contentDescription = null)
                                Spacer(modifier = Modifier.padding(horizontal = 3.dp))
                                Text(stringResource(ForkR.string.profile_create_action))
                            }
                            OutlinedButton(
                                onClick = { showPinDialog = true },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(ForkR.string.profile_pin_unlock_action))
                            }
                        }
                        if (profileState.hasMultipleProfiles) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        transferCounts = viewModel.profileTransferManager
                                            .countTransferableInActiveProfile()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(ForkR.string.profile_transfer_action))
                            }
                        }
                    }
                }

                if (activeProfile.isHidden) {
                    item(key = "stealth_active_${activeProfile.profileId}") {
                        fun copySyncId(profileId: String) {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(ClipData.newPlainText("MSync Profile ID", profileId))
                            Toast.makeText(
                                context,
                                context.getString(ForkR.string.profile_sync_id_copied, profileId),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }

                        ProfileCard(
                            profile = activeProfile,
                            isActive = true,
                            isStealthSession = true,
                            hasE2e = remember(activeProfile.profileId, scopeRevision) {
                                viewModel.hasE2ePassphrase(activeProfile.profileId)
                            },
                            onActivate = {},
                            onEdit = { editingProfile = activeProfile },
                            onDelete = { deletingProfile = activeProfile },
                            onCopySyncId = { copySyncId(activeProfile.profileId) },
                            onLockNow = {
                                viewModel.profileManager.lockToDefault()
                                Toast.makeText(
                                    context,
                                    context.getString(ForkR.string.profile_locked_toast),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            },
                        )
                    }
                }

                items(
                    items = profileState.visibleProfiles,
                    key = { it.profileId },
                ) { profile ->
                    val isProfileActive = profile.profileId == activeProfile.profileId
                    val canManage = profile.isDefault || !profile.requiresAuth || isProfileActive
                    val canLock = isProfileActive && !profile.isDefault && profile.requiresAuth
                    ProfileCard(
                        profile = profile,
                        isActive = isProfileActive,
                        isStealthSession = false,
                        hasE2e = remember(profile.profileId, scopeRevision) {
                            viewModel.hasE2ePassphrase(profile.profileId)
                        },
                        onActivate = { activateProfile(profile) },
                        onEdit = if (canManage) ({ editingProfile = profile }) else null,
                        onDelete = if (!profile.isDefault && canManage) ({ deletingProfile = profile }) else null,
                        onCopySyncId = if (!profile.isDefault && canManage) {
                            {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(ClipData.newPlainText("MSync Profile ID", profile.profileId))
                                Toast.makeText(
                                    context,
                                    context.getString(ForkR.string.profile_sync_id_copied, profile.profileId),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        } else {
                            null
                        },
                        onLockNow = if (canLock) {
                            {
                                viewModel.profileManager.lockToDefault()
                                Toast.makeText(
                                    context,
                                    context.getString(ForkR.string.profile_locked_toast),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        } else {
                            null
                        },
                    )
                }

                item {
                    Text(
                        text = stringResource(ForkR.string.profile_isolation_info),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
                    )
                }
            }
        }

        if (showPinDialog) {
            ProfilePinDialog(
                onDismiss = { showPinDialog = false },
                onVerifyPin = { pin -> viewModel.profileManager.unlockByPin(pin) },
                onUnlocked = { unlocked ->
                    showPinDialog = false
                    Toast.makeText(
                        context,
                        context.getString(ForkR.string.profile_switched_toast, unlocked.displayName),
                        Toast.LENGTH_SHORT,
                    ).show()
                },
            )
        }

        transferCounts?.let { counts ->
            MoveToProfileDialog(
                profileState = profileState,
                bulkCounts = counts,
                isMoving = isTransferring,
                onVerifyPin = { pin -> viewModel.profileManager.verifyProfileByPin(pin) },
                onDismiss = { if (!isTransferring) transferCounts = null },
                onConfirm = { targetProfileId, includeLibrary, includeNonLibraryHistory ->
                    isTransferring = true
                    scope.launch {
                        val result = viewModel.profileTransferManager.moveAllFromActiveProfile(
                            targetProfileId = targetProfileId,
                            includeLibrary = includeLibrary,
                            includeNonLibraryHistory = includeNonLibraryHistory,
                        )
                        isTransferring = false
                        result
                            .onSuccess { summary ->
                                transferCounts = null
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        ForkR.string.profile_move_success_toast,
                                        summary.movedCount,
                                        summary.targetProfileName,
                                    ),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            .onFailure { err ->
                                Toast.makeText(
                                    context,
                                    err.message ?: "Transfer failed",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                    }
                },
            )
        }

        if (showCreateDialog || editingProfile != null) {
            val existingHasE2e = remember(editingProfile?.profileId, scopeRevision) {
                editingProfile?.let { viewModel.hasE2ePassphrase(it.profileId) } ?: false
            }
            ProfileEditorDialog(
                existing = editingProfile,
                existingHasE2e = existingHasE2e,
                categories = categories,
                isSaving = isSaving,
                onDismiss = {
                    if (!isSaving) {
                        showCreateDialog = false
                        editingProfile = null
                    }
                },
                onSave = {
                        name,
                        customId,
                        policy,
                        pin,
                        e2ePass,
                        clearE2e,
                        isHidden,
                        isNsfw,
                        secureScreen,
                        autoLock,
                        catIds,
                        autoCat,
                    ->
                    if (isSaving) return@ProfileEditorDialog
                    isSaving = true
                    scope.launch {
                        val result = try {
                            viewModel.saveProfile(
                                editingProfileId = editingProfile?.profileId,
                                displayName = name,
                                customProfileId = customId,
                                authPolicy = policy,
                                pin = pin,
                                e2ePassphrase = e2ePass,
                                clearE2ePassphrase = clearE2e,
                                isHidden = isHidden,
                                isNsfwVault = isNsfw,
                                forceSecureScreen = secureScreen,
                                autoLockOnBackground = autoLock,
                                selectedCategoryIds = catIds,
                                autoCreateCategory = autoCat,
                            )
                        } finally {
                            isSaving = false
                        }
                        result.onSuccess { saved ->
                            showCreateDialog = false
                            editingProfile = null
                            if (saved.isHidden) {
                                Toast.makeText(
                                    context,
                                    context.getString(ForkR.string.profile_stealth_created_toast),
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }.onFailure { err ->
                            Toast.makeText(
                                context,
                                err.message ?: err::class.simpleName.orEmpty(),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
            )
        }

        deletingProfile?.let { target ->
            AlertDialog(
                onDismissRequest = { deletingProfile = null },
                title = { Text(stringResource(ForkR.string.profile_delete_title)) },
                text = { Text(stringResource(ForkR.string.profile_delete_body, target.displayName)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.deleteProfile(target.profileId).onFailure { err ->
                                Toast.makeText(
                                    context,
                                    err.message ?: err::class.simpleName.orEmpty(),
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                            deletingProfile = null
                        },
                    ) {
                        Text(
                            text = stringResource(ForkR.string.profile_delete_action),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deletingProfile = null }) {
                        Text(stringResource(ForkR.string.sync_cancel))
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileCard(
    profile: ProfileConfig,
    isActive: Boolean,
    isStealthSession: Boolean,
    hasE2e: Boolean,
    onActivate: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onCopySyncId: (() -> Unit)?,
    onLockNow: (() -> Unit)?,
) {
    val containerColor = if (isActive) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.displayName,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (!profile.isDefault) {
                        val catSummary = if (profile.categoryIds.isEmpty()) {
                            stringResource(ForkR.string.profile_categories_none)
                        } else {
                            stringResource(ForkR.string.profile_categories_count, profile.categoryIds.size)
                        }
                        Text(
                            text = catSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (onCopySyncId != null) {
                            Text(
                                text = stringResource(ForkR.string.profile_sync_id_label, profile.profileId),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onEdit != null) {
                        IconButton(onClick = onEdit) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Edit,
                                contentDescription = stringResource(ForkR.string.profile_edit_title),
                            )
                        }
                    }
                    if (onDelete != null) {
                        IconButton(onClick = onDelete) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Delete,
                                contentDescription = stringResource(ForkR.string.profile_delete_action),
                            )
                        }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isActive) {
                    AssistChip(onClick = {}, label = { Text(stringResource(ForkR.string.profile_active_badge)) })
                }
                if (isStealthSession) {
                    AssistChip(onClick = {}, label = { Text(stringResource(ForkR.string.profile_stealth_badge)) })
                }
                if (profile.isNsfwVault) {
                    AssistChip(onClick = {}, label = { Text(stringResource(ForkR.string.profile_nsfw_badge)) })
                }
                if (profile.forceSecureScreen) {
                    AssistChip(onClick = {}, label = { Text(stringResource(ForkR.string.profile_secure_badge)) })
                }
                if (hasE2e) {
                    AssistChip(onClick = {}, label = { Text(stringResource(ForkR.string.profile_e2e_badge)) })
                }
                AssistChip(
                    onClick = {},
                    label = { Text(authPolicyLabel(profile.authPolicy)) },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onCopySyncId != null) {
                    TextButton(onClick = onCopySyncId) {
                        Text(stringResource(ForkR.string.profile_copy_sync_id))
                    }
                }
                if (onLockNow != null) {
                    OutlinedButton(onClick = onLockNow) {
                        Text(stringResource(ForkR.string.profile_lock_now))
                    }
                } else if (!isActive) {
                    val actionRes = if (profile.requiresAuth) {
                        ForkR.string.profile_unlock_action
                    } else {
                        ForkR.string.profile_switch_action
                    }
                    Button(onClick = onActivate) {
                        Text(stringResource(actionRes))
                    }
                }
            }
        }
    }
}

@Composable
private fun authPolicyLabel(policy: ProfileAuthPolicy): String = when (policy) {
    ProfileAuthPolicy.NONE -> stringResource(ForkR.string.profile_auth_open)
    ProfileAuthPolicy.BIOMETRIC_OR_DEVICE -> stringResource(ForkR.string.profile_auth_biometric)
    ProfileAuthPolicy.APP_PIN -> stringResource(ForkR.string.profile_auth_pin)
    ProfileAuthPolicy.BIOMETRIC_OR_PIN -> stringResource(ForkR.string.profile_auth_biometric_or_pin)
}

@Composable
private fun ProfileEditorDialog(
    existing: ProfileConfig?,
    existingHasE2e: Boolean,
    categories: List<Category>,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        displayName: String,
        customProfileId: String?,
        authPolicy: ProfileAuthPolicy,
        pin: String?,
        e2ePassphrase: String?,
        clearE2ePassphrase: Boolean,
        isHidden: Boolean,
        isNsfwVault: Boolean,
        forceSecureScreen: Boolean,
        autoLockOnBackground: Boolean,
        categoryIds: Set<Long>,
        autoCreateCategory: Boolean,
    ) -> Unit,
) {
    val isDefault = existing?.isDefault == true
    var displayName by remember(existing) { mutableStateOf(existing?.displayName.orEmpty()) }
    var customProfileId by remember(existing) { mutableStateOf("") }
    var authPolicy by remember(existing) {
        mutableStateOf(existing?.authPolicy ?: ProfileAuthPolicy.BIOMETRIC_OR_PIN)
    }
    var pin by remember(existing) { mutableStateOf("") }
    var e2ePassphrase by remember(existing) { mutableStateOf("") }
    var clearE2ePassphrase by remember(existing) { mutableStateOf(false) }
    var isHidden by remember(existing) { mutableStateOf(existing?.isHidden ?: false) }
    var isNsfwVault by remember(existing) { mutableStateOf(existing?.isNsfwVault ?: false) }
    var forceSecureScreen by remember(existing) { mutableStateOf(existing?.forceSecureScreen ?: !isDefault) }
    var autoLockOnBackground by remember(existing) { mutableStateOf(existing?.autoLockOnBackground ?: !isDefault) }
    var selectedCategories by remember(existing) { mutableStateOf(existing?.categoryIds ?: emptySet()) }
    var autoCreateCategory by remember(existing) { mutableStateOf(existing == null) }

    val availablePolicies = if (isHidden) {
        listOf(ProfileAuthPolicy.APP_PIN, ProfileAuthPolicy.BIOMETRIC_OR_PIN)
    } else {
        ProfileAuthPolicy.entries
    }
    val needsPin = !isDefault && (
        isHidden || authPolicy == ProfileAuthPolicy.APP_PIN || authPolicy == ProfileAuthPolicy.BIOMETRIC_OR_PIN
        )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (existing == null) ForkR.string.profile_create_action else ForkR.string.profile_edit_title,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text(stringResource(ForkR.string.profile_field_name)) },
                    singleLine = true,
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (existing == null) {
                    OutlinedTextField(
                        value = customProfileId,
                        onValueChange = { customProfileId = it },
                        label = { Text(stringResource(ForkR.string.profile_field_sync_id)) },
                        supportingText = { Text(stringResource(ForkR.string.profile_field_sync_id_hint)) },
                        singleLine = true,
                        enabled = !isSaving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (!isDefault) {
                    Text(
                        text = stringResource(ForkR.string.profile_field_auth_policy),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    availablePolicies.forEach { policy ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isSaving) { authPolicy = policy },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = authPolicy == policy,
                                onClick = { authPolicy = policy },
                                enabled = !isSaving,
                            )
                            Text(authPolicyLabel(policy), style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    if (needsPin) {
                        OutlinedTextField(
                            value = pin,
                            onValueChange = { input ->
                                if (input.length <= MAX_PROFILE_PIN_LENGTH && input.all(Char::isDigit)) {
                                    pin = input
                                }
                            },
                            label = {
                                Text(
                                    stringResource(
                                        if (existing?.pinHash != null) {
                                            ForkR.string.profile_field_pin_keep
                                        } else {
                                            ForkR.string.profile_field_pin
                                        },
                                    ),
                                )
                            },
                            singleLine = true,
                            enabled = !isSaving,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    OutlinedTextField(
                        value = e2ePassphrase,
                        onValueChange = {
                            e2ePassphrase = it
                            if (it.isNotEmpty()) clearE2ePassphrase = false
                        },
                        label = {
                            Text(
                                stringResource(
                                    if (existingHasE2e) {
                                        ForkR.string.profile_field_e2e_passphrase_keep
                                    } else {
                                        ForkR.string.profile_field_e2e_passphrase
                                    },
                                ),
                            )
                        },
                        supportingText = {
                            Text(stringResource(ForkR.string.profile_field_e2e_hint))
                        },
                        singleLine = true,
                        enabled = !isSaving && !clearE2ePassphrase,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (existing != null && existingHasE2e) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isSaving) {
                                    clearE2ePassphrase = !clearE2ePassphrase
                                    if (clearE2ePassphrase) e2ePassphrase = ""
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = clearE2ePassphrase,
                                onCheckedChange = { checked ->
                                    clearE2ePassphrase = checked
                                    if (checked) e2ePassphrase = ""
                                },
                                enabled = !isSaving,
                            )
                            Text(
                                text = stringResource(ForkR.string.profile_field_e2e_clear),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }

                    ToggleRow(
                        title = stringResource(ForkR.string.profile_field_stealth),
                        subtitle = stringResource(ForkR.string.profile_field_stealth_summary),
                        checked = isHidden,
                        onCheckedChange = {
                            isHidden = it
                            val allowsPin = authPolicy == ProfileAuthPolicy.APP_PIN ||
                                authPolicy == ProfileAuthPolicy.BIOMETRIC_OR_PIN
                            if (it && !allowsPin) {
                                authPolicy = ProfileAuthPolicy.APP_PIN
                            }
                        },
                    )
                    ToggleRow(
                        title = stringResource(ForkR.string.profile_field_nsfw),
                        checked = isNsfwVault,
                        onCheckedChange = { isNsfwVault = it },
                    )
                }

                ToggleRow(
                    title = stringResource(ForkR.string.profile_field_secure_screen),
                    checked = forceSecureScreen,
                    onCheckedChange = { forceSecureScreen = it },
                )

                if (!isDefault) {
                    if (authPolicy != ProfileAuthPolicy.NONE) {
                        ToggleRow(
                            title = stringResource(ForkR.string.profile_field_auto_lock),
                            subtitle = stringResource(ForkR.string.profile_field_auto_lock_summary),
                            checked = autoLockOnBackground,
                            onCheckedChange = { autoLockOnBackground = it },
                        )
                    }

                    HorizontalDivider()

                    if (existing == null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isSaving) { autoCreateCategory = !autoCreateCategory },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = autoCreateCategory,
                                onCheckedChange = { autoCreateCategory = it },
                                enabled = !isSaving,
                            )
                            Text(
                                text = stringResource(ForkR.string.profile_field_auto_category),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }

                    Text(
                        text = stringResource(ForkR.string.profile_field_categories),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                        text = stringResource(ForkR.string.profile_field_categories_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    categories.forEach { category ->
                        val checked = category.id in selectedCategories
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isSaving) {
                                    selectedCategories = if (checked) {
                                        selectedCategories - category.id
                                    } else {
                                        selectedCategories + category.id
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedCategories = if (isChecked) {
                                        selectedCategories + category.id
                                    } else {
                                        selectedCategories - category.id
                                    }
                                },
                                enabled = !isSaving,
                            )
                            Text(category.name, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        displayName,
                        customProfileId.ifBlank { null },
                        authPolicy,
                        pin.ifBlank { null },
                        e2ePassphrase.ifBlank { null },
                        clearE2ePassphrase,
                        isHidden,
                        isNsfwVault,
                        forceSecureScreen,
                        if (authPolicy == ProfileAuthPolicy.NONE) false else autoLockOnBackground,
                        selectedCategories,
                        autoCreateCategory,
                    )
                },
                enabled = !isSaving && displayName.isNotBlank(),
            ) {
                Text(stringResource(ForkR.string.profile_save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text(stringResource(ForkR.string.sync_cancel))
            }
        },
    )
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
