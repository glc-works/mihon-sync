package mihon.feature.sync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.BuildConfig
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.RestoreBackupRoute
import mihon.sync.auth.GlcPairingResult
import mihon.sync.config.SyncPreferences
import mihon.sync.model.SyncBackendType
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.util.collectAsState
import java.text.DateFormat
import java.util.Date
import mihon.i18n.fork.R as ForkR

@Serializable
data object SettingsSyncScreen : NavKey {

    @Composable
    fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.current
        val scope = rememberCoroutineScope()
        val coordinator = remember { context.appGraph.syncCoordinator }
        val preferences = remember { context.appGraph.syncPreferences }

        val status by coordinator.status.collectAsState()
        val pendingMailboxes by coordinator.pendingMailboxSelection.collectAsState()
        val autoSync by preferences.autoSyncEnabled.collectAsState()
        val deviceName by preferences.deviceName.collectAsState()
        val remotePrefix by preferences.remotePrefix.collectAsState()

        var showGlcConfigDialog by remember { mutableStateOf(false) }
        var showWebDavDialog by remember { mutableStateOf(false) }
        var showS3Dialog by remember { mutableStateOf(false) }
        var showDeviceNameDialog by remember { mutableStateOf(false) }
        var showReseedDialog by remember { mutableStateOf(false) }

