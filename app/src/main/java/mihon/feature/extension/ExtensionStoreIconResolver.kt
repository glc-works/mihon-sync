package mihon.feature.extension

import java.net.URI

/**
 * Resolves a GitHub repository/organization owner avatar URL for an extension store when its
 * index URL or contact website is hosted on GitHub (`raw.githubusercontent.com`, `github.com`,
 * or `<owner>.github.io`). Returns `null` for non-GitHub hosts or malformed URLs so callers fall
 * back cleanly to the default store icon.
 */
object ExtensionStoreIconResolver {

    private val VALID_GITHUB_OWNER = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$")

    private val RESERVED_GITHUB_PATHS = setOf(
        "about",
        "apps",
        "collections",
        "contact",
        "enterprise",
        "events",
        "explore",
        "features",
        "issues",
        "join",
        "login",
        "marketplace",
        "new",
        "notifications",
        "orgs",
        "pricing",
        "pulls",
        "search",
        "security",
        "settings",
        "sponsors",
        "topics",
        "trending",
    )

    fun resolveOwnerAvatarUrl(
        indexUrl: String,
        websiteUrl: String? = null,
        sizePx: Int = 96,
    ): String? {
        val owner = extractGitHubOwner(indexUrl)
            ?: websiteUrl?.let(::extractGitHubOwner)
            ?: return null
        return "https://github.com/$owner.png?size=${sizePx.coerceIn(32, 256)}"
    }

    internal fun extractGitHubOwner(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.lowercase()?.removeSuffix(".") ?: return null

        val candidate = when {
            host == "raw.githubusercontent.com" || host == "github.com" || host == "www.github.com" -> {
                val firstSegment = uri.path
                    ?.split('/')
                    ?.firstOrNull { it.isNotBlank() }
                    ?: return null
                if (firstSegment.lowercase() in RESERVED_GITHUB_PATHS) return null
                firstSegment
            }
            host.endsWith(".github.io") -> {
                val subdomain = host.removeSuffix(".github.io")
                if (subdomain.isEmpty() || '.' in subdomain || subdomain == "www") return null
                subdomain
            }
            else -> return null
        }

        if ("--" in candidate || !VALID_GITHUB_OWNER.matches(candidate)) return null
        return candidate
    }
}
