package mihon.feature.migration

import androidx.compose.runtime.Immutable
import mihon.feature.portable.InstalledPortablePlugin
import mihon.feature.portable.PluginRepoEntry
import mihon.feature.portable.PortableHttpSource
import mihon.feature.portable.SavedPortableRepo
import mihon.feature.portable.SourcePluginKind
import tachiyomi.domain.source.model.Source
import java.util.Locale

@Immutable
data class MatchedPortablePlugin(
    val pluginId: String,
    val name: String,
    val lang: String,
    val kind: SourcePluginKind,
    val targetSourceId: Long,
    val repoName: String?,
    val repoEntry: PluginRepoEntry?,
    val isInstalled: Boolean,
    val matchScore: Int,
)

@Immutable
data class ApkSourceMigrationCandidate(
    val sourceId: Long,
    val sourceName: String,
    val sourceLang: String,
    val mangaCount: Long,
    val matchedPlugin: MatchedPortablePlugin?,
)

object ApkToPortableMigrationPlanner {

    private const val LOCAL_SOURCE_ID = 0L

    private val DOMAIN_TLD_REGEX = Regex(
        """\.(com|org|net|io|to|id|me|xyz|co|cc|tv|gg|moe|fun|live|site|online|info|app|dev|pro|su|ws|in|my|jp|kr|cn|es|fr|br)\b""",
    )
    private val GENERIC_SUFFIX_REGEX = Regex(
        """\b(scans?|scanlations?|manga|manhwa|manhua|comics?|toons?|reader|official|indonesia|id|en)\b""",
    )
    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")

    fun normalizeExactKey(rawName: String): String {
        val lower = rawName.trim().lowercase(Locale.ROOT)
        val withoutTld = DOMAIN_TLD_REGEX.replace(lower, "")
        return NON_ALNUM_REGEX.replace(withoutTld, "")
    }

    fun normalizeCoreKey(rawName: String): String {
        val lower = rawName.trim().lowercase(Locale.ROOT)
        val withoutTld = DOMAIN_TLD_REGEX.replace(lower, "")
        val stripped = GENERIC_SUFFIX_REGEX.replace(withoutTld, " ")
        return NON_ALNUM_REGEX.replace(stripped, "")
    }

    fun scoreMatch(
        apkName: String,
        apkLang: String,
        candidateName: String,
        candidateLang: String,
        isInstalled: Boolean,
    ): Int {
        val apkExact = normalizeExactKey(apkName)
        val candExact = normalizeExactKey(candidateName)
        if (apkExact.isEmpty() || candExact.isEmpty()) return 0

        val langCompatible = isLanguageCompatible(apkLang, candidateLang)
        val exactLang = apkLang.equals(candidateLang, ignoreCase = true)

        val baseScore = when {
            apkExact == candExact -> 100
            else -> {
                val apkCore = normalizeCoreKey(apkName)
                val candCore = normalizeCoreKey(candidateName)
                when {
                    apkCore.length >= 3 && apkCore == candCore -> 85
                    apkExact.length >= 4 && candExact.length >= 4 &&
                        (apkExact.contains(candExact) || candExact.contains(apkExact)) -> 70
                    apkCore.length >= 4 && candCore.length >= 4 &&
                        (apkCore.contains(candCore) || candCore.contains(apkCore)) -> 60
                    else -> 0
                }
            }
        }
        if (baseScore == 0) return 0

        val langBonus = when {
            exactLang -> 15
            langCompatible -> 8
            else -> -25
        }
        val installedBonus = if (isInstalled) 5 else 0
        val total = baseScore + langBonus + installedBonus
        return if (total >= 65) total else 0
    }

