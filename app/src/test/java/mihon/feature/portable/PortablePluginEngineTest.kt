package mihon.feature.portable

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import java.security.KeyPairGenerator
import java.security.Signature

class PortablePluginEngineTest {

    @Test
    fun `Ed25519Verifier passes RFC 8032 test vector 1 and rejects tampered message or signature`() {
        val pubKey = PortablePluginSecurity.hexToBytes(
            "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
        )!!
        val sig = PortablePluginSecurity.hexToBytes(
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
                "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
        )!!

        Ed25519Verifier.verify(pubKey, ByteArray(0), sig).shouldBeTrue()
        Ed25519Verifier.verify(pubKey, byteArrayOf(0x01), sig).shouldBeFalse()

        val badSig = sig.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
        Ed25519Verifier.verify(pubKey, ByteArray(0), badSig).shouldBeFalse()
    }

    @Test
    fun `verifySignedRepoIndex verifies JCA Ed25519 signature, enforces key pin, and isolates NSFW entries`() {
        val kpg = KeyPairGenerator.getInstance("Ed25519")
        val kp = kpg.generateKeyPair()
        val spki = kp.public.encoded
        val rawPub32 = spki.copyOfRange(spki.size - 32, spki.size)
        val pubHex = rawPub32.joinToString("") { "%02x".format(it) }

        val sfwBundle = sampleHtmlBundle(pluginId = "community-html-id", isNsfw = false)
        val nsfwBundle = sampleHtmlBundle(pluginId = "community-nsfw-id", isNsfw = true)
        val sfwJson = PortablePluginSecurity.json.encodeToString(PluginBundle.serializer(), sfwBundle)
        val nsfwJson = PortablePluginSecurity.json.encodeToString(PluginBundle.serializer(), nsfwBundle)
        val sfwSha = PortablePluginSecurity.sha256Hex(sfwJson.toByteArray(Charsets.UTF_8))
        val nsfwSha = PortablePluginSecurity.sha256Hex(nsfwJson.toByteArray(Charsets.UTF_8))

        val repoIndex = PluginRepoIndex(
            repoId = "community-portable",
            name = "Community Portable Repo",
            website = "https://repo.example.org",
            signingKeyHex = pubHex,
            updatedAtMs = 1_733_300_000_000L,
            plugins = listOf(
                PluginRepoEntry(
                    manifest = sfwBundle.manifest,
                    kind = SourcePluginKind.DECLARATIVE_HTML,
                    pluginUrl = "https://repo.example.org/plugins/sfw.msync-src.json",
                    sha256Hex = sfwSha,
                ),
                PluginRepoEntry(
                    manifest = nsfwBundle.manifest,
                    kind = SourcePluginKind.DECLARATIVE_HTML,
                    pluginUrl = "https://repo.example.org/plugins/nsfw.msync-src.json",
                    sha256Hex = nsfwSha,
                ),
            ),
        )
        val payloadJson = PortablePluginSecurity.json.encodeToString(PluginRepoIndex.serializer(), repoIndex)
        val sigBytes = Signature.getInstance("Ed25519").run {
            initSign(kp.private)
            update(payloadJson.toByteArray(Charsets.UTF_8))
            sign()
        }
        val sigHex = sigBytes.joinToString("") { "%02x".format(it) }
        val signed = SignedPluginRepoIndex(payloadJson = payloadJson, signatureHex = sigHex)

        // SFW profile hides NSFW entries
        val verifiedSfw = PortablePluginSecurity.verifySignedRepoIndex(
            signed = signed,
            expectedSigningKeyHex = pubHex,
            repoAllowedHosts = listOf("repo.example.org"),
            allowNsfw = false,
        )
        verifiedSfw.plugins shouldHaveSize 1
        verifiedSfw.plugins.first().manifest.pluginId shouldBe "community-html-id"

        // Vault profile sees both
        val verifiedVault = PortablePluginSecurity.verifySignedRepoIndex(
            signed = signed,
            expectedSigningKeyHex = pubHex,
            repoAllowedHosts = listOf("repo.example.org"),
            allowNsfw = true,
        )
        verifiedVault.plugins shouldHaveSize 2

        // Wrong pinned key fails
        shouldThrow<PortablePluginException.SignatureInvalid> {
            PortablePluginSecurity.verifySignedRepoIndex(
                signed = signed,
                expectedSigningKeyHex = "0".repeat(64),
                repoAllowedHosts = listOf("repo.example.org"),
                allowNsfw = false,
            )
        }

        // SHA-256 verification succeeds on exact bundle and rejects tampered bytes
        val verifiedBundle = PortablePluginSecurity.verifyPluginBundleJson(sfwJson, sfwSha)
        verifiedBundle.kind shouldBe SourcePluginKind.DECLARATIVE_HTML
        verifiedBundle.sha256Hex shouldBe sfwSha

        shouldThrow<PortablePluginException.SignatureInvalid> {
            PortablePluginSecurity.verifyPluginBundleJson("$sfwJson ", sfwSha)
        }
    }

