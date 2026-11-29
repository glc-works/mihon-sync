package mihon.sync.remote

import okhttp3.Request
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Pure Kotlin AWS Signature Version 4 signer for S3-compatible object storage (Cloudflare R2, Backblaze B2,
 * MinIO, AWS S3) without pulling in the multi-megabyte AWS SDK.
 */
object S3SigV4Signer {

    private val AMZ_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.US)
        .withZone(ZoneOffset.UTC)
    private val DATE_STAMP_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US)
        .withZone(ZoneOffset.UTC)

    fun sign(
        request: Request,
        payloadBytes: ByteArray,
        accessKeyId: String,
        secretAccessKey: String,
        region: String,
        service: String = "s3",
        now: Instant = Instant.now(),
    ): Request {
        val amzDate = AMZ_DATE_FORMAT.format(now)
        val dateStamp = DATE_STAMP_FORMAT.format(now)
        val payloadHash = sha256Hex(payloadBytes)

        val url = request.url
        val hostHeader = buildString {
            append(url.host)
            val isDefaultPort = (url.scheme == "https" && url.port == 443) || (url.scheme == "http" && url.port == 80)
            if (!isDefaultPort) append(":${url.port}")
        }

        val canonicalHeadersMap = sortedMapOf<String, String>()
        canonicalHeadersMap["host"] = hostHeader
        canonicalHeadersMap["x-amz-content-sha256"] = payloadHash
        canonicalHeadersMap["x-amz-date"] = amzDate
        request.body?.contentType()?.toString()?.let { ct ->
            canonicalHeadersMap["content-type"] = ct
        }

        val canonicalHeaders = canonicalHeadersMap.entries.joinToString("") { (k, v) -> "$k:${v.trim()}\n" }
        val signedHeaders = canonicalHeadersMap.keys.joinToString(";")

        val canonicalUri = url.encodedPath.ifEmpty { "/" }
        val canonicalQueryString = (0 until url.querySize)
            .map { i -> awsEncode(url.queryParameterName(i)) to awsEncode(url.queryParameterValue(i).orEmpty()) }
            .sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
            .joinToString("&") { (k, v) -> "$k=$v" }

        val canonicalRequest = buildString {
            append(request.method).append('\n')
            append(canonicalUri).append('\n')
            append(canonicalQueryString).append('\n')
            append(canonicalHeaders).append('\n')
            append(signedHeaders).append('\n')
            append(payloadHash)
        }

        val credentialScope = "$dateStamp/$region/$service/aws4_request"
        val stringToSign = buildString {
            append("AWS4-HMAC-SHA256\n")
            append(amzDate).append('\n')
            append(credentialScope).append('\n')
            append(sha256Hex(canonicalRequest.toByteArray(Charsets.UTF_8)))
        }

        val signingKey = deriveSigningKey(secretAccessKey, dateStamp, region, service)
        val signature = hmacSha256(signingKey, stringToSign.toByteArray(Charsets.UTF_8)).toHex()

        val authorization = buildString {
            append("AWS4-HMAC-SHA256 ")
            append("Credential=$accessKeyId/$credentialScope, ")
            append("SignedHeaders=$signedHeaders, ")
            append("Signature=$signature")
        }

        return request.newBuilder()
            .header("Host", hostHeader)
            .header("x-amz-date", amzDate)
            .header("x-amz-content-sha256", payloadHash)
            .header("Authorization", authorization)
            .build()
    }

    private fun deriveSigningKey(secretKey: String, dateStamp: String, region: String, service: String): ByteArray {
        val kDate = hmacSha256("AWS4$secretKey".toByteArray(Charsets.UTF_8), dateStamp.toByteArray(Charsets.UTF_8))
        val kRegion = hmacSha256(kDate, region.toByteArray(Charsets.UTF_8))
        val kService = hmacSha256(kRegion, service.toByteArray(Charsets.UTF_8))
        return hmacSha256(kService, "aws4_request".toByteArray(Charsets.UTF_8))
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun sha256Hex(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun awsEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8")
            .replace("+", "%20")
            .replace("*", "%2A")
            .replace("%7E", "~")
}
