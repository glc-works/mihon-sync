package mihon.feature.portable

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder

object PortablePluginParser {

    private val CHAPTER_NUMBER_RE = Regex(
        """(?i)(?:ch(?:apter|\.)?|bab|ep(?:isode|\.)?|#)\s*(\d+(?:\.\d+)?)""",
    )
    private val FALLBACK_NUMBER_RE = Regex("""(\d+(?:\.\d+)?)""")

    fun urlEncode(input: String): String {
        return URLEncoder.encode(input, Charsets.UTF_8.name()).replace("+", "%20")
    }

    fun resolveRelativeUrl(baseUrl: String, candidate: String): String {
        val trimmed = candidate.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) return trimmed
        if (trimmed.startsWith("//")) return "https:$trimmed"
        return runCatching {
            URI(baseUrl).resolve(trimmed).toString()
        }.getOrDefault(trimmed)
    }

    fun buildSearchRequest(
        bundle: PluginBundle,
        query: String,
        page: Int,
        allowNsfw: Boolean = true,
    ): PortableHttpRequestSpec {
        val safePage = page.coerceAtLeast(1)
        return when (bundle) {
            is PluginBundle.DeclarativeJson -> {
                val url = bundle.searchUrlTemplate
                    .replace("{query}", urlEncode(query))
                    .replace("{page}", safePage.toString())
                PortablePluginSecurity.validateSandboxedUrl(url, bundle.manifest.allowedHosts)
                PortableHttpRequestSpec(
                    url = url,
                    headers = mapOf("Accept" to "application/json"),
                )
            }
            is PluginBundle.DeclarativeHtml -> {
                val url = bundle.searchUrlTemplate
                    .replace("{query}", urlEncode(query))
                    .replace("{page}", safePage.toString())
                PortablePluginSecurity.validateSandboxedUrl(url, bundle.manifest.allowedHosts)
                PortableHttpRequestSpec(
                    url = url,
                    headers = buildMap {
                        put("Accept", "text/html,application/xhtml+xml")
                        putAll(bundle.headers)
                    },
                )
            }
            is PluginBundle.WasmSandbox -> {
                val action = buildJsonObject {
                    put("action", "search")
                    put("query", query)
                    put("page", safePage)
                }
                RustCoreBridge.buildRequest(bundle, allowNsfw, action)
            }
            is PluginBundle.AidokuAix -> throw PortablePluginException.InvalidManifest(
                "Aidoku .aix sources execute directly via AidokuHttpSource",
            )
        }
    }

    fun buildChaptersRequest(
        bundle: PluginBundle,
        mangaIdOrUrl: String,
        allowNsfw: Boolean = true,
    ): PortableHttpRequestSpec {
        return when (bundle) {
            is PluginBundle.DeclarativeJson -> {
                val url = bundle.chaptersUrlTemplate.replace("{mangaId}", urlEncode(mangaIdOrUrl))
                PortablePluginSecurity.validateSandboxedUrl(url, bundle.manifest.allowedHosts)
                PortableHttpRequestSpec(
                    url = url,
                    headers = mapOf("Accept" to "application/json"),
                )
            }
            is PluginBundle.DeclarativeHtml -> {
                val url = if (mangaIdOrUrl.startsWith("https://")) {
                    mangaIdOrUrl
                } else if (!bundle.chaptersUrlTemplate.isNullOrBlank()) {
                    bundle.chaptersUrlTemplate.replace("{mangaId}", urlEncode(mangaIdOrUrl))
                } else {
                    resolveRelativeUrl(bundle.baseUrl, mangaIdOrUrl)
                }
                PortablePluginSecurity.validateSandboxedUrl(url, bundle.manifest.allowedHosts)
                PortableHttpRequestSpec(
                    url = url,
                    headers = buildMap {
                        put("Accept", "text/html,application/xhtml+xml")
                        putAll(bundle.headers)
                    },
                )
            }
            is PluginBundle.WasmSandbox -> {
                val action = buildJsonObject {
                    put("action", "chapters")
                    put("mangaId", mangaIdOrUrl)
                }
                RustCoreBridge.buildRequest(bundle, allowNsfw, action)
            }
            is PluginBundle.AidokuAix -> throw PortablePluginException.InvalidManifest(
                "Aidoku .aix sources execute directly via AidokuHttpSource",
            )
        }
    }

    fun buildPagesRequest(
        bundle: PluginBundle,
        chapterIdOrUrl: String,
        allowNsfw: Boolean = true,
    ): PortableHttpRequestSpec {
        return when (bundle) {
            is PluginBundle.DeclarativeJson -> {
                val url = bundle.pagesUrlTemplate.replace("{chapterId}", urlEncode(chapterIdOrUrl))
                PortablePluginSecurity.validateSandboxedUrl(url, bundle.manifest.allowedHosts)
                PortableHttpRequestSpec(
                    url = url,
                    headers = mapOf("Accept" to "application/json"),
                )
            }
            is PluginBundle.DeclarativeHtml -> {
                val url = if (chapterIdOrUrl.startsWith("https://")) {
                    chapterIdOrUrl
                } else if (!bundle.pagesUrlTemplate.isNullOrBlank()) {
                    bundle.pagesUrlTemplate.replace("{chapterId}", urlEncode(chapterIdOrUrl))
                } else {
                    resolveRelativeUrl(bundle.baseUrl, chapterIdOrUrl)
                }
                PortablePluginSecurity.validateSandboxedUrl(url, bundle.manifest.allowedHosts)
                PortableHttpRequestSpec(
                    url = url,
                    headers = buildMap {
                        put("Accept", "text/html,application/xhtml+xml")
                        putAll(bundle.headers)
                    },
                )
            }
            is PluginBundle.WasmSandbox -> {
                val action = buildJsonObject {
                    put("action", "pages")
                    put("chapterId", chapterIdOrUrl)
                }
                RustCoreBridge.buildRequest(bundle, allowNsfw, action)
            }
            is PluginBundle.AidokuAix -> throw PortablePluginException.InvalidManifest(
                "Aidoku .aix sources execute directly via AidokuHttpSource",
            )
        }
    }

    fun parseSearchResponse(
        bundle: PluginBundle,
        body: String,
        requestUrl: String = "",
        query: String = "",
        page: Int = 1,
        status: Int = 200,
    ): PortableSearchPage {
        return when (bundle) {
            is PluginBundle.DeclarativeJson -> {
                val parsed = PortablePluginSecurity.json.decodeFromString<PortableSearchPage>(body)
                parsed.copy(
                    items = parsed.items.map { item ->
                        val safeThumb = item.thumbnailUrl?.takeIf { u ->
                            runCatching {
                                PortablePluginSecurity.validateSandboxedUrl(u, bundle.manifest.allowedHosts)
                            }.isSuccess
                        }
                        item.copy(thumbnailUrl = safeThumb)
                    },
                )
            }
            is PluginBundle.DeclarativeHtml -> parseSearchHtml(bundle, body)
            is PluginBundle.WasmSandbox -> {
                val action = buildJsonObject {
                    put("action", "search")
                    put("query", query)
                    put("page", page.coerceAtLeast(1))
                }
                RustCoreBridge.parseSearchResponse(bundle, action, requestUrl, status, body)
            }
            is PluginBundle.AidokuAix -> throw PortablePluginException.InvalidManifest(
                "Aidoku .aix sources execute directly via AidokuHttpSource",
            )
        }
    }

    fun parseChaptersResponse(
        bundle: PluginBundle,
        body: String,
        requestUrl: String = "",
        mangaId: String = "",
        status: Int = 200,
    ): List<PortableChapterItem> {
        return when (bundle) {
            is PluginBundle.DeclarativeJson -> {
                PortablePluginSecurity.json.decodeFromString<List<PortableChapterItem>>(body)
            }
            is PluginBundle.DeclarativeHtml -> parseChaptersHtml(bundle, body)
            is PluginBundle.WasmSandbox -> {
                val action = buildJsonObject {
                    put("action", "chapters")
                    put("mangaId", mangaId)
                }
                RustCoreBridge.parseChaptersResponse(bundle, action, requestUrl, status, body)
            }
            is PluginBundle.AidokuAix -> throw PortablePluginException.InvalidManifest(
                "Aidoku .aix sources execute directly via AidokuHttpSource",
            )
        }
    }

    fun parsePagesResponse(
        bundle: PluginBundle,
        chapterId: String,
        body: String,
        requestUrl: String = "",
        status: Int = 200,
    ): PortablePageList {
        return when (bundle) {
            is PluginBundle.DeclarativeJson -> {
                val parsed = PortablePluginSecurity.json.decodeFromString<PortablePageList>(body)
                parsed.pageUrls.forEach { u ->
                    PortablePluginSecurity.validateSandboxedUrl(u, bundle.manifest.allowedHosts)
                }
                parsed
            }
            is PluginBundle.DeclarativeHtml -> parsePagesHtml(bundle, chapterId, body)
            is PluginBundle.WasmSandbox -> {
                val action = buildJsonObject {
                    put("action", "pages")
                    put("chapterId", chapterId)
                }
                RustCoreBridge.parsePagesResponse(bundle, action, requestUrl, status, body)
            }
            is PluginBundle.AidokuAix -> throw PortablePluginException.InvalidManifest(
                "Aidoku .aix sources execute directly via AidokuHttpSource",
            )
        }
    }

    private fun parseSearchHtml(
        cfg: PluginBundle.DeclarativeHtml,
        html: String,
    ): PortableSearchPage {
        val doc = Jsoup.parse(html, cfg.baseUrl)
        val hasNextPage = !cfg.search.nextPage.isNullOrBlank() &&
            doc.selectFirst(cfg.search.nextPage) != null

        val items = buildList {
            for (card in doc.select(cfg.search.item)) {
                val title = card.selectFirst(cfg.search.title)?.text()?.trim().orEmpty()
                val rawHref = card.selectFirst(cfg.search.url)?.attr("href")?.trim().orEmpty()
                if (title.isEmpty() || rawHref.isEmpty()) continue

                val resolvedUrl = resolveRelativeUrl(cfg.baseUrl, rawHref)
                if (runCatching {
                        PortablePluginSecurity.validateSandboxedUrl(resolvedUrl, cfg.manifest.allowedHosts)
                    }.isFailure
                ) {
                    continue
                }

                val author = cfg.search.author?.takeIf { it.isNotBlank() }
                    ?.let { card.selectFirst(it)?.text()?.trim()?.takeIf(String::isNotEmpty) }

                val rawCover = cfg.search.cover?.takeIf { it.isNotBlank() }
                    ?.let { card.selectFirst(it) }
                    ?.let { extractImageAttr(it, cfg.search.coverAttr) }
                val coverUrl = rawCover?.let { resolveRelativeUrl(cfg.baseUrl, it) }?.takeIf { u ->
                    runCatching {
                        PortablePluginSecurity.validateSandboxedUrl(u, cfg.manifest.allowedHosts)
                    }.isSuccess
                }

                val tags = cfg.search.tags?.takeIf { it.isNotBlank() }
                    ?.let { sel -> card.select(sel).mapNotNull { it.text().trim().takeIf(String::isNotEmpty) } }
                    .orEmpty()

                add(
                    PortableSearchItem(
                        id = resolvedUrl,
                        url = resolvedUrl,
                        title = title,
                        author = author,
                        thumbnailUrl = coverUrl,
                        canonicalTags = tags,
                    ),
                )
            }
        }
        return PortableSearchPage(hasNextPage = hasNextPage, items = items)
    }

    private fun parseChaptersHtml(
        cfg: PluginBundle.DeclarativeHtml,
        html: String,
    ): List<PortableChapterItem> {
        val doc = Jsoup.parse(html, cfg.baseUrl)
        return buildList {
            for (row in doc.select(cfg.chapters.item)) {
                val name = row.selectFirst(cfg.chapters.name)?.text()?.trim().orEmpty()
                val rawHref = row.selectFirst(cfg.chapters.url)?.attr("href")?.trim().orEmpty()
                if (name.isEmpty() || rawHref.isEmpty()) continue

                val resolvedUrl = resolveRelativeUrl(cfg.baseUrl, rawHref)
                if (runCatching {
                        PortablePluginSecurity.validateSandboxedUrl(resolvedUrl, cfg.manifest.allowedHosts)
                    }.isFailure
                ) {
                    continue
                }

                val scanlator = cfg.chapters.scanlator?.takeIf { it.isNotBlank() }
                    ?.let { row.selectFirst(it)?.text()?.trim()?.takeIf(String::isNotEmpty) }

                add(
                    PortableChapterItem(
                        id = resolvedUrl,
                        url = resolvedUrl,
                        name = name,
                        chapterNumber = extractChapterNumber(name),
                        scanlator = scanlator,
                    ),
                )
            }
        }
    }

    private fun parsePagesHtml(
        cfg: PluginBundle.DeclarativeHtml,
        chapterId: String,
        html: String,
    ): PortablePageList {
        val doc = Jsoup.parse(html, cfg.baseUrl)
        val urls = buildList {
            for (img in doc.select(cfg.pages.image)) {
                val raw = extractImageAttr(img, cfg.pages.imageAttr) ?: continue
                val resolved = resolveRelativeUrl(cfg.baseUrl, raw)
                PortablePluginSecurity.validateSandboxedUrl(resolved, cfg.manifest.allowedHosts)
                add(resolved)
            }
        }
        return PortablePageList(chapterId = chapterId, pageUrls = urls)
    }

    private fun extractImageAttr(el: Element, preferredAttr: String?): String? {
        val candidates = buildList {
            if (!preferredAttr.isNullOrBlank()) add(preferredAttr)
            add("data-src")
            add("data-lazy-src")
            add("data-original")
            add("src")
        }
        for (attr in candidates) {
            val value = el.attr(attr).trim()
            if (value.isNotEmpty() && !value.startsWith("data:")) {
                return value
            }
        }
        return null
    }

    internal fun extractChapterNumber(name: String): Double? {
        val m = CHAPTER_NUMBER_RE.find(name) ?: FALLBACK_NUMBER_RE.find(name) ?: return null
        return m.groupValues.getOrNull(1)?.toDoubleOrNull()
    }
}
