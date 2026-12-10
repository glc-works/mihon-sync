package mihon.feature.portable

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.ByteArrayOutputStream

/**
 * Generic tile-descrambling specification encoded in a page URL fragment by Tier-3 WASM plugins:
 * - Grid permutation: `#msync-tile=grid:<cols>x<rows>:<srcIndex0>,<srcIndex1>,...`
 * - Vertical strips:  `#msync-tile=vstrips:<stripHeight>:<srcIndex0>,<srcIndex1>,...`
 */
sealed interface TileDescrambleSpec {
    data class Grid(
        val cols: Int,
        val rows: Int,
        val order: List<Int>,
    ) : TileDescrambleSpec

    data class VerticalStrips(
        val stripHeight: Int,
        val order: List<Int>,
    ) : TileDescrambleSpec
}

data class TileCopyOp(
    val srcLeft: Int,
    val srcTop: Int,
    val srcRight: Int,
    val srcBottom: Int,
    val dstLeft: Int,
    val dstTop: Int,
    val dstRight: Int,
    val dstBottom: Int,
)

object PortableTileDescrambler {

    private const val FRAGMENT_PREFIX = "msync-tile="
    private const val MAX_TILES = 256
    private const val MAX_ENCODED_BYTES = 25 * 1024 * 1024 // 25 MiB
    private const val MAX_DIMENSION = 16_384
    private const val MAX_PIXELS = 40_000_000L

    fun parseFragment(rawUrl: String): TileDescrambleSpec? {
        val hashIdx = rawUrl.indexOf('#')
        if (hashIdx < 0) return null
        val fragment = rawUrl.substring(hashIdx + 1)
        if (!fragment.startsWith(FRAGMENT_PREFIX)) return null
        val body = fragment.removePrefix(FRAGMENT_PREFIX)
        val parts = body.split(':')
        if (parts.size != 3) return null

        val mode = parts[0].lowercase()
        val rawTokens = parts[2].split(',')
        if (rawTokens.isEmpty() || rawTokens.size > MAX_TILES) return null
        val order = ArrayList<Int>(rawTokens.size)
        for (token in rawTokens) {
            val parsed = token.trim().toIntOrNull() ?: return null
            order.add(parsed)
        }

        return when (mode) {
            "grid" -> {
                val dims = parts[1].lowercase().split('x')
                if (dims.size != 2) return null
                val cols = dims[0].toIntOrNull() ?: return null
                val rows = dims[1].toIntOrNull() ?: return null
                if (cols <= 0 || rows <= 0 || cols > MAX_TILES || rows > MAX_TILES) return null
                val expectedLong = cols.toLong() * rows.toLong()
                if (expectedLong > MAX_TILES || expectedLong != order.size.toLong()) return null
                val expected = expectedLong.toInt()
                if (order.any { it < 0 || it >= expected } || order.distinct().size != expected) return null
                TileDescrambleSpec.Grid(cols = cols, rows = rows, order = order)
            }
            "vstrips" -> {
                val stripHeight = parts[1].toIntOrNull() ?: return null
                if (stripHeight <= 0) return null
                if (order.any { it < 0 || it >= order.size } || order.distinct().size != order.size) return null
                TileDescrambleSpec.VerticalStrips(stripHeight = stripHeight, order = order)
            }
            else -> null
        }
    }

    fun stripTileFragment(rawUrl: String): String {
        val hashIdx = rawUrl.indexOf('#')
        if (hashIdx < 0) return rawUrl
        val fragment = rawUrl.substring(hashIdx + 1)
        return if (fragment.startsWith(FRAGMENT_PREFIX)) rawUrl.substring(0, hashIdx) else rawUrl
    }

