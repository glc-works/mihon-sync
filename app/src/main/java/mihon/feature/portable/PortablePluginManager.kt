package mihon.feature.portable

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mihon.core.metro.AppCoroutineScope
import mihon.feature.profile.ProfileManager
import okhttp3.OkHttpClient
import okhttp3.Request
import tachiyomi.core.common.preference.PreferenceStore

@Immutable
data class PortablePluginUiState(
    val activeProfileId: String = "default",
    val activeProfileName: String = "Main",
    val allowNsfw: Boolean = false,
    val repos: List<SavedPortableRepo> = emptyList(),
    val installedPlugins: List<InstalledPortablePlugin> = emptyList(),
    val isBusy: Boolean = false,
    val lastError: String? = null,
)

/**
 * Manages profile-isolated BYOR signed non-APK plugin repositories and installed `.msync-src.json`
 * bundles. Enforces Ed25519 signature verification, key pinning, SHA-256 integrity checks, and
 * strict NSFW profile isolation.
 */
@Inject
@SingleIn(AppScope::class)
class PortablePluginManager(
    @AppCoroutineScope private val scope: CoroutineScope,
    private val preferenceStore: PreferenceStore,
    private val profileManager: ProfileManager,
    private val networkHelper: NetworkHelper,
) {
    private val storeLock = Any()

    private val _state = MutableStateFlow(loadUiStateForActiveProfile())
    val state: StateFlow<PortablePluginUiState> = _state.asStateFlow()

    val sourcesFlow: Flow<List<HttpSource>> = _state.map { ui ->
        ui.installedPlugins
            .filter { ui.allowNsfw || !it.manifest.isNsfw }
            .map { rec ->
                PortableHttpSource(
                    bundle = rec.bundle,
                    customClient = networkHelper.client,
                    allowNsfwProvider = { profileManager.activeProfile.isNsfwVault },
                )
            }
    }

    init {
        scope.launch {
            profileManager.state.collectLatest {
                _state.value = loadUiStateForActiveProfile()
            }
        }
    }

    private fun prefKeyForProfile(profileId: String): String = "msync_portable_plugins_v1_$profileId"

    private fun readProfileStore(profileId: String): PortableProfileStore {
        val raw = preferenceStore.getString(prefKeyForProfile(profileId), "").get()
        if (raw.isBlank()) return PortableProfileStore()
        return runCatching {
            PortablePluginSecurity.json.decodeFromString<PortableProfileStore>(raw)
        }.getOrDefault(PortableProfileStore())
    }

    private fun writeProfileStore(profileId: String, store: PortableProfileStore) {
        val encoded = PortablePluginSecurity.json.encodeToString(PortableProfileStore.serializer(), store)
        preferenceStore.getString(prefKeyForProfile(profileId), "").set(encoded)
    }

    private fun loadUiStateForActiveProfile(): PortablePluginUiState {
        val active = profileManager.activeProfile
        val allowNsfw = active.isNsfwVault
        val store = synchronized(storeLock) { readProfileStore(active.profileId) }
        return PortablePluginUiState(
            activeProfileId = active.profileId,
            activeProfileName = active.displayName,
            allowNsfw = allowNsfw,
            repos = store.repos.map { repo ->
                repo.copy(plugins = repo.plugins.filter { allowNsfw || !it.manifest.isNsfw })
            },
            installedPlugins = store.installedPlugins.filter { allowNsfw || !it.manifest.isNsfw },
        )
    }

    fun clearError() {
        _state.update { it.copy(lastError = null) }
    }

    suspend fun addAndVerifyRepo(
        indexUrl: String,
        expectedSigningKeyHex: String? = null,
        httpClient: OkHttpClient = networkHelper.client,
    ): Result<SavedPortableRepo> {
        val cleanUrl = indexUrl.trim()
        val active = profileManager.activeProfile
        _state.update { it.copy(isBusy = true, lastError = null) }
        return try {
            val saved = withContext(Dispatchers.IO) {
                withTimeout(NETWORK_TIMEOUT_MS) {
                    val repoHost = PortablePluginSecurity.extractHttpsHost(cleanUrl)
                    val body = fetchHttpsText(httpClient, cleanUrl)
                    val signed = PortablePluginSecurity.json.decodeFromString<SignedPluginRepoIndex>(body)
                    val verified = PortablePluginSecurity.verifySignedRepoIndex(
                        signed = signed,
                        expectedSigningKeyHex = expectedSigningKeyHex,
                        repoAllowedHosts = listOf(repoHost),
                        allowNsfw = active.isNsfwVault,
                    )
                    SavedPortableRepo(
                        indexUrl = cleanUrl,
                        repoId = verified.repoId,
                        name = verified.name,
                        website = verified.website,
                        signingKeyHex = verified.signingKeyHex,
                        updatedAtMs = verified.updatedAtMs,
                        plugins = verified.plugins,
                    )
                }
            }
            synchronized(storeLock) {
                val current = readProfileStore(active.profileId)
                val nextRepos = listOf(saved) + current.repos.filterNot { it.indexUrl == saved.indexUrl }
                writeProfileStore(active.profileId, current.copy(repos = nextRepos))
            }
            _state.value = loadUiStateForActiveProfile()
            Result.success(saved)
        } catch (e: CancellationException) {
            _state.update { it.copy(isBusy = false) }
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: e::class.simpleName ?: "Unknown error"
            _state.update { it.copy(isBusy = false, lastError = msg) }
            Result.failure(e)
        }
    }

    suspend fun refreshAllRepos(httpClient: OkHttpClient = networkHelper.client): Result<Int> {
        val active = profileManager.activeProfile
        val currentRepos = synchronized(storeLock) { readProfileStore(active.profileId).repos }
        if (currentRepos.isEmpty()) return Result.success(0)

        _state.update { it.copy(isBusy = true, lastError = null) }
        return try {
            val updated = mutableListOf<SavedPortableRepo>()
            val errors = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                for (repo in currentRepos) {
                    try {
                        withTimeout(NETWORK_TIMEOUT_MS) {
                            val host = PortablePluginSecurity.extractHttpsHost(repo.indexUrl)
                            val body = fetchHttpsText(httpClient, repo.indexUrl)
                            val signed = PortablePluginSecurity.json.decodeFromString<SignedPluginRepoIndex>(body)
                            val verified = PortablePluginSecurity.verifySignedRepoIndex(
                                signed = signed,
                                expectedSigningKeyHex = repo.signingKeyHex,
                                repoAllowedHosts = listOf(host),
                                allowNsfw = active.isNsfwVault,
                            )
                            updated.add(
                                SavedPortableRepo(
                                    indexUrl = repo.indexUrl,
                                    repoId = verified.repoId,
                                    name = verified.name,
                                    website = verified.website,
                                    signingKeyHex = verified.signingKeyHex,
                                    updatedAtMs = verified.updatedAtMs,
                                    plugins = verified.plugins,
                                ),
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        errors.add("${repo.name}: ${e.message ?: e::class.simpleName}")
                        updated.add(repo)
                    }
                }
            }
            synchronized(storeLock) {
                val current = readProfileStore(active.profileId)
                writeProfileStore(active.profileId, current.copy(repos = updated))
            }
            _state.value = loadUiStateForActiveProfile().copy(
                lastError = errors.takeIf { it.isNotEmpty() }?.joinToString("; "),
            )
            Result.success(updated.size - errors.size)
        } catch (e: CancellationException) {
            _state.update { it.copy(isBusy = false) }
            throw e
        }
    }

    fun removeRepo(indexUrl: String) {
        val active = profileManager.activeProfile
        synchronized(storeLock) {
            val current = readProfileStore(active.profileId)
            writeProfileStore(
                active.profileId,
                current.copy(repos = current.repos.filterNot { it.indexUrl == indexUrl }),
            )
        }
        _state.value = loadUiStateForActiveProfile()
    }

    suspend fun installFromRepoEntry(
        entry: PluginRepoEntry,
        httpClient: OkHttpClient = networkHelper.client,
    ): Result<InstalledPortablePlugin> {
        val active = profileManager.activeProfile
        _state.update { it.copy(isBusy = true, lastError = null) }
        return try {
            val installed = withContext(Dispatchers.IO) {
                withTimeout(NETWORK_TIMEOUT_MS) {
                    PortablePluginSecurity.extractHttpsHost(entry.pluginUrl)
                    val bundleJson = fetchHttpsText(httpClient, entry.pluginUrl)
                    val verified = PortablePluginSecurity.verifyPluginBundleJson(
                        bundleJson = bundleJson,
                        expectedSha256Hex = entry.sha256Hex,
                    )
                    if (verified.manifest.isNsfw && !active.isNsfwVault) {
                        throw PortablePluginException.NsfwBlocked(verified.manifest.pluginId)
                    }
                    InstalledPortablePlugin(
                        manifest = verified.manifest,
                        kind = verified.kind,
                        sha256Hex = verified.sha256Hex,
                        bundle = verified.bundle,
                        installedAtMs = System.currentTimeMillis(),
                    )
                }
            }
            persistInstalledPlugin(active.profileId, installed)
            _state.value = loadUiStateForActiveProfile()
            Result.success(installed)
        } catch (e: CancellationException) {
            _state.update { it.copy(isBusy = false) }
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: e::class.simpleName ?: "Unknown error"
            _state.update { it.copy(isBusy = false, lastError = msg) }
            Result.failure(e)
        }
    }

    fun importLocalBundleJson(rawJson: String): Result<InstalledPortablePlugin> {
        val active = profileManager.activeProfile
        return try {
            val verified = PortablePluginSecurity.verifyPluginBundleJson(rawJson, expectedSha256Hex = null)
            if (verified.manifest.isNsfw && !active.isNsfwVault) {
                throw PortablePluginException.NsfwBlocked(verified.manifest.pluginId)
            }
            val installed = InstalledPortablePlugin(
                manifest = verified.manifest,
                kind = verified.kind,
                sha256Hex = verified.sha256Hex,
                bundle = verified.bundle,
                installedAtMs = System.currentTimeMillis(),
            )
            persistInstalledPlugin(active.profileId, installed)
            _state.value = loadUiStateForActiveProfile()
            Result.success(installed)
        } catch (e: Exception) {
            val msg = e.message ?: e::class.simpleName ?: "Unknown error"
            _state.update { it.copy(lastError = msg) }
            Result.failure(e)
        }
    }

    fun uninstallPlugin(pluginId: String) {
        val active = profileManager.activeProfile
        synchronized(storeLock) {
            val current = readProfileStore(active.profileId)
            writeProfileStore(
                active.profileId,
                current.copy(
                    installedPlugins = current.installedPlugins.filterNot { it.manifest.pluginId == pluginId },
                ),
            )
        }
        _state.value = loadUiStateForActiveProfile()
    }

    private fun persistInstalledPlugin(profileId: String, plugin: InstalledPortablePlugin) {
        synchronized(storeLock) {
            val current = readProfileStore(profileId)
            val next = listOf(plugin) + current.installedPlugins.filterNot {
                it.manifest.pluginId == plugin.manifest.pluginId
            }
            writeProfileStore(profileId, current.copy(installedPlugins = next))
        }
    }

    private fun fetchHttpsText(httpClient: OkHttpClient, url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} while fetching $url")
            }
            return resp.body.string()
        }
    }

    companion object {
        private const val NETWORK_TIMEOUT_MS = 30_000L
    }
}
