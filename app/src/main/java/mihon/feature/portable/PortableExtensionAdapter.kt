package mihon.feature.portable

import eu.kanade.tachiyomi.extension.model.Extension
import mihon.domain.extension.model.ContentWarning
import mihon.domain.extension.model.ExtensionStore

/**
 * Adapts portable non-APK repositories and plugins into Mihon's native [ExtensionStore] and
 * [Extension] models so users manage everything seamlessly from Extension Stores and Browse -> Extensions.
 */
object PortableExtensionAdapter {

    const val PKG_PREFIX = "portable.msync."

    fun pkgNameFor(pluginId: String): String = "$PKG_PREFIX$pluginId"

    fun isPortablePkg(pkgName: String): Boolean = pkgName.startsWith(PKG_PREFIX)

    fun pluginIdFromPkg(pkgName: String): String = pkgName.removePrefix(PKG_PREFIX)

    fun SavedPortableRepo.toExtensionStore(): ExtensionStore {
        return ExtensionStore(
            indexUrl = indexUrl,
            name = name,
            badgeLabel = name,
            signingKey = signingKeyHex,
            contact = ExtensionStore.Contact(
                website = website?.takeIf { it.isNotBlank() } ?: indexUrl,
                discord = null,
            ),
            isLegacy = false,
            extensionListUrl = indexUrl,
        )
    }

    fun InstalledPortablePlugin.toLoadedExtension(
        matchingRepo: SavedPortableRepo?,
        matchingEntry: PluginRepoEntry?,
        allowNsfw: Boolean,
    ): Extension.Loaded {
        val hasUpdate = matchingEntry != null && !matchingEntry.sha256Hex.equals(sha256Hex, ignoreCase = true)
        return Extension.Loaded(
            name = manifest.name,
            pkgName = pkgNameFor(manifest.pluginId),
            versionName = manifest.version,
            versionCode = 1L,
            libVersion = 1.0,
            lang = manifest.lang,
            contentWarning = if (manifest.isNsfw) ContentWarning.NSFW else ContentWarning.SAFE,
            isShared = false,
            signatures = listOf(sha256Hex),
            pkgFactory = null,
            sources = listOf(
                PortableHttpSource(
                    bundle = bundle,
                    allowNsfwProvider = { allowNsfw },
                ),
            ),
            hasUpdate = hasUpdate,
            isObsolete = false,
            store = matchingRepo?.toExtensionStore(),
        )
    }

    fun PluginRepoEntry.toAvailableExtension(repo: SavedPortableRepo): Extension.Available {
        val baseUrl = manifest.allowedHosts.firstOrNull()?.let { "https://${it.trim()}" }.orEmpty()
        return Extension.Available(
            name = manifest.name,
            pkgName = pkgNameFor(manifest.pluginId),
            versionName = manifest.version,
            versionCode = 1L,
            libVersion = 1.0,
            lang = manifest.lang,
            contentWarning = if (manifest.isNsfw) ContentWarning.NSFW else ContentWarning.SAFE,
            sources = listOf(
                Extension.Available.Source(
                    id = PortableHttpSource.generatePortableId(manifest.pluginId, manifest.lang),
                    lang = manifest.lang,
                    name = manifest.name,
                    baseUrl = baseUrl,
                ),
            ),
            apkUrl = pluginUrl,
            iconUrl = "",
            store = repo.toExtensionStore(),
        )
    }
}