    fun buildMigrationPlan(
        librarySources: List<Pair<Source, Long>>,
        installedPlugins: List<InstalledPortablePlugin>,
        repos: List<SavedPortableRepo>,
    ): List<ApkSourceMigrationCandidate> {
        val installedById = installedPlugins.associateBy { it.manifest.pluginId }
        val portableSourceIds = buildSet {
            for (plugin in installedPlugins) {
                add(
                    PortableHttpSource.generateSourceId(
                        pluginId = plugin.manifest.pluginId,
                        lang = plugin.manifest.lang,
                        kind = plugin.kind,
                    ),
                )
            }
            for (repo in repos) {
                for (entry in repo.plugins) {
                    add(
                        PortableHttpSource.generateSourceId(
                            pluginId = entry.manifest.pluginId,
                            lang = entry.manifest.lang,
                            kind = entry.kind,
                        ),
                    )
                }
            }
        }

        val candidates = buildList {
            val seenPluginIds = hashSetOf<String>()
            for (plugin in installedPlugins) {
                val repoName = repos.firstOrNull { r ->
                    r.plugins.any { it.manifest.pluginId == plugin.manifest.pluginId }
                }?.name
                val entry = repos.asSequence()
                    .flatMap { it.plugins.asSequence() }
                    .firstOrNull { it.manifest.pluginId == plugin.manifest.pluginId }
                seenPluginIds.add(plugin.manifest.pluginId)
                add(
                    CandidatePlugin(
                        pluginId = plugin.manifest.pluginId,
                        name = plugin.manifest.name,
                        lang = plugin.manifest.lang,
                        kind = plugin.kind,
                        repoName = repoName,
                        repoEntry = entry,
                        isInstalled = true,
                    ),
                )
            }
            for (repo in repos) {
                for (entry in repo.plugins) {
                    if (seenPluginIds.add(entry.manifest.pluginId)) {
                        add(
                            CandidatePlugin(
                                pluginId = entry.manifest.pluginId,
                                name = entry.manifest.name,
                                lang = entry.manifest.lang,
                                kind = entry.kind,
                                repoName = repo.name,
                                repoEntry = entry,
                                isInstalled = entry.manifest.pluginId in installedById,
                            ),
                        )
                    }
                }
            }
        }

        return librarySources
            .asSequence()
            .filter { (source, count) ->
                count > 0L && source.id != LOCAL_SOURCE_ID && source.id !in portableSourceIds
            }
            .map { (source, count) ->
                val best = candidates
                    .mapNotNull { cand ->
                        val score = scoreMatch(
                            apkName = source.name,
                            apkLang = source.lang,
                            candidateName = cand.name,
                            candidateLang = cand.lang,
                            isInstalled = cand.isInstalled,
                        )
                        if (score <= 0) {
                            null
                        } else {
                            MatchedPortablePlugin(
                                pluginId = cand.pluginId,
                                name = cand.name,
                                lang = cand.lang,
                                kind = cand.kind,
                                targetSourceId = PortableHttpSource.generateSourceId(
                                    pluginId = cand.pluginId,
                                    lang = cand.lang,
                                    kind = cand.kind,
                                ),
                                repoName = cand.repoName,
                                repoEntry = cand.repoEntry,
                                isInstalled = cand.isInstalled,
                                matchScore = score,
                            )
                        }
                    }
                    .maxByOrNull { it.matchScore }

                ApkSourceMigrationCandidate(
                    sourceId = source.id,
                    sourceName = source.name.ifBlank { source.id.toString() },
                    sourceLang = source.lang,
                    mangaCount = count,
                    matchedPlugin = best,
                )
            }
            .sortedWith(
                compareByDescending<ApkSourceMigrationCandidate> { it.matchedPlugin != null }
                    .thenByDescending { it.matchedPlugin?.isInstalled == true }
                    .thenByDescending { it.mangaCount }
                    .thenBy { it.sourceName.lowercase(Locale.ROOT) },
            )
            .toList()
    }

    fun prioritizeTargetSource(
        currentMigrationSources: List<Long>,
        targetSourceId: Long,
    ): List<Long> {
        return listOf(targetSourceId) + currentMigrationSources.filterNot { it == targetSourceId }
    }

    private fun isLanguageCompatible(apkLang: String, candidateLang: String): Boolean {
        val a = apkLang.trim().lowercase(Locale.ROOT)
        val c = candidateLang.trim().lowercase(Locale.ROOT)
        if (a.isEmpty() || c.isEmpty()) return true
        if (a == c) return true
        return a == "all" || c == "all" || a == "multi" || c == "multi"
    }

    private data class CandidatePlugin(
        val pluginId: String,
        val name: String,
        val lang: String,
        val kind: SourcePluginKind,
        val repoName: String?,
        val repoEntry: PluginRepoEntry?,
        val isInstalled: Boolean,
    )
}
