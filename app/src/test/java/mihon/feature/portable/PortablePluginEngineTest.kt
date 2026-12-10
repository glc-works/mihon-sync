package mihon.feature.portable

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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

    @Test
    fun `Tier-3 wasmi WASM plugin executes GraphQL POST via RustCoreBridge when native lib is loaded`() {
        val wasmBundle = sampleWasmGraphqlBundle()
        val bundleJson = PortablePluginSecurity.json.encodeToString(PluginBundle.serializer(), wasmBundle)
        val bundleSha = PortablePluginSecurity.sha256Hex(bundleJson.toByteArray(Charsets.UTF_8))

        if (RustCoreBridge.isAvailable) {
            val verified = PortablePluginSecurity.verifyPluginBundleJson(bundleJson, bundleSha)
            verified.kind shouldBe SourcePluginKind.WASM_SANDBOX
            verified.sha256Hex shouldBe bundleSha

            val req = PortablePluginParser.buildSearchRequest(wasmBundle, "solo", 1, allowNsfw = false)
            req.method shouldBe "POST"
            req.url shouldBe "https://api.example.org/graphql"
            req.headers["content-type"] shouldBe "application/json"
            req.body shouldBe """{"query":"{ catalog { id title } }"}"""

            val page = PortablePluginParser.parseSearchResponse(
                bundle = wasmBundle,
                body = """{"data":{"catalog":[]}}""",
                requestUrl = req.url,
                query = "solo",
                page = 1,
                status = 200,
            )
            page.hasNextPage.shouldBeFalse()
            page.items shouldHaveSize 1
            page.items.first().id shouldBe "demo-1"
            page.items.first().title shouldBe "Example WASM Series"
            page.items.first().author shouldBe "Template Author"
            page.items.first().thumbnailUrl shouldBe "https://cdn.example.org/cover.webp"
            page.items.first().canonicalTags shouldContainExactly listOf("fantasy", "adventure")

            // Verify PortableHttpSource constructs an actual POST OkHttp Request with JSON body
            val source = PortableHttpSource(wasmBundle)
            source.baseUrl shouldBe "https://api.example.org"
            val okReq = source.buildOkHttpRequest(req)
            okReq.method shouldBe "POST"
            okReq.url.toString() shouldBe "https://api.example.org/graphql"
            okReq.body shouldNotBe null
        } else {
            // In plain JVM CI without MSYNC_RUST_LIB_DIR, verify clean error reporting rather than crashing
            shouldThrow<PortablePluginException.InvalidManifest> {
                PortablePluginSecurity.verifyPluginBundleJson(bundleJson, bundleSha)
            }
            shouldThrow<PortablePluginException.InvalidManifest> {
                PortablePluginParser.buildSearchRequest(wasmBundle, "solo", 1, allowNsfw = false)
            }
        }
    }

    @Test
    fun `PortableExtensionAdapter maps portable repos and plugins into native Extension models`() {
        val bundle = sampleWasmGraphqlBundle()
        val entry = PluginRepoEntry(
            manifest = bundle.manifest,
            kind = SourcePluginKind.WASM_SANDBOX,
            pluginUrl = "https://repo.example.org/plugins/example-wasm-graphql.msync-src.json",
            sha256Hex = "a".repeat(64),
        )
        val repo = SavedPortableRepo(
            indexUrl = "https://repo.example.org/index.json",
            repoId = "community-repo",
            name = "Community Store",
            website = "https://repo.example.org",
            signingKeyHex = "b".repeat(64),
            updatedAtMs = 1_733_300_000_000L,
            plugins = listOf(entry),
        )

        val store = with(PortableExtensionAdapter) { repo.toExtensionStore() }
        store.indexUrl shouldBe "https://repo.example.org/index.json"
        store.name shouldBe "Community Store"
        store.signingKey shouldBe "b".repeat(64)

        val available = with(PortableExtensionAdapter) { entry.toAvailableExtension(repo) }
        PortableExtensionAdapter.isPortablePkg(available.pkgName).shouldBeTrue()
        PortableExtensionAdapter.pluginIdFromPkg(available.pkgName) shouldBe "example-wasm-graphql"
        available.store.name shouldBe "Community Store"
        available.sources shouldHaveSize 1
        available.sources.first().baseUrl shouldBe "https://api.example.org"

        val installedUpToDate = InstalledPortablePlugin(
            manifest = bundle.manifest,
            kind = SourcePluginKind.WASM_SANDBOX,
            sha256Hex = "a".repeat(64),
            bundle = bundle,
            installedAtMs = 1_733_300_000_000L,
        )
        val loadedSame = with(PortableExtensionAdapter) {
            installedUpToDate.toLoadedExtension(repo, entry, allowNsfw = false)
        }
        loadedSame.hasUpdate.shouldBeFalse()
        loadedSame.pkgName shouldBe available.pkgName

        val installedOlder = installedUpToDate.copy(sha256Hex = "c".repeat(64))
        val loadedWithUpdate = with(PortableExtensionAdapter) {
            installedOlder.toLoadedExtension(repo, entry, allowNsfw = false)
        }
        loadedWithUpdate.hasUpdate.shouldBeTrue()
    }

    @Test
    fun `Aidoku chapterRef roundtrip and PortableExtensionAdapter Aidoku mapping work cleanly`() {
        val encoded = AidokuHttpSource.encodeChapterRef("manga/123?a=1", "ch::45.5/extra")
        val (mangaKey, chapterKey) = AidokuHttpSource.decodeChapterRef(encoded)
        mangaKey shouldBe "manga/123?a=1"
        chapterKey shouldBe "ch::45.5/extra"

        val manifest = SourcePluginManifest(
            pluginId = "en.solo",
            name = "Solo Aidoku",
            lang = "en",
            version = "v2",
            isNsfw = false,
            allowedHosts = listOf("reader.example.org"),
        )
        val entryV2 = PluginRepoEntry(
            manifest = manifest,
            kind = SourcePluginKind.AIDOKU_AIX,
            pluginUrl = "https://repo.example.org/sources/en.solo-v2.aix",
            sha256Hex = "",
            iconUrl = "https://repo.example.org/icons/en.solo-v2.png",
            aidokuVersion = 2,
        )
        val repo = SavedPortableRepo(
            indexUrl = "https://repo.example.org/index.min.json",
            repoId = "aidoku:repo.example.org",
            name = "Aidoku Demo Repo",
            website = "https://repo.example.org",
            signingKeyHex = "aidoku-wasm",
            updatedAtMs = 1_733_300_000_000L,
            plugins = listOf(entryV2),
            format = PortableRepoFormat.AIDOKU_INDEX,
        )

        val available = with(PortableExtensionAdapter) { entryV2.toAvailableExtension(repo) }
        available.iconUrl shouldBe "https://repo.example.org/icons/en.solo-v2.png"
        available.versionCode shouldBe 2L

        val installedV1 = InstalledPortablePlugin(
            manifest = manifest.copy(version = "v1"),
            kind = SourcePluginKind.AIDOKU_AIX,
            sha256Hex = "1".repeat(64),
            bundle = PluginBundle.AidokuAix(
                manifest = manifest.copy(version = "v1"),
                baseUrl = "https://reader.example.org",
                aixFilePath = "/tmp/fake.aix",
                sourceVersion = 1,
                iconUrl = "https://repo.example.org/icons/en.solo-v1.png",
            ),
            installedAtMs = 1_733_300_000_000L,
        )
        val loadedV1 = with(PortableExtensionAdapter) {
            installedV1.toLoadedExtension(repo, entryV2, allowNsfw = false)
        }
        loadedV1.hasUpdate.shouldBeTrue()
        loadedV1.versionCode shouldBe 1L
        loadedV1.sources.first().id shouldBe available.sources.first().id

        val installedV2 = installedV1.copy(
            manifest = manifest,
            bundle = (installedV1.bundle as PluginBundle.AidokuAix).copy(sourceVersion = 2),
        )
        val loadedV2 = with(PortableExtensionAdapter) {
            installedV2.toLoadedExtension(repo, entryV2, allowNsfw = false)
        }
        loadedV2.hasUpdate.shouldBeFalse()
    }

    @Test
    fun `Aidoku aix repo parser and wasmi runtime execute end-to-end across AidokuHttpBridge`() {
        val repoJson = """
            {
              "name": "Community Aidoku Demo",
              "sources": [
                {
                  "id": "en.solo",
                  "name": "Solo Aidoku",
                  "version": 2,
                  "iconURL": "icons/en.solo-v2.png",
                  "downloadURL": "sources/en.solo-v2.aix",
                  "languages": ["en"],
                  "contentRating": 0,
                  "baseURL": "https://reader.example.org"
                },
                {
                  "id": "en.nsfw",
                  "name": "NSFW Aidoku",
                  "version": 1,
                  "iconURL": "icons/en.nsfw-v1.png",
                  "downloadURL": "sources/en.nsfw-v1.aix",
                  "languages": ["en"],
                  "contentRating": 2,
                  "baseURL": "https://nsfw.example.org"
                }
              ]
            }
        """.trimIndent()
        val aixB64 = sampleAidokuAixBase64()

        if (RustCoreBridge.isAvailable) {
            val sfwRepo = RustCoreBridge.parseAidokuRepoIndex(
                indexJson = repoJson,
                indexUrl = "https://aidoku.example.org/repo/index.min.json",
                allowNsfw = false,
            )
            sfwRepo.name shouldBe "Community Aidoku Demo"
            sfwRepo.sources shouldHaveSize 1
            sfwRepo.sources.first().iconUrl shouldBe "https://aidoku.example.org/repo/icons/en.solo-v2.png"
            sfwRepo.sources.first().downloadUrl shouldBe "https://aidoku.example.org/repo/sources/en.solo-v2.aix"

            val vaultRepo = RustCoreBridge.parseAidokuRepoIndex(
                indexJson = repoJson,
                indexUrl = "https://aidoku.example.org/repo/index.min.json",
                allowNsfw = true,
            )
            vaultRepo.sources shouldHaveSize 2

            val info = RustCoreBridge.inspectAidokuAix(aixB64)
            info.id shouldBe "en.solo"
            info.name shouldBe "Solo Aidoku"
            info.version shouldBe 1
            info.isNsfw.shouldBeFalse()

            var callbackCalls = 0
            val mockBridge = object : uniffi.msync_uniffi.AidokuHttpBridge {
                override fun execute(requestJson: String): String {
                    callbackCalls++
                    val bodyB64 = java.util.Base64.getEncoder().encodeToString(
                        "<html><body><h1 class=\"ok\">Hello Aidoku</h1></body></html>".toByteArray(Charsets.UTF_8),
                    )
                    return """{"ok":true,"data":{"status":200,"finalUrl":"https://reader.example.org/search",""" +
                        """"headers":{"content-type":"text/html"},"bodyBase64":"$bodyB64"}}"""
                }
            }

            val page = RustCoreBridge.aidokuSearch(
                aixBase64 = aixB64,
                query = "solo",
                page = 1,
                allowNsfw = false,
                http = mockBridge,
            )
            callbackCalls shouldBe 1
            page.hasNextPage.shouldBeTrue()
            page.items shouldHaveSize 1
            page.items.first().title shouldBe "Solo Aidoku"
            page.items.first().canonicalTags shouldContainExactly listOf("fantasy", "action")

            val upd = RustCoreBridge.aidokuMangaUpdate(
                aixBase64 = aixB64,
                mangaKey = "solo-1",
                needsDetails = true,
                needsChapters = true,
                allowNsfw = false,
                http = mockBridge,
            )
            upd.manga.description shouldBe "Test synopsis"
            upd.chapters shouldHaveSize 1
            upd.chapters.first().chapterNumber shouldBe 12.5
            upd.chapters.first().scanlator shouldBe "IDScan"

            val pages = RustCoreBridge.aidokuPageList(
                aixBase64 = aixB64,
                mangaKey = "solo-1",
                chapterKey = "ch-12-5",
                allowNsfw = false,
                http = mockBridge,
            )
            pages.pages.pageUrls shouldContainExactly listOf("https://cdn.example.org/p1.webp")
        } else {
            shouldThrow<PortablePluginException.InvalidManifest> {
                RustCoreBridge.parseAidokuRepoIndex(
                    indexJson = repoJson,
                    indexUrl = "https://aidoku.example.org/repo/index.min.json",
                    allowNsfw = false,
                )
            }
            shouldThrow<PortablePluginException.InvalidManifest> {
                RustCoreBridge.inspectAidokuAix(aixB64)
            }
        }
    }

    private fun sampleAidokuAixBase64(): String {
        val wasmBytes = java.util.Base64.getDecoder().decode(
            "AGFzbQEAAAABGgVgAX8Bf2ADf39/AX9gAX8AYAAAYAJ/fwF/AlIGA25ldARpbml0AAADbmV0B3NldF91" +
                "cmwAAQNuZXQEc2VuZAAAA25ldARodG1sAAAEaHRtbAxzZWxlY3RfZmlyc3QAAQNzdGQHZGVzdHJveQAC" +
                "AwYFAwIBAQQFAwEAAgdbBgZtZW1vcnkCAAVzdGFydAAGC2ZyZWVfcmVzdWx0AAcVZ2V0X3NlYXJjaF9t" +
                "YW5nYV9saXN0AAgQZ2V0X21hbmdhX3VwZGF0ZQAJDWdldF9wYWdlX2xpc3QACgpgBQIACwIAC0wBA39B" +
                "ABAAIQMgA0GACEEhEAEaIAMQAkEARwRAQXYPCyADEAMhBCAEQbAJQQUQBCEFIAVBAEgEQEF7DwsgBRAF" +
                "IAQQBSADEAVBgBALBQBBgCALBQBBgDALC7ECBQBBgAgLIWh0dHBzOi8vcmVhZGVyLmV4YW1wbGUub3Jn" +
                "L3NlYXJjaABBsAkLBWgxLm9rAEGAEAtlZQAAAGUAAAABBnNvbG8tMQtTb2xvIEFpZG9rdQEiaHR0cHM6" +
                "Ly9jZG4uZXhhbXBsZS5vcmcvY292ZXIud2VicAABAQdDaHVnb25nAAABAgdGYW50YXN5BkFjdGlvbgAA" +
                "AAAAAAEAQYAgC1lZAAAAWQAAAAZzb2xvLTELU29sbyBBaWRva3UAAAABDVRlc3Qgc3lub3BzaXMAAAEA" +
                "AAAAAQEHY2gtMTItNQEFRXh0cmEBAABIQQAAAQEGSURTY2FuAAAAAABBgDALLi4AAAAuAAAAAQAfaHR0" +
                "cHM6Ly9jZG4uZXhhbXBsZS5vcmcvcDEud2VicAAAAAA=",
        )
        val sourceJson = """{"info":{"id":"en.solo","name":"Solo Aidoku","version":1,""" +
            """"url":"https://reader.example.org","contentRating":0,"languages":["en"]}}"""
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("Payload/source.json"))
            zos.write(sourceJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("Payload/main.wasm"))
            zos.write(wasmBytes)
            zos.closeEntry()
        }
        return java.util.Base64.getEncoder().encodeToString(baos.toByteArray())
    }

    private fun sampleWasmGraphqlBundle(): PluginBundle.WasmSandbox {
        // Real compiled zero-import wasmi module from msync-plugin-repo-template/plugins/example-wasm-graphql.msync-src.json
        val wasmB64 = "AGFzbQEAAAABDAJgAX8Bf2ACf38BfgMEAwABAQUDAQABB0UEBm1lbW9yeQIAC21zeW5jX2FsbG9jAAAT" +
            "bXN5bmNfYnVpbGRfcmVxdWVzdAABFG1zeW5jX3BhcnNlX3Jlc3BvbnNlAAIKHgMGAEGAgAELCgBCmYGAgICAAQs" +
            "KAEKLgoCAgIAECwuzAwIAQYAIC5kBeyJtZXRob2QiOiJQT1NUIiwidXJsIjoiaHR0cHM6Ly9hcGkuZXhhbXBsZS" +
            "5vcmcvZ3JhcGhxbCIsImhlYWRlcnMiOnsiY29udGVudC10eXBlIjoiYXBwbGljYXRpb24vanNvbiJ9LCJib2R5Ij" +
            "oie1wicXVlcnlcIjpcInsgY2F0YWxvZyB7IGlkIHRpdGxlIH0gfVwifSJ9AEGAIAuLAnsia2luZCI6InNlYXJja" +
            "CIsInBhZ2UiOnsiaGFzTmV4dFBhZ2UiOmZhbHNlLCJpdGVtcyI6W3siaWQiOiJkZW1vLTEiLCJ1cmwiOiJodHRw" +
            "czovL2FwaS5leGFtcGxlLm9yZy9zZXJpZXMvZGVtby0xIiwidGl0bGUiOiJFeGFtcGxlIFdBU00gU2VyaWVzIiw" +
            "iYXV0aG9yIjoiVGVtcGxhdGUgQXV0aG9yIiwidGh1bWJuYWlsVXJsIjoiaHR0cHM6Ly9jZG4uZXhhbXBsZS5vcm" +
            "cvY292ZXIud2VicCIsImNhbm9uaWNhbFRhZ3MiOlsiRmFudGFzeSIsIkFkdmVudHVyZSJdfV19fQ=="
        return PluginBundle.WasmSandbox(
            manifest = SourcePluginManifest(
                pluginId = "example-wasm-graphql",
                name = "Example WASM GraphQL",
                lang = "en",
                version = "1.0.0",
                isNsfw = false,
                allowedHosts = listOf("api.example.org", "cdn.example.org"),
            ),
            wasmBase64 = wasmB64,
            maxFuel = 5_000_000L,
            maxMemoryPages = 64,
        )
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

    @Test
    fun `MangaThemesia template extracts ts_reader JSON pages and uses popularUrlTemplate`() {
        val bundle = PluginBundle.DeclarativeHtml(
            manifest = SourcePluginManifest(
                pluginId = "id.themesia.demo",
                name = "Themesia Demo",
                lang = "id",
                version = "1.0.0",
                allowedHosts = listOf("themesia.example"),
            ),
            baseUrl = "https://themesia.example",
            popularUrlTemplate = "https://themesia.example/komik/?order=popular&page={page}",
            searchUrlTemplate = "https://themesia.example/?s={query}&paged={page}",
            search = HtmlSearchSelectors(item = ".bsx", title = ".tt", url = "a"),
            chapters = HtmlChapterSelectors(item = "#chapterlist li", name = ".chapternum", url = "a"),
            pages = HtmlPageSelectors(image = "#readerarea img", scriptJsonExtractor = "ts_reader"),
        )

        val popReq = PortablePluginParser.buildSearchRequest(bundle, "", 2)
        assertEquals("https://themesia.example/komik/?order=popular&page=2", popReq.url)
        assertEquals("https://themesia.example/", popReq.headers["Referer"])

        val html = """
            <div id="readerarea"></div>
            <script>
            ts_reader.run({"sources":[{"source":"Default","images":["https://cdn.themesia.example/1.webp","https://cdn.themesia.example/2.webp"]}]});
            </script>
        """.trimIndent()
        val pages = PortablePluginParser.parsePagesResponse(bundle, "ch-1", html)
        assertEquals(
            listOf("https://cdn.themesia.example/1.webp", "https://cdn.themesia.example/2.webp"),
            pages.pageUrls,
        )
    }

    @Test
    fun `Madara template builds POST ajax chapters request with X-Requested-With and Referer`() {
        val bundle = PluginBundle.DeclarativeHtml(
            manifest = SourcePluginManifest(
                pluginId = "en.madara.demo",
                name = "Madara Demo",
                lang = "en",
                version = "1.0.0",
                allowedHosts = listOf("madara.example"),
            ),
            baseUrl = "https://madara.example",
            searchUrlTemplate = "https://madara.example/page/{page}/?s={query}&post_type=wp-manga",
            chaptersMethod = "POST",
            chaptersSuffix = "ajax/chapters/",
            search = HtmlSearchSelectors(item = ".page-item-detail", title = ".post-title a", url = ".post-title a"),
            chapters = HtmlChapterSelectors(item = "li.wp-manga-chapter", name = "a", url = "a"),
            pages = HtmlPageSelectors(image = ".reading-content img"),
        )

        val chReq = PortablePluginParser.buildChaptersRequest(bundle, "https://madara.example/manga/solo/")
        assertEquals("POST", chReq.method)
        assertEquals("https://madara.example/manga/solo/ajax/chapters/", chReq.url)
        assertEquals("XMLHttpRequest", chReq.headers["X-Requested-With"])
        assertEquals("https://madara.example/manga/solo/", chReq.headers["Referer"])
    }

    @Test
    fun `HeanCMS JSON template parses search, nested seasons chapters, and chapter_data images`() {
        val bundle = PluginBundle.DeclarativeJson(
            manifest = SourcePluginManifest(
                pluginId = "en.hean.demo",
                name = "Hean Demo",
                lang = "en",
                version = "1.0.0",
                allowedHosts = listOf("hean.example"),
            ),
            baseUrl = "https://hean.example",
            responseFormat = "heancms",
            popularUrlTemplate = "https://api.hean.example/query?page={page}&orderBy=total_views",
            searchUrlTemplate = "https://api.hean.example/query?query_string={query}&page={page}",
            chaptersUrlTemplate = "https://api.hean.example/series/{mangaId}",
            pagesUrlTemplate = "https://api.hean.example/chapter/{chapterId}",
        )

        val searchBody = """
            {"meta":{"current_page":1,"last_page":2},
             "data":[{"series_slug":"nano","title":"Nano","thumbnail":"https://cdn.hean.example/c.jpg"}]}
        """.trimIndent()
        val search = PortablePluginParser.parseSearchResponse(bundle, searchBody)
        assertTrue(search.hasNextPage)
        assertEquals(1, search.items.size)
        assertEquals("nano", search.items[0].id)

        val chBody = """
            {"series_slug":"nano","seasons":[{"chapters":[{"chapter_slug":"ch-10","chapter_name":"Chapter 10"}]}]}
        """.trimIndent()
        val chapters = PortablePluginParser.parseChaptersResponse(bundle, chBody)
        assertEquals(1, chapters.size)
        assertEquals("nano/ch-10", chapters[0].id)
        assertEquals(10.0, chapters[0].chapterNumber)

        val pgReq = PortablePluginParser.buildPagesRequest(bundle, chapters[0].id)
        assertEquals("https://api.hean.example/chapter/nano/ch-10", pgReq.url)

        val pgBody = """
            {"chapter":{"chapter_slug":"ch-10",
             "chapter_data":{"images":["https://cdn.hean.example/1.webp","https://cdn.hean.example/2.webp"]}}}
        """.trimIndent()
        val pages = PortablePluginParser.parsePagesResponse(bundle, chapters[0].id, pgBody)
        assertEquals(2, pages.pageUrls.size)
    }

    @Test
    fun `applyMirrorBaseUrl rewrites templates, whitelists mirror host, and blocks SSRF mirrors`() {
        val original = PluginBundle.DeclarativeHtml(
            manifest = SourcePluginManifest(
                pluginId = "id.mirror.demo",
                name = "Mirror Demo",
                lang = "id",
                version = "1.0.0",
                allowedHosts = listOf("old-site.example"),
            ),
            baseUrl = "https://old-site.example",
            popularUrlTemplate = "https://old-site.example/manga/?order=popular&page={page}",
            latestUrlTemplate = "https://old-site.example/manga/?order=update&page={page}",
            searchUrlTemplate = "https://old-site.example/?s={query}&paged={page}",
            search = HtmlSearchSelectors(item = ".bsx", title = ".tt", url = "a"),
            chapters = HtmlChapterSelectors(item = "li", name = "a", url = "a"),
            pages = HtmlPageSelectors(image = "img"),
            headers = mapOf("Referer" to "https://old-site.example/"),
        )

        val mirrored = PortablePluginParser.applyMirrorBaseUrl(original, "https://new-mirror.example/")
            as PluginBundle.DeclarativeHtml
        assertEquals("https://new-mirror.example", mirrored.baseUrl)
        assertEquals("https://new-mirror.example/manga/?order=update&page={page}", mirrored.latestUrlTemplate)
        assertTrue("new-mirror.example" in mirrored.manifest.allowedHosts)

        val latestReq = PortablePluginParser.buildLatestRequest(mirrored, 3)
        assertEquals("https://new-mirror.example/manga/?order=update&page=3", latestReq.url)
        assertEquals("https://new-mirror.example/", latestReq.headers["Referer"])

        shouldThrow<PortablePluginException.PrivateIpBlocked> {
            PortablePluginParser.applyMirrorBaseUrl(original, "https://127.0.0.1")
        }
        val savedMangaChReq = PortablePluginParser.buildChaptersRequest(
            bundle = mirrored,
            mangaIdOrUrl = "https://old-site.example/manga/solo/",
            originalBaseUrl = original.baseUrl,
        )
        assertEquals("https://new-mirror.example/manga/solo/", savedMangaChReq.url)

        val filteredReq = PortablePluginParser.buildSearchRequest(
            bundle = mirrored.copy(
                searchUrlTemplate = "https://new-mirror.example/?s={query}&status={status}&page={page}",
            ),
            query = "",
            page = 1,
            filters = PortableSearchFilters(status = "ongoing"),
        )
        assertEquals("https://new-mirror.example/?s=&status=ongoing&page=1", filteredReq.url)

        assertTrue(PortablePluginParser.isLockedChapter("Chapter 55 🔒 Premium", null))
        assertTrue(PortablePluginParser.isLockedChapter("Chapter 56 [Locked]", null))
        assertEquals(false, PortablePluginParser.isLockedChapter("Chapter 10 - Locked in a Dungeon", "ScanGroup"))
        assertEquals(false, PortablePluginParser.isLockedChapter("Chapter 55", "ScanGroup"))
    }

    @Test
    fun `PortableTileDescrambler parses grid and vstrips specs and computes exact copy rectangles`() {
        val gridUrl = "https://cdn.example.org/p1.jpg#msync-tile=grid:2x2:3,1,0,2"
        val gridSpec = PortableTileDescrambler.parseFragment(gridUrl) as TileDescrambleSpec.Grid
        assertEquals(2, gridSpec.cols)
        assertEquals(2, gridSpec.rows)
        assertEquals("https://cdn.example.org/p1.jpg", PortableTileDescrambler.stripTileFragment(gridUrl))

        val gridOps = PortableTileDescrambler.computeCopyOps(200, 400, gridSpec)
        assertEquals(4, gridOps.size)
        // dst 0 (top-left) gets src 3 (bottom-right)
        assertEquals(TileCopyOp(100, 200, 200, 400, 0, 0, 100, 200), gridOps[0])

        // Uneven grid dimensions keep uniform tile sizes and preserve edge remainders untouched
        val unevenOps = PortableTileDescrambler.computeCopyOps(201, 401, gridSpec)
        assertEquals(6, unevenOps.size)
        assertEquals(TileCopyOp(100, 200, 200, 400, 0, 0, 100, 200), unevenOps[0])

        val stripUrl = "https://cdn.example.org/p2.jpg#msync-tile=vstrips:100:1,0"
        val stripSpec = PortableTileDescrambler.parseFragment(stripUrl) as TileDescrambleSpec.VerticalStrips
        val stripOps = PortableTileDescrambler.computeCopyOps(300, 250, stripSpec)
        assertEquals(3, stripOps.size)
        assertEquals(TileCopyOp(0, 100, 300, 200, 0, 0, 300, 100), stripOps[0])
        // Trailing remainder strip preserved in place
        assertEquals(TileCopyOp(0, 200, 300, 250, 0, 200, 300, 250), stripOps[2])

        // Reject invalid/duplicate permutations, non-numeric tokens, and overflowing dimensions
        assertEquals(
            null,
            PortableTileDescrambler.parseFragment("https://cdn.example.org/x.jpg#msync-tile=grid:2x2:0,0,1,2"),
        )
        assertEquals(
            null,
            PortableTileDescrambler.parseFragment("https://cdn.example.org/x.jpg#msync-tile=grid:2x2:0,bad,1,2"),
        )
        assertEquals(
            null,
            PortableTileDescrambler.parseFragment("https://cdn.example.org/x.jpg#msync-tile=grid:65536x65536:0"),
        )
    }
}