    @Test
    fun `validateSandboxedUrl blocks insecure HTTP, SSRF private IPs, IPv4-mapped IPv6, and unallowed hosts`() {
        val allow = listOf("reader.example.org", "127.0.0.1", "::1", "::ffff:127.0.0.1", "localhost")

        PortablePluginSecurity.validateSandboxedUrl("https://reader.example.org/search", allow) shouldBe
            "reader.example.org"
        PortablePluginSecurity.validateSandboxedUrl("https://cdn.reader.example.org/1.webp", allow) shouldBe
            "cdn.reader.example.org"

        shouldThrow<PortablePluginException.InsecureScheme> {
            PortablePluginSecurity.validateSandboxedUrl("http://reader.example.org/search", allow)
        }
        shouldThrow<PortablePluginException.PrivateIpBlocked> {
            PortablePluginSecurity.validateSandboxedUrl("https://localhost/admin", allow)
        }
        shouldThrow<PortablePluginException.PrivateIpBlocked> {
            PortablePluginSecurity.validateSandboxedUrl("https://127.0.0.1/secret", allow)
        }
        shouldThrow<PortablePluginException.PrivateIpBlocked> {
            PortablePluginSecurity.validateSandboxedUrl("https://[::1]/secret", allow)
        }
        shouldThrow<PortablePluginException.PrivateIpBlocked> {
            PortablePluginSecurity.validateSandboxedUrl("https://[::ffff:127.0.0.1]/secret", allow)
        }
        shouldThrow<PortablePluginException.HostNotAllowed> {
            PortablePluginSecurity.validateSandboxedUrl("https://evil.other.org/x", allow)
        }
        shouldThrow<PortablePluginException.HostNotAllowed> {
            PortablePluginSecurity.validateSandboxedUrl("https://user@reader.example.org/x", allow)
        }
    }

    @Test
    fun `PortablePluginParser parses declarative HTML search, chapters, pages, and detects Cloudflare`() {
        val bundle = sampleHtmlBundle(pluginId = "html-demo", isNsfw = false)

        val searchReq = PortablePluginParser.buildSearchRequest(bundle, "solo leveling", 1)
        searchReq.url shouldBe "https://reader.example.org/search?q=solo%20leveling&page=1"

        val searchHtml = """
            <html><body>
              <article class="card">
                <a class="link" href="/series/solo-leveling"><h3 class="title">Solo Leveling</h3></a>
                <span class="author">Chugong</span>
                <img class="cover" data-src="https://cdn.reader.example.org/covers/solo.webp" />
                <span class="genre">Action</span>
                <span class="genre">Fantasy</span>
              </article>
              <a class="next" href="/search?q=solo&page=2">Next</a>
            </body></html>
        """.trimIndent()
        val page = PortablePluginParser.parseSearchResponse(bundle, searchHtml)
        page.hasNextPage.shouldBeTrue()
        page.items shouldHaveSize 1
        page.items.first().title shouldBe "Solo Leveling"
        page.items.first().thumbnailUrl shouldBe "https://cdn.reader.example.org/covers/solo.webp"
        page.items.first().canonicalTags shouldContainExactly listOf("Action", "Fantasy")

        val chaptersHtml = """
            <ul>
              <li class="ch"><a class="ch-link" href="/read/solo-12-5">Bab 12.5 — Extra</a><span class="grp">IDScan</span></li>
            </ul>
        """.trimIndent()
        val chapters = PortablePluginParser.parseChaptersResponse(bundle, chaptersHtml)
        chapters shouldHaveSize 1
        chapters.first().chapterNumber shouldBe 12.5
        chapters.first().scanlator shouldBe "IDScan"

        val pagesHtml = """
            <div id="reader">
              <img class="pg" data-lazy-src="https://cdn.reader.example.org/p1.webp" />
              <img class="pg" src="/img/p2.webp" />
            </div>
        """.trimIndent()
        val pages = PortablePluginParser.parsePagesResponse(bundle, chapters.first().id, pagesHtml)
        pages.pageUrls shouldContainExactly listOf(
            "https://cdn.reader.example.org/p1.webp",
            "https://reader.example.org/img/p2.webp",
        )

        // Cloudflare challenge detection without bypass
        shouldThrow<PortablePluginException.ChallengeRequired> {
            PortablePluginSecurity.detectChallengeResponse(
                url = "https://reader.example.org/search?q=test",
                status = 403,
                body = "<html><title>Just a moment...</title><div class='cf-challenge'>Verify</div></html>",
            )
        }

        // Stable positive 64-bit portable source ID
        val id1 = PortableHttpSource.generatePortableId("html-demo", "id")
        val id2 = PortableHttpSource.generatePortableId("html-demo", "id")
        val idOther = PortableHttpSource.generatePortableId("html-demo-2", "id")
        id1 shouldBe id2
        id1 shouldBeGreaterThan 0L
        id1 shouldNotBe idOther
    }

    private fun sampleHtmlBundle(pluginId: String, isNsfw: Boolean): PluginBundle.DeclarativeHtml {
        return PluginBundle.DeclarativeHtml(
            manifest = SourcePluginManifest(
                pluginId = pluginId,
                name = "Demo HTML",
                lang = "id",
                version = "1.0.0",
                isNsfw = isNsfw,
                allowedHosts = listOf("reader.example.org", "cdn.reader.example.org"),
            ),
            baseUrl = "https://reader.example.org",
            searchUrlTemplate = "https://reader.example.org/search?q={query}&page={page}",
            chaptersUrlTemplate = "https://reader.example.org/series/{mangaId}",
            pagesUrlTemplate = "https://reader.example.org/read/{chapterId}",
            search = HtmlSearchSelectors(
                item = "article.card",
                title = "h3.title",
                url = "a.link",
                author = ".author",
                cover = "img.cover",
                tags = ".genre",
                nextPage = "a.next",
            ),
            chapters = HtmlChapterSelectors(
                item = "li.ch",
                name = "a.ch-link",
                url = "a.ch-link",
                scanlator = ".grp",
            ),
            pages = HtmlPageSelectors(image = "#reader img.pg"),
            headers = mapOf("Referer" to "https://reader.example.org/"),
        )
    }
}