        val chooseMihonBackup = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            navigator.push(RestoreBackupRoute(uri.toString()))
        }

        val topBarState = rememberTopAppBarState()

        Scaffold(
            topBarScrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(topBarState),
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(ForkR.string.pref_category_sync),
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { contentPadding ->
            LazyColumn(
                contentPadding = contentPadding,
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(ForkR.string.sync_status_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            val connectionText = when {
                                status.isSyncing -> stringResource(ForkR.string.sync_status_syncing)
                                status.backend == SyncBackendType.GLC_DRIVE ->
                                    stringResource(ForkR.string.sync_status_connected_glc, status.accountLabel)
                                status.backend == SyncBackendType.CUSTOM_WEBDAV ->
                                    stringResource(ForkR.string.sync_status_connected_webdav, status.accountLabel)
                                status.backend == SyncBackendType.CUSTOM_S3 ->
                                    stringResource(ForkR.string.sync_status_connected_s3, status.accountLabel)
                                else -> stringResource(ForkR.string.sync_status_not_configured)
                            }
                            Text(text = connectionText, style = MaterialTheme.typography.bodyMedium)

                            if (status.isSyncing && !status.progressMessage.isNullOrBlank()) {
                                Text(
                                    text = status.progressMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }

                            val lastSyncText = if (status.lastSyncAtMs > 0L) {
                                val formatted = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                    .format(Date(status.lastSyncAtMs))
                                stringResource(ForkR.string.sync_last_synced, formatted)
                            } else {
                                stringResource(ForkR.string.sync_never_synced)
                            }
                            Text(
                                text = lastSyncText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            if (status.isConnected) {
                                val profileState by context.appGraph.profileManager.state.collectAsState()
                                val scopeRevision by context.appGraph.syncProfileScopeHolder.revision.collectAsState()
                                val activeScope = remember(
                                    profileState.activeProfile,
                                    scopeRevision,
                                    status.isSyncing,
                                    status.lastSyncAtMs,
                                ) {
                                    context.appGraph.syncProfileScopeHolder.currentScope()
                                }
                                Text(
                                    text = if (activeScope.isE2eEnabled) {
                                        stringResource(
                                            ForkR.string.sync_active_profile_e2e,
                                            activeScope.displayName,
                                            activeScope.devicesPrefix,
                                        )
                                    } else {
                                        stringResource(
                                            ForkR.string.sync_active_profile_namespace,
                                            activeScope.displayName,
                                            activeScope.devicesPrefix,
                                        )
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (activeScope.isE2eEnabled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                Text(
                                    text = stringResource(ForkR.string.sync_pending_ops, status.pendingOutboxCount),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            if (!status.isSyncing && status.lastError == null &&
                                !status.lastResultSummary.isNullOrBlank()
                            ) {
                                Text(
                                    text = status.lastResultSummary.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }

                            if (status.requiresReauth && status.isConnected) {
                                Text(
                                    text = stringResource(ForkR.string.sync_reauth_banner),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                Button(
                                    enabled = !status.isSyncing,
                                    onClick = {
                                        when (status.backend) {
                                            SyncBackendType.GLC_DRIVE -> {
                                                coordinator.beginGlcOidcSignIn()
                                                    .onSuccess { authUrl -> openAuthUrl(context, authUrl) }
                                                    .onFailure {
                                                        Toast.makeText(
                                                            context,
                                                            ForkR.string.sync_error_client_id_missing,
                                                            Toast.LENGTH_LONG,
                                                        ).show()
                                                        showGlcConfigDialog = true
                                                    }
                                            }
                                            SyncBackendType.CUSTOM_WEBDAV -> showWebDavDialog = true
                                            SyncBackendType.CUSTOM_S3 -> showS3Dialog = true
                                            SyncBackendType.NONE -> Unit
                                        }
                                    },
                                ) {
                                    Text(
                                        stringResource(
                                            if (status.backend == SyncBackendType.GLC_DRIVE) {
                                                ForkR.string.sync_action_sign_in_again
                                            } else {
                                                ForkR.string.sync_action_update_credentials
                                            },
                                        ),
                                    )
                                }
                            } else {
                                status.lastError?.let { err ->
                                    Text(
                                        text = stringResource(ForkR.string.sync_error_prefix, err),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }

                            if (status.isConnected) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = !status.isSyncing,
                                        onClick = {
                                            scope.launch {
                                                val res = coordinator.syncNow()
                                                res.onSuccess { cycle ->
                                                    val msg = if (cycle.pushedOps == 0 && cycle.pulledOps == 0) {
                                                        "Sync complete · already up to date"
                                                    } else {
                                                        "Synced: ↑${cycle.pushedOps}, ↓${cycle.pulledOps}"
                                                    }
                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                }.onFailure { e ->
                                                    val reason = e.message?.takeIf { it.isNotBlank() }
                                                        ?: e::class.simpleName
                                                        ?: "Sync failed"
                                                    Toast.makeText(
                                                        context,
                                                        context.getString(ForkR.string.sync_error_prefix, reason),
                                                        Toast.LENGTH_LONG,
                                                    ).show()
                                                }
                                            }
                                        },
                                    ) {
                                        if (status.isSyncing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                            )
                                        } else {
                                            Text(stringResource(ForkR.string.sync_action_now))
                                        }
                                    }
                                    OutlinedButton(
                                        enabled = !status.isSyncing,
                                        onClick = {
                                            scope.launch {
                                                coordinator.disconnect()
                                                Toast.makeText(
                                                    context,
                                                    ForkR.string.sync_disconnected_toast,
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        },
                                    ) {
                                        Text(stringResource(ForkR.string.sync_action_disconnect))
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    ListItem(
                        headlineContent = { Text(stringResource(ForkR.string.sync_auto_enabled)) },
                        supportingContent = { Text(stringResource(ForkR.string.sync_auto_enabled_summary)) },
                        trailingContent = {
                            Switch(
                                checked = autoSync,
                                onCheckedChange = { enabled ->
                                    preferences.autoSyncEnabled.set(enabled)
                                    coordinator.updatePeriodicSchedule()
                                },
                            )
                        },
                    )
                    HorizontalDivider()
                }

                item {
                    Text(
                        text = stringResource(ForkR.string.sync_provider_section),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                item {
                    ListItem(
                        headlineContent = { Text(stringResource(ForkR.string.sync_glc_login)) },
                        supportingContent = { Text(stringResource(ForkR.string.sync_glc_login_summary)) },
                        modifier = Modifier.clickable {
                            val result = coordinator.beginGlcOidcSignIn()
                            result.onSuccess { authUrl ->
                                openAuthUrl(context, authUrl)
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    ForkR.string.sync_error_client_id_missing,
                                    Toast.LENGTH_LONG,
                                ).show()
                                showGlcConfigDialog = true
                            }
                        },
                    )
                }

                item {
                    ListItem(
                        headlineContent = { Text(stringResource(ForkR.string.sync_glc_config)) },
                        supportingContent = { Text(stringResource(ForkR.string.sync_glc_config_summary)) },
                        modifier = Modifier.clickable { showGlcConfigDialog = true },
                    )
                }

                item {
                    ListItem(
                        headlineContent = { Text(stringResource(ForkR.string.sync_custom_webdav)) },
                        supportingContent = { Text(stringResource(ForkR.string.sync_custom_webdav_summary)) },
                        modifier = Modifier.clickable { showWebDavDialog = true },
                    )
                }

                item {
                    ListItem(
                        headlineContent = { Text(stringResource(ForkR.string.sync_custom_s3)) },
                        supportingContent = { Text(stringResource(ForkR.string.sync_custom_s3_summary)) },
                        modifier = Modifier.clickable { showS3Dialog = true },
                    )
                    HorizontalDivider()
                }

                item {
                    ListItem(
                        headlineContent = { Text(stringResource(ForkR.string.sync_migrate_mihon_title)) },
                        supportingContent = { Text(stringResource(ForkR.string.sync_migrate_mihon_summary)) },
                        modifier = Modifier.clickable {
                            chooseMihonBackup.launch(arrayOf("*/*"))
                        },
                    )
                    HorizontalDivider()
                }

                item {
                    ListItem(
                        headlineContent = { Text(stringResource(ForkR.string.sync_device_name)) },
                        supportingContent = { Text("$deviceName · /$remotePrefix") },
                        modifier = Modifier.clickable { showDeviceNameDialog = true },
                    )
                }

                if (status.isConnected) {
                    item {
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(ForkR.string.sync_devices_section),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    item {
                        ListItem(
                            headlineContent = { Text(deviceName.ifBlank { "Android Device" }) },
                            supportingContent = { Text(stringResource(ForkR.string.sync_device_this)) },
                        )
                    }

                    if (status.peers.isEmpty()) {
                        item {
                            Text(
                                text = stringResource(ForkR.string.sync_devices_no_peers),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                    } else {
                        status.peers.forEach { peer ->
                            item(key = "peer_${peer.deviceId}") {
                                val seenText = if (peer.lastSeenAtMs > 0L) {
                                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                        .format(Date(peer.lastSeenAtMs))
                                } else {
                                    stringResource(ForkR.string.sync_never_synced)
                                }
                                ListItem(
                                    headlineContent = { Text(peer.deviceName) },
                                    supportingContent = {
                                        Text(
                                            stringResource(
                                                ForkR.string.sync_device_peer_meta,
                                                peer.lastSeq,
                                                seenText,
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                    }

                    item {
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(ForkR.string.sync_diagnostics_section),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    item {
                        ListItem(
                            headlineContent = { Text(stringResource(ForkR.string.sync_reseed_title)) },
                            supportingContent = { Text(stringResource(ForkR.string.sync_reseed_summary)) },
                            modifier = Modifier.clickable(enabled = !status.isSyncing) {
                                showReseedDialog = true
                            },
                        )
                    }
                }

                if (DeviceVendorUtil.isHuaweiOrHonor()) {
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(ForkR.string.sync_huawei_bg_title),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = stringResource(ForkR.string.sync_huawei_bg_summary),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            val intent = Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.packageName, null),
                                            ).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            context.startActivity(intent)
                                        }
                                    },
                                ) {
                                    Text(stringResource(ForkR.string.sync_huawei_bg_action))
                                }
                            }
                        }
                    }
                }

                item {
                    ListItem(
                        headlineContent = { Text(stringResource(ForkR.string.sync_copy_diagnostics_title)) },
                        supportingContent = { Text(stringResource(ForkR.string.sync_copy_diagnostics_summary)) },
                        modifier = Modifier.clickable {
                            scope.launch {
                                val report = coordinator.buildDiagnosticsReport(BuildConfig.VERSION_NAME)
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("Mihon Sync Diagnostics", report))
                                Toast.makeText(
                                    context,
                                    ForkR.string.sync_diagnostics_copied_toast,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }

        if (showReseedDialog) {
            AlertDialog(
                onDismissRequest = { showReseedDialog = false },
                title = { Text(stringResource(ForkR.string.sync_reseed_confirm_title)) },
                text = { Text(stringResource(ForkR.string.sync_reseed_confirm_body)) },
                confirmButton = {
                    Button(
                        onClick = {
                            showReseedDialog = false
                            scope.launch {
                                val res = coordinator.forceReseedAndSync()
                                res.onSuccess { cycle ->
                                    val msg = "Reseed complete: ↑${cycle.pushedOps}, ↓${cycle.pulledOps}"
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }.onFailure { e ->
                                    val reason = e.message?.takeIf { it.isNotBlank() }
                                        ?: e::class.simpleName
                                        ?: "Sync failed"
                                    Toast.makeText(
                                        context,
                                        context.getString(ForkR.string.sync_error_prefix, reason),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                        },
                    ) {
                        Text(stringResource(ForkR.string.sync_reseed_confirm_action))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showReseedDialog = false }) {
                        Text(stringResource(ForkR.string.sync_cancel))
                    }
                },
            )
        }

        if (showGlcConfigDialog) {
            GlcConfigDialog(
                preferences = preferences,
                onDismiss = { showGlcConfigDialog = false },
                onSave = { issuer, panelUrl, clientId ->
                    preferences.glcIssuerUrl.set(issuer.trim().ifEmpty { SyncPreferences.DEFAULT_GLC_ISSUER })
                    preferences.glcPanelUrl.set(panelUrl.trim().ifEmpty { SyncPreferences.DEFAULT_GLC_PANEL_URL })
                    preferences.glcClientId.set(clientId.trim().ifEmpty { SyncPreferences.DEFAULT_GLC_CLIENT_ID })
                    showGlcConfigDialog = false
                },
            )
        }

        if (showWebDavDialog) {
            WebDavConfigDialog(
                initialUrl = preferences.webdavUrl.get(),
                initialUsername = preferences.webdavUsername.get(),
                initialPrefix = preferences.remotePrefix.get(),
                onDismiss = { showWebDavDialog = false },
                onConnect = { url, username, password, prefix ->
                    scope.launch {
                        val res = coordinator.configureCustomWebDav(url, username, password, prefix)
                        if (res.isSuccess) {
                            Toast.makeText(context, ForkR.string.sync_connected_toast, Toast.LENGTH_SHORT).show()
                            showWebDavDialog = false
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(
                                    ForkR.string.sync_error_prefix,
                                    res.exceptionOrNull()?.message.orEmpty(),
                                ),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
            )
        }

        if (showS3Dialog) {
            S3ConfigDialog(
                preferences = preferences,
                onDismiss = { showS3Dialog = false },
                onConnect = { endpoint, bucket, region, accessKey, secretKey, prefix, pathStyle ->
                    scope.launch {
                        val res = coordinator.configureCustomS3(
                            endpoint = endpoint,
                            bucket = bucket,
                            region = region,
                            accessKeyId = accessKey,
                            secretAccessKey = secretKey,
                            prefix = prefix,
                            pathStyle = pathStyle,
                        )
                        if (res.isSuccess) {
                            Toast.makeText(context, ForkR.string.sync_connected_toast, Toast.LENGTH_SHORT).show()
                            showS3Dialog = false
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(
                                    ForkR.string.sync_error_prefix,
                                    res.exceptionOrNull()?.message.orEmpty(),
                                ),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
            )
        }

        if (showDeviceNameDialog) {
            DeviceMetaDialog(
                initialName = deviceName,
                initialPrefix = remotePrefix,
                onDismiss = { showDeviceNameDialog = false },
                onSave = { name, prefix ->
                    if (name.isNotBlank()) preferences.deviceName.set(name.trim())
                    preferences.remotePrefix.set(prefix.trim().ifEmpty { SyncPreferences.DEFAULT_PREFIX })
                    showDeviceNameDialog = false
                },
            )
        }

        pendingMailboxes?.let { pending ->
            AlertDialog(
                onDismissRequest = { coordinator.dismissMailboxSelection() },
                title = { Text(stringResource(ForkR.string.sync_choose_mailbox)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        pending.mailboxes.forEach { option ->
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    scope.launch {
                                        val res = coordinator.completeMailboxSelection(
                                            mailboxAddress = option.address,
                                            appVersion = BuildConfig.VERSION_NAME,
                                        )
                                        when (res) {
                                            is GlcPairingResult.Connected -> {
                                                Toast.makeText(
                                                    context,
                                                    ForkR.string.sync_connected_toast,
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                            is GlcPairingResult.Error -> {
                                                Toast.makeText(
                                                    context,
                                                    context.getString(ForkR.string.sync_error_prefix, res.message),
                                                    Toast.LENGTH_LONG,
                                                ).show()
                                            }
                                            is GlcPairingResult.SelectMailbox -> Unit
                                        }
                                    }
                                },
                            ) {
                                Text(
                                    text = if (!option.tenant.isNullOrBlank()) {
                                        "${option.address} (${option.tenant})"
                                    } else {
                                        option.address
                                    },
                                )
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { coordinator.dismissMailboxSelection() }) {
                        Text(stringResource(ForkR.string.sync_cancel))
                    }
                },
            )
        }
    }

    private fun openAuthUrl(context: Context, url: String) {
        val uri = Uri.parse(url)
        val hasCustomTabs = runCatching {
            CustomTabsClient.getPackageName(context, null) != null
        }.getOrDefault(false)
        val launched = if (hasCustomTabs) {
            runCatching {
                CustomTabsIntent.Builder().build().launchUrl(context, uri)
            }.isSuccess
        } else {
            false
        }
        if (!launched) {
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }.onFailure { e ->
                Toast.makeText(
                    context,
                    context.getString(ForkR.string.sync_error_prefix, e.message ?: "No browser available"),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}

@Composable
private fun GlcConfigDialog(
    preferences: SyncPreferences,
    onDismiss: () -> Unit,
    onSave: (issuer: String, panelUrl: String, clientId: String) -> Unit,
) {
    var issuer by remember { mutableStateOf(preferences.glcIssuerUrl.get()) }
    var panelUrl by remember { mutableStateOf(preferences.glcPanelUrl.get()) }
    var clientId by remember { mutableStateOf(preferences.glcClientId.get()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(ForkR.string.sync_glc_config)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = issuer,
                    onValueChange = { issuer = it },
                    label = { Text(stringResource(ForkR.string.sync_field_issuer)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = panelUrl,
                    onValueChange = { panelUrl = it },
                    label = { Text(stringResource(ForkR.string.sync_field_panel_url)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = clientId,
                    onValueChange = { clientId = it },
                    label = { Text(stringResource(ForkR.string.sync_field_client_id)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(issuer, panelUrl, clientId) }) {
                Text(stringResource(ForkR.string.sync_save_and_connect))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(ForkR.string.sync_cancel)) }
        },
    )
}

@Composable
private fun WebDavConfigDialog(
    initialUrl: String,
    initialUsername: String,
    initialPrefix: String,
    onDismiss: () -> Unit,
    onConnect: (url: String, username: String, password: String, prefix: String) -> Unit,
) {
    var url by remember { mutableStateOf(initialUrl) }
    var username by remember { mutableStateOf(initialUsername) }
    var password by remember { mutableStateOf("") }
    var prefix by remember { mutableStateOf(initialPrefix) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(ForkR.string.sync_custom_webdav)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(ForkR.string.sync_field_url)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(stringResource(ForkR.string.sync_field_username)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(ForkR.string.sync_field_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = prefix,
                    onValueChange = { prefix = it },
                    label = { Text(stringResource(ForkR.string.sync_remote_prefix)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConnect(url, username, password, prefix) }) {
                Text(stringResource(ForkR.string.sync_save_and_connect))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(ForkR.string.sync_cancel)) }
        },
    )
}

@Composable
private fun S3ConfigDialog(
    preferences: SyncPreferences,
    onDismiss: () -> Unit,
    onConnect: (
        endpoint: String,
        bucket: String,
        region: String,
        accessKey: String,
        secretKey: String,
        prefix: String,
        pathStyle: Boolean,
    ) -> Unit,
) {
    var endpoint by remember { mutableStateOf(preferences.s3Endpoint.get()) }
    var bucket by remember { mutableStateOf(preferences.s3Bucket.get()) }
    var region by remember { mutableStateOf(preferences.s3Region.get()) }
    var accessKey by remember { mutableStateOf(preferences.s3AccessKeyId.get()) }
    var secretKey by remember { mutableStateOf("") }
    var prefix by remember { mutableStateOf(preferences.remotePrefix.get()) }
    var pathStyle by remember { mutableStateOf(preferences.s3PathStyle.get()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(ForkR.string.sync_custom_s3)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text(stringResource(ForkR.string.sync_field_endpoint)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = bucket,
                    onValueChange = { bucket = it },
                    label = { Text(stringResource(ForkR.string.sync_field_bucket)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = region,
                    onValueChange = { region = it },
                    label = { Text(stringResource(ForkR.string.sync_field_region)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = accessKey,
                    onValueChange = { accessKey = it },
                    label = { Text(stringResource(ForkR.string.sync_field_access_key)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = secretKey,
                    onValueChange = { secretKey = it },
                    label = { Text(stringResource(ForkR.string.sync_field_secret_key)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = prefix,
                    onValueChange = { prefix = it },
                    label = { Text(stringResource(ForkR.string.sync_remote_prefix)) },
                    singleLine = true,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { pathStyle = !pathStyle },
                ) {
                    Checkbox(checked = pathStyle, onCheckedChange = { pathStyle = it })
                    Text(stringResource(ForkR.string.sync_field_path_style))
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConnect(endpoint, bucket, region, accessKey, secretKey, prefix, pathStyle) }) {
                Text(stringResource(ForkR.string.sync_save_and_connect))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(ForkR.string.sync_cancel)) }
        },
    )
}

@Composable
private fun DeviceMetaDialog(
    initialName: String,
    initialPrefix: String,
    onDismiss: () -> Unit,
    onSave: (name: String, prefix: String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var prefix by remember { mutableStateOf(initialPrefix) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(ForkR.string.sync_device_name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(ForkR.string.sync_device_name)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = prefix,
                    onValueChange = { prefix = it },
                    label = { Text(stringResource(ForkR.string.sync_remote_prefix)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(name, prefix) }) {
                Text(stringResource(ForkR.string.sync_save_and_connect))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(ForkR.string.sync_cancel)) }
        },
    )
}
