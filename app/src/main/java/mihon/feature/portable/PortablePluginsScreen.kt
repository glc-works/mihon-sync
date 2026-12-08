package mihon.feature.portable

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import mihon.core.navigation.LocalNavigator
import tachiyomi.presentation.core.components.material.Scaffold
import mihon.i18n.fork.R as ForkR

@Serializable
data object PortablePluginsScreen : NavKey {

    @Composable
    fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.current
        val scope = rememberCoroutineScope()
        val manager = remember { context.appGraph.portablePluginManager }
        val state by manager.state.collectAsState()

        var showAddRepoDialog by remember { mutableStateOf(false) }

        val importBundleLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (raw.isNullOrBlank()) {
                    Toast.makeText(
                        context,
                        context.getString(ForkR.string.portable_plugin_read_failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@launch
                }
                manager.importLocalBundleJson(raw).onSuccess { installed ->
                    Toast.makeText(
                        context,
                        context.getString(ForkR.string.portable_plugin_installed_toast, installed.manifest.name),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(ForkR.string.portable_plugins_title),
                    navigateUp = navigator::pop,
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { paddingValues ->
            LazyColumn(
                contentPadding = paddingValues,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                item(key = "header_info") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(ForkR.string.portable_plugins_header_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(
                                    if (BuildConfig.ALLOW_APK_EXTENSIONS) {
                                        ForkR.string.portable_plugins_header_body
                                    } else {
                                        ForkR.string.portable_plugins_clean_mode_body
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(
                                    if (state.allowNsfw) {
                                        ForkR.string.portable_plugins_profile_nsfw_allowed
                                    } else {
                                        ForkR.string.portable_plugins_profile_sfw_only
                                    },
                                    state.activeProfileName,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            val rustAvailable = remember { RustCoreBridge.isAvailable }
                            Text(
                                text = if (rustAvailable) {
                                    stringResource(
                                        ForkR.string.portable_plugins_rust_engine_active,
                                        RustCoreBridge.CORE_VERSION,
                                    )
                                } else {
                                    stringResource(ForkR.string.portable_plugins_rust_engine_unavailable)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = { showAddRepoDialog = true },
                                    enabled = !state.isBusy,
                                ) {
                                    Text(stringResource(ForkR.string.portable_plugins_add_repo))
                                }
                                OutlinedButton(
                                    onClick = { importBundleLauncher.launch(arrayOf("application/json", "*/*")) },
                                    enabled = !state.isBusy,
                                ) {
                                    Text(stringResource(ForkR.string.portable_plugins_import_file))
                                }
                            }
                            if (state.repos.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { scope.launch { manager.refreshAllRepos() } },
                                    enabled = !state.isBusy,
                                ) {
                                    if (state.isBusy) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                        )
                                        Spacer(modifier = Modifier.size(8.dp))
                                    }
                                    Text(stringResource(ForkR.string.portable_plugins_refresh_repos))
                                }
                            }
                            if (!state.lastError.isNullOrBlank()) {
                                Text(
                                    text = state.lastError.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }

                item(key = "section_repos") {
                    Text(
                        text = stringResource(ForkR.string.portable_plugins_repos_section, state.repos.size),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                if (state.repos.isEmpty()) {
                    item(key = "empty_repos") {
                        Text(
                            text = stringResource(ForkR.string.portable_plugins_repos_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(state.repos, key = { "repo_${it.indexUrl}" }) { repo ->
                        val installedById = remember(state.installedPlugins) {
                            state.installedPlugins.associateBy { it.manifest.pluginId }
                        }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(repo.name, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            text = repo.indexUrl,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = stringResource(
                                                ForkR.string.portable_plugins_key_badge,
                                                repo.signingKeyHex.take(16),
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    TextButton(onClick = { manager.removeRepo(repo.indexUrl) }) {
                                        Text(stringResource(ForkR.string.portable_plugins_remove))
                                    }
                                }
                                HorizontalDivider()
                                for (entry in repo.plugins) {
                                    val existing = installedById[entry.manifest.pluginId]
                                    val upToDate = existing?.sha256Hex.equals(entry.sha256Hex, ignoreCase = true)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${entry.manifest.name} (${entry.manifest.lang.uppercase()})",
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                            val kindLabel = pluginKindLabel(entry.kind)
                                            Text(
                                                text = "v${entry.manifest.version} · $kindLabel · " +
                                                    "SHA-256 ${entry.sha256Hex.take(10)}…",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    manager.installFromRepoEntry(entry).onSuccess {
                                                        Toast.makeText(
                                                            context,
                                                            context.getString(
                                                                ForkR.string.portable_plugin_installed_toast,
                                                                entry.manifest.name,
                                                            ),
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }
                                                }
                                            },
                                            enabled = !state.isBusy,
                                        ) {
                                            Text(
                                                stringResource(
                                                    when {
                                                        upToDate -> ForkR.string.portable_plugins_installed_badge
                                                        existing != null -> ForkR.string.portable_plugins_update
                                                        else -> ForkR.string.portable_plugins_install
                                                    },
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "section_installed") {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            ForkR.string.portable_plugins_installed_section,
                            state.installedPlugins.size,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                if (state.installedPlugins.isEmpty()) {
                    item(key = "empty_installed") {
                        Text(
                            text = stringResource(ForkR.string.portable_plugins_installed_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(state.installedPlugins, key = { "installed_${it.manifest.pluginId}" }) { plugin ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${plugin.manifest.name} (${plugin.manifest.lang.uppercase()})",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = "${plugin.manifest.pluginId} v${plugin.manifest.version} · " +
                                            "${pluginKindLabel(plugin.kind)} · ${
                                                plugin.manifest.allowedHosts.joinToString(", ")
                                            }",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = { manager.uninstallPlugin(plugin.manifest.pluginId) }) {
                                    Text(stringResource(ForkR.string.portable_plugins_uninstall))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showAddRepoDialog) {
            AddPortableRepoDialog(
                onDismiss = { showAddRepoDialog = false },
                onSubmit = { url, pinnedKey ->
                    showAddRepoDialog = false
                    scope.launch {
                        manager.addAndVerifyRepo(url, pinnedKey).onSuccess { saved ->
                            Toast.makeText(
                                context,
                                context.getString(
                                    ForkR.string.portable_plugins_repo_added_toast,
                                    saved.name,
                                    saved.plugins.size,
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun AddPortableRepoDialog(
    onDismiss: () -> Unit,
    onSubmit: (url: String, pinnedKeyHex: String?) -> Unit,
) {
    var indexUrl by remember { mutableStateOf("") }
    var pinnedKey by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(ForkR.string.portable_plugins_add_repo)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = indexUrl,
                    onValueChange = { indexUrl = it },
                    label = { Text(stringResource(ForkR.string.portable_plugins_field_url)) },
                    placeholder = { Text("https://…/index.json") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pinnedKey,
                    onValueChange = { pinnedKey = it },
                    label = { Text(stringResource(ForkR.string.portable_plugins_field_key)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(indexUrl.trim(), pinnedKey.trim().ifBlank { null }) },
                enabled = indexUrl.isNotBlank(),
            ) {
                Text(stringResource(ForkR.string.portable_plugins_verify_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(ForkR.string.sync_cancel))
            }
        },
    )
}

private fun pluginKindLabel(kind: SourcePluginKind): String = when (kind) {
    SourcePluginKind.DECLARATIVE_JSON -> "JSON"
    SourcePluginKind.DECLARATIVE_HTML -> "HTML"
    SourcePluginKind.WASM_SANDBOX -> "WASM (Tier 3)"
}
