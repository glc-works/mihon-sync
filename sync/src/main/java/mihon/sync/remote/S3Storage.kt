package mihon.sync.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * S3-compatible backend (Cloudflare R2, Backblaze B2, MinIO, AWS S3) over OkHttp + [S3SigV4Signer].
 */
class S3Storage(
    private val httpClient: OkHttpClient,
    endpointUrl: String,
    private val bucket: String,
    private val region: String,
    prefix: String,
    private val accessKeyId: String,
    private val secretAccessKey: String,
    private val pathStyle: Boolean = true,
) : SyncRemoteStorage {

    private val baseEndpoint = endpointUrl.trimEnd('/')
    private val normalizedPrefix = prefix.trim('/')

    override suspend fun ensureDirectory(relativePath: String) {
        // Object stores have flat key namespaces; directories are virtual prefixes.
    }

    override suspend fun listDirectories(relativePath: String): List<String> = withContext(Dispatchers.IO) {
        val fullPrefix = buildKey(relativePath).let { if (it.isEmpty()) "" else "$it/" }
        val urlBuilder = bucketBaseUrl().newBuilder()
            .addQueryParameter("list-type", "2")
            .addQueryParameter("delimiter", "/")
            .apply {
                if (fullPrefix.isNotEmpty()) addQueryParameter("prefix", fullPrefix)
            }
        val unsigned = Request.Builder().url(urlBuilder.build()).get().build()
        val signed = S3SigV4Signer.sign(unsigned, ByteArray(0), accessKeyId, secretAccessKey, region)

        httpClient.newCall(signed).execute().use { response ->
            if (!response.isSuccessful) {
                throw SyncRemoteException("S3 ListObjectsV2 failed (${response.code})", response.code)
            }
            val xml = response.body.string()
            parseCommonPrefixes(xml, fullPrefix)
        }
    }

    override suspend fun getBytes(relativePath: String): ByteArray? = withContext(Dispatchers.IO) {
        val url = objectUrl(buildKey(relativePath))
        val unsigned = Request.Builder().url(url).get().build()
        val signed = S3SigV4Signer.sign(unsigned, ByteArray(0), accessKeyId, secretAccessKey, region)
        httpClient.newCall(signed).execute().use { response ->
            if (response.code == 404) return@withContext null
            if (!response.isSuccessful) {
                throw SyncRemoteException("S3 GET failed (${response.code}) for $relativePath", response.code)
            }
            response.body.bytes()
        }
    }

    override suspend fun putBytes(relativePath: String, bytes: ByteArray, contentType: String) =
        withContext(Dispatchers.IO) {
            val url = objectUrl(buildKey(relativePath))
            val unsigned = Request.Builder()
                .url(url)
                .put(bytes.toRequestBody(contentType.toMediaType()))
                .build()
            val signed = S3SigV4Signer.sign(unsigned, bytes, accessKeyId, secretAccessKey, region)
            httpClient.newCall(signed).execute().use { response ->
                if (!response.isSuccessful) {
                    throw SyncRemoteException("S3 PUT failed (${response.code}) for $relativePath", response.code)
                }
            }
        }

    override suspend fun delete(relativePath: String) = withContext(Dispatchers.IO) {
        val url = objectUrl(buildKey(relativePath))
        val unsigned = Request.Builder().url(url).delete().build()
        val signed = S3SigV4Signer.sign(unsigned, ByteArray(0), accessKeyId, secretAccessKey, region)
        httpClient.newCall(signed).execute().use { response ->
            if (response.code !in setOf(200, 204, 404)) {
                throw SyncRemoteException("S3 DELETE failed (${response.code}) for $relativePath", response.code)
            }
        }
    }

    override suspend fun testConnection(): Result<Unit> = runCatching {
        listDirectories("devices")
    }

    private fun buildKey(relativePath: String): String {
        val clean = relativePath.trim('/')
        return when {
            normalizedPrefix.isEmpty() -> clean
            clean.isEmpty() -> normalizedPrefix
            else -> "$normalizedPrefix/$clean"
        }
    }

    private fun bucketBaseUrl() = if (pathStyle) {
        baseEndpoint.toHttpUrl().newBuilder().addPathSegment(bucket).build()
    } else {
        val parsed = baseEndpoint.toHttpUrl()
        parsed.newBuilder().host("$bucket.${parsed.host}").build()
    }

    private fun objectUrl(key: String) = bucketBaseUrl().newBuilder().apply {
        key.split('/').filter { it.isNotEmpty() }.forEach { addPathSegment(it) }
    }.build()

    companion object {
        private val COMMON_PREFIX_REGEX = Regex(
            "<CommonPrefixes>\\s*<Prefix>(.*?)</Prefix>\\s*</CommonPrefixes>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )

        internal fun parseCommonPrefixes(xml: String, basePrefix: String): List<String> {
            return COMMON_PREFIX_REGEX.findAll(xml)
                .mapNotNull { match ->
                    val prefix = match.groupValues[1].trim()
                    val child = prefix.removePrefix(basePrefix).trimEnd('/')
                    child.takeIf { it.isNotEmpty() && '/' !in it }
                }
                .distinct()
                .toList()
        }
    }
}
