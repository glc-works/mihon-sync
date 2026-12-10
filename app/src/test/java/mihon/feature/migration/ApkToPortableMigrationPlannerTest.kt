package mihon.feature.migration

import mihon.feature.portable.InstalledPortablePlugin
import mihon.feature.portable.PluginBundle
import mihon.feature.portable.PluginRepoEntry
import mihon.feature.portable.PortableHttpSource
import mihon.feature.portable.PortableRepoFormat
import mihon.feature.portable.SavedPortableRepo
import mihon.feature.portable.SourcePluginKind
import mihon.feature.portable.SourcePluginManifest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.domain.source.model.Source

class ApkToPortableMigrationPlannerTest {

    @Test
    fun `matches APK sources to Aidoku and Portable plugins ignoring TLD and spacing`() {
        val komikuEntry = aidokuEntry("id.komikucom", "Komiku.com", "id")
        val asuraEntry = aidokuEntry("en.asurascans", "AsuraScans", "en")
        val batoEntry = aidokuEntry("multi.batoto", "Bato.to", "all")

        val installedAsura = InstalledPortablePlugin(
            manifest = asuraEntry.manifest,
            kind = SourcePluginKind.AIDOKU_AIX,
            sha256Hex = "",
            bundle = PluginBundle.AidokuAix(
                manifest = asuraEntry.manifest,
                baseUrl = "https://asuracomic.net",
                aixFilePath = "/tmp/asura.aix",
            ),
            installedAtMs = 100L,
        )

        val repo = SavedPortableRepo(
            indexUrl = "https://aidoku-community.github.io/sources/index.min.json",
            repoId = "aidoku:community",
            name = "Aidoku Community",
            signingKeyHex = "aidoku-wasm",
            updatedAtMs = 100L,
            plugins = listOf(komikuEntry, asuraEntry, batoEntry),
            format = PortableRepoFormat.AIDOKU_INDEX,
        )

        val alreadyPortableId = PortableHttpSource.generateSourceId(
            pluginId = asuraEntry.manifest.pluginId,
            lang = asuraEntry.manifest.lang,
            kind = SourcePluginKind.AIDOKU_AIX,
        )

        val librarySources = listOf(
            Source(id = 0L, lang = "other", name = "Local source", supportsLatest = false, isStub = false) to 5L,
            Source(id = alreadyPortableId, lang = "en", name = "AsuraScans", supportsLatest = false, isStub = false) to
                3L,
            Source(id = 101L, lang = "id", name = "Komiku", supportsLatest = true, isStub = false) to 14L,
            Source(id = 102L, lang = "en", name = "Asura Scans", supportsLatest = true, isStub = false) to 9L,
            Source(id = 103L, lang = "en", name = "Batoto", supportsLatest = true, isStub = false) to 6L,
            Source(id = 104L, lang = "id", name = "Obscure Unlisted Site", supportsLatest = true, isStub = false) to 2L,
        )

        val plan = ApkToPortableMigrationPlanner.buildMigrationPlan(
            librarySources = librarySources,
            installedPlugins = listOf(installedAsura),
            repos = listOf(repo),
        )

        // Local source (0L) and already-portable AsuraScans are excluded
        assertEquals(4, plan.size)

        // Installed match comes first
        assertEquals(102L, plan[0].sourceId)
        assertNotNull(plan[0].matchedPlugin)
        assertEquals("en.asurascans", plan[0].matchedPlugin?.pluginId)
        assertTrue(plan[0].matchedPlugin?.isInstalled == true)

        // Repo matches follow sorted by manga count descending
        assertEquals(101L, plan[1].sourceId)
        assertEquals("id.komikucom", plan[1].matchedPlugin?.pluginId)
        assertTrue(plan[1].matchedPlugin?.isInstalled == false)

        assertEquals(103L, plan[2].sourceId)
        assertEquals("multi.batoto", plan[2].matchedPlugin?.pluginId)

        // Unmatched source stays last with null matchedPlugin
        assertEquals(104L, plan[3].sourceId)
        assertNull(plan[3].matchedPlugin)
    }

    @Test
    fun `prioritizeTargetSource puts matched non-APK source first without duplicates`() {
        val updated = ApkToPortableMigrationPlanner.prioritizeTargetSource(
            currentMigrationSources = listOf(10L, 999L, 20L),
            targetSourceId = 999L,
        )
        assertEquals(listOf(999L, 10L, 20L), updated)
    }

    private fun aidokuEntry(id: String, name: String, lang: String): PluginRepoEntry {
        return PluginRepoEntry(
            manifest = SourcePluginManifest(
                pluginId = id,
                name = name,
                lang = lang,
                version = "v1",
                allowedHosts = listOf("example.org"),
            ),
            kind = SourcePluginKind.AIDOKU_AIX,
            pluginUrl = "https://aidoku-community.github.io/sources/sources/$id-v1.aix",
            sha256Hex = "",
            aidokuVersion = 1,
        )
    }
}
