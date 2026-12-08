package mihon.feature.portable

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.net.URI
import java.security.MessageDigest

/**
 * Sandboxed `HttpSource` backed by a verified portable non-APK [PluginBundle] (`.msync-src.json`).
 * Integrates transparently with Mihon's Browse, Search, Library Updates, Reader, Downloads,
 * and Sync v1 without requiring APK installation or touching `:source-api`.
 */
class PortableHttpSource(
    val bundle: PluginBundle,
    private val customClient: OkHttpClient? = null,
    private val allowNsfwProvider: () -> Boolean = { true },
) : HttpSource() {

    override val name: String = bundle.manifest.name
    override val lang: String = bundle.manifest.lang
    override val supportsLatest: Boolean = false

    override val baseUrl: String = when (bundle) {
        is PluginBundle.DeclarativeHtml -> bundle.baseUrl.trimEnd('/')
        is PluginBundle.DeclarativeJson -> {
            val uri = URI(
                bundle.searchUrlTemplate
                    .replace("{query}", "test")
                    .replace("{page}", "1"),
            )
            "${uri.scheme}://${uri.authority}"
        }
        is PluginBundle.WasmSandbox -> "https://${bundle.manifest.allowedHosts.first().trim()}"
        is PluginBundle.AidokuAix -> bundle.baseUrl.trimEnd('/').ifBlank {
            "https://${bundle.manifest.allowedHosts.first().trim()}"
        }
    }

    override val id: Long = generatePortableId(bundle.manifest.pluginId, bundle.manifest.lang)

    override val client: OkHttpClient
        get() = customClient ?: super.client

    private val rateWindowLock = Any()
    private val requestTimestampsMs = ArrayDeque<Long>()

    private fun enforcePolicyAndRateLimit() {
        if (bundle.manifest.isNsfw && !allowNsfwProvider()) {
            throw PortablePluginException.NsfwBlocked(bundle.manifest.pluginId)
        }
        val maxRpm = bundle.manifest.maxRequestsPerMinute.coerceAtLeast(1)
        val now = System.currentTimeMillis()
        synchronized(rateWindowLock) {
            while (requestTimestampsMs.isNotEmpty() && now - requestTimestampsMs.first() >= 60_000L) {
                requestTimestampsMs.removeFirst()
            }
            if (requestTimestampsMs.size >= maxRpm) {
                throw PortablePluginException.RateLimited(bundle.manifest.pluginId)
            }
            requestTimestampsMs.addLast(now)
        }
    }

    override fun headersBuilder(): Headers.Builder {
        val builder = super.headersBuilder()
        if (bundle is PluginBundle.DeclarativeHtml) {
            for ((k, v) in bundle.headers) {
                builder.set(k, v)
            }
        }
        return builder
    }

    private fun toOkHttpRequest(spec: PortableHttpRequestSpec): Request =
        buildOkHttpRequest(spec, headersBuilder())

    internal fun buildOkHttpRequest(
        spec: PortableHttpRequestSpec,
        baseHeaders: Headers.Builder = Headers.Builder(),
    ): Request {
        enforcePolicyAndRateLimit()
        PortablePluginSecurity.validateSandboxedUrl(spec.url, bundle.manifest.allowedHosts)
        val mergedHeaders = baseHeaders.apply {
            for ((k, v) in spec.headers) {
                set(k, v)
            }
        }.build()
        return if (spec.method.equals("POST", ignoreCase = true)) {
            val contentType = spec.headers.entries
                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value ?: "application/json; charset=utf-8"
            POST(spec.url, mergedHeaders, (spec.body ?: "").toRequestBody(contentType.toMediaType()))
        } else {
            GET(spec.url, mergedHeaders)
        }
    }

    private data class CheckedResponse(
        val url: String,
        val status: Int,
        val body: String,
    )

    private fun readCheckedBody(response: Response): CheckedResponse {
        val url = response.request.url.toString()
        val status = response.code
        val body = response.use { it.body.string() }
        PortablePluginSecurity.detectChallengeResponse(url, status, body)
        return CheckedResponse(url = url, status = status, body = body)
    }

    @Deprecated("Overrides HttpSource template method")
    override fun popularMangaRequest(page: Int): Request {
        return toOkHttpRequest(PortablePluginParser.buildSearchRequest(bundle, "", page, allowNsfwProvider()))
    }

    @Deprecated("Overrides HttpSource template method")
    override fun popularMangaParse(response: Response): MangasPage {
        val checked = readCheckedBody(response)
        return parseSearchPage(checked)
    }

    @Deprecated("Overrides HttpSource template method")
    override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request {
        return toOkHttpRequest(PortablePluginParser.buildSearchRequest(bundle, query, page, allowNsfwProvider()))
    }

    @Deprecated("Overrides HttpSource template method")
    override fun searchMangaParse(response: Response): MangasPage {
        val checked = readCheckedBody(response)
        return parseSearchPage(checked)
    }

    @Deprecated("Overrides HttpSource template method")
    override fun mangaDetailsRequest(manga: SManga): Request {
        return toOkHttpRequest(PortablePluginParser.buildChaptersRequest(bundle, manga.url, allowNsfwProvider()))
    }

    @Deprecated("Overrides HttpSource template method")
    override fun mangaDetailsParse(response: Response): SManga {
        readCheckedBody(response)
        return SManga.create().apply {
            initialized = true
        }
    }

    @Deprecated("Overrides HttpSource template method")
    override fun chapterListRequest(manga: SManga): Request {
        return toOkHttpRequest(PortablePluginParser.buildChaptersRequest(bundle, manga.url, allowNsfwProvider()))
    }

    @Deprecated("Overrides HttpSource template method")
    override fun chapterListParse(response: Response): List<SChapter> {
        val checked = readCheckedBody(response)
        val parsed = PortablePluginParser.parseChaptersResponse(
            bundle = bundle,
            body = checked.body,
            requestUrl = checked.url,
            status = checked.status,
        )
        return parsed.map { item ->
            SChapter.create().apply {
                url = item.id
                name = item.name
                chapter_number = item.chapterNumber?.toFloat() ?: -1f
                scanlator = item.scanlator
            }
        }
    }

    @Deprecated("Overrides HttpSource template method")
    override fun pageListRequest(chapter: SChapter): Request {
        return toOkHttpRequest(PortablePluginParser.buildPagesRequest(bundle, chapter.url, allowNsfwProvider()))
    }

    @Deprecated("Overrides HttpSource template method")
    override fun pageListParse(response: Response): List<Page> {
        val checked = readCheckedBody(response)
        val parsed = PortablePluginParser.parsePagesResponse(
            bundle = bundle,
            chapterId = checked.url,
            body = checked.body,
            requestUrl = checked.url,
            status = checked.status,
        )
        return parsed.pageUrls.mapIndexed { idx, imgUrl ->
            Page(index = idx, url = "", imageUrl = imgUrl)
        }
    }

    @Deprecated("Overrides HttpSource template method")
    override fun imageRequest(page: Page): Request {
        val imgUrl = requireNotNull(page.imageUrl) { "Missing imageUrl on portable page" }
        PortablePluginSecurity.validateSandboxedUrl(imgUrl, bundle.manifest.allowedHosts)
        return GET(imgUrl, headers)
    }

    private fun parseSearchPage(checked: CheckedResponse): MangasPage {
        val parsed = PortablePluginParser.parseSearchResponse(
            bundle = bundle,
            body = checked.body,
            requestUrl = checked.url,
            status = checked.status,
        )
        val mangas = parsed.items.map { item ->
            SManga.create().apply {
                url = item.id
                title = item.title
                author = item.author
                thumbnail_url = item.thumbnailUrl
                genre = item.canonicalTags.takeIf { it.isNotEmpty() }?.joinToString(", ")
                initialized = true
            }
        }
        return MangasPage(mangas = mangas, hasNextPage = parsed.hasNextPage)
    }

    companion object {
        fun generateSourceId(pluginId: String, lang: String, kind: SourcePluginKind): Long {
            return if (kind == SourcePluginKind.AIDOKU_AIX) {
                generatePortableId("aidoku:$pluginId", lang)
            } else {
                generatePortableId(pluginId, lang)
            }
        }

        fun generatePortableId(pluginId: String, lang: String): Long {
            val key = "portable:${pluginId.lowercase()}/${lang.lowercase()}/$PORTABLE_PLUGIN_ABI_VERSION"
            val bytes = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            return (0..7).map { (bytes[it].toLong() and 0xff) shl (8 * (7 - it)) }
                .reduce(Long::or) and Long.MAX_VALUE
        }
    }
}