    fun computeCopyOps(width: Int, height: Int, spec: TileDescrambleSpec): List<TileCopyOp> {
        if (width <= 0 || height <= 0) return emptyList()
        return when (spec) {
            is TileDescrambleSpec.Grid -> {
                val tileW = width / spec.cols
                val tileH = height / spec.rows
                if (tileW <= 0 || tileH <= 0) return emptyList()
                val coveredW = tileW * spec.cols
                val coveredH = tileH * spec.rows
                val ops = ArrayList<TileCopyOp>(spec.order.size + 2)
                spec.order.forEachIndexed { dstIdx, srcIdx ->
                    val srcCol = srcIdx % spec.cols
                    val srcRow = srcIdx / spec.cols
                    val dstCol = dstIdx % spec.cols
                    val dstRow = dstIdx / spec.cols
                    val srcLeft = srcCol * tileW
                    val srcTop = srcRow * tileH
                    val dstLeft = dstCol * tileW
                    val dstTop = dstRow * tileH
                    ops.add(
                        TileCopyOp(
                            srcLeft = srcLeft,
                            srcTop = srcTop,
                            srcRight = srcLeft + tileW,
                            srcBottom = srcTop + tileH,
                            dstLeft = dstLeft,
                            dstTop = dstTop,
                            dstRight = dstLeft + tileW,
                            dstBottom = dstTop + tileH,
                        ),
                    )
                }
                if (coveredW < width) {
                    ops.add(
                        TileCopyOp(
                            srcLeft = coveredW,
                            srcTop = 0,
                            srcRight = width,
                            srcBottom = height,
                            dstLeft = coveredW,
                            dstTop = 0,
                            dstRight = width,
                            dstBottom = height,
                        ),
                    )
                }
                if (coveredH < height) {
                    ops.add(
                        TileCopyOp(
                            srcLeft = 0,
                            srcTop = coveredH,
                            srcRight = coveredW,
                            srcBottom = height,
                            dstLeft = 0,
                            dstTop = coveredH,
                            dstRight = coveredW,
                            dstBottom = height,
                        ),
                    )
                }
                ops
            }
            is TileDescrambleSpec.VerticalStrips -> {
                val ops = mutableListOf<TileCopyOp>()
                val stripCount = spec.order.size.toLong()
                val h = spec.stripHeight.toLong()
                val coveredHeightLong = stripCount * h
                if (coveredHeightLong <= 0L || coveredHeightLong > height.toLong()) {
                    return emptyList()
                }
                spec.order.forEachIndexed { dstIdx, srcIdx ->
                    val srcTop = (srcIdx.toLong() * h).toInt()
                    val dstTop = (dstIdx.toLong() * h).toInt()
                    val sliceH = spec.stripHeight
                    ops.add(
                        TileCopyOp(
                            srcLeft = 0,
                            srcTop = srcTop,
                            srcRight = width,
                            srcBottom = srcTop + sliceH,
                            dstLeft = 0,
                            dstTop = dstTop,
                            dstRight = width,
                            dstBottom = dstTop + sliceH,
                        ),
                    )
                }
                val coveredHeight = coveredHeightLong.toInt()
                if (coveredHeight < height) {
                    ops.add(
                        TileCopyOp(
                            srcLeft = 0,
                            srcTop = coveredHeight,
                            srcRight = width,
                            srcBottom = height,
                            dstLeft = 0,
                            dstTop = coveredHeight,
                            dstRight = width,
                            dstBottom = height,
                        ),
                    )
                }
                ops
            }
        }
    }

    fun descrambleBytes(encodedImage: ByteArray, spec: TileDescrambleSpec): ByteArray? {
        if (encodedImage.isEmpty() || encodedImage.size > MAX_ENCODED_BYTES) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encodedImage, 0, encodedImage.size, bounds)
        val outW = bounds.outWidth
        val outH = bounds.outHeight
        if (outW <= 0 || outH <= 0 || outW > MAX_DIMENSION || outH > MAX_DIMENSION) return null
        if (outW.toLong() * outH.toLong() > MAX_PIXELS) return null

        val srcBitmap = BitmapFactory.decodeByteArray(encodedImage, 0, encodedImage.size) ?: return null
        return try {
            val width = srcBitmap.width
            val height = srcBitmap.height
            val ops = computeCopyOps(width, height, spec)
            if (ops.isEmpty()) return null

            val outBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(outBitmap)
                for (op in ops) {
                    canvas.drawBitmap(
                        srcBitmap,
                        Rect(op.srcLeft, op.srcTop, op.srcRight, op.srcBottom),
                        Rect(op.dstLeft, op.dstTop, op.dstRight, op.dstBottom),
                        null,
                    )
                }
                val baos = ByteArrayOutputStream()
                val ok = outBitmap.compress(Bitmap.CompressFormat.JPEG, 92, baos)
                if (!ok) null else baos.toByteArray()
            } finally {
                outBitmap.recycle()
            }
        } finally {
            srcBitmap.recycle()
        }
    }

    private fun readCappedBytes(response: Response): ByteArray? {
        val body = response.body
        val contentLength = body.contentLength()
        if (contentLength > MAX_ENCODED_BYTES) return null
        val source = body.source()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        source.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_ENCODED_BYTES) return null
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    class TileDescrambleInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            val rawUrl = req.url.toString()
            val spec = parseFragment(rawUrl) ?: return chain.proceed(req)

            val cleanUrl = stripTileFragment(rawUrl)
            // Tile descrambling requires the full image; never ask for partial byte ranges.
            val cleanReq = req.newBuilder()
                .url(cleanUrl)
                .removeHeader("Range")
                .build()
            val response = chain.proceed(cleanReq)
            if (!response.isSuccessful || response.code == 206) return response

            val originalMediaType = response.body.contentType()
            val rawBytes = readCappedBytes(response) ?: return response
            val descrambled = descrambleBytes(rawBytes, spec)
            return if (descrambled != null) {
                response.newBuilder()
                    .removeHeader("Content-Encoding")
                    .header("Content-Type", "image/jpeg")
                    .header("Content-Length", descrambled.size.toString())
                    .body(descrambled.toResponseBody("image/jpeg".toMediaType()))
                    .build()
            } else {
                response.newBuilder()
                    .header("Content-Length", rawBytes.size.toString())
                    .body(rawBytes.toResponseBody(originalMediaType))
                    .build()
            }
        }
    }
}
