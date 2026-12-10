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

    fun parseFragment(rawUrl: String): TileDescrambleSpec? {
        val hashIdx = rawUrl.indexOf('#')
        if (hashIdx < 0) return null
        val fragment = rawUrl.substring(hashIdx + 1)
        if (!fragment.startsWith(FRAGMENT_PREFIX)) return null
        val body = fragment.removePrefix(FRAGMENT_PREFIX)
        val parts = body.split(':')
        if (parts.size != 3) return null

        val mode = parts[0].lowercase()
        val order = parts[2].split(',').mapNotNull { it.trim().toIntOrNull() }
        if (order.isEmpty() || order.size > MAX_TILES) return null

        return when (mode) {
            "grid" -> {
                val dims = parts[1].lowercase().split('x')
                if (dims.size != 2) return null
                val cols = dims[0].toIntOrNull() ?: return null
                val rows = dims[1].toIntOrNull() ?: return null
                val expected = cols * rows
                if (cols <= 0 || rows <= 0 || expected != order.size) return null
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
                spec.order.mapIndexed { dstIdx, srcIdx ->
                    val srcCol = srcIdx % spec.cols
                    val srcRow = srcIdx / spec.cols
                    val dstCol = dstIdx % spec.cols
                    val dstRow = dstIdx / spec.cols
                    TileCopyOp(
                        srcLeft = srcCol * tileW,
                        srcTop = srcRow * tileH,
                        srcRight = if (srcCol == spec.cols - 1) width else (srcCol + 1) * tileW,
                        srcBottom = if (srcRow == spec.rows - 1) height else (srcRow + 1) * tileH,
                        dstLeft = dstCol * tileW,
                        dstTop = dstRow * tileH,
                        dstRight = if (dstCol == spec.cols - 1) width else (dstCol + 1) * tileW,
                        dstBottom = if (dstRow == spec.rows - 1) height else (dstRow + 1) * tileH,
                    )
                }
            }
            is TileDescrambleSpec.VerticalStrips -> {
                val ops = mutableListOf<TileCopyOp>()
                val stripCount = spec.order.size
                val h = spec.stripHeight
                spec.order.forEachIndexed { dstIdx, srcIdx ->
                    val srcTop = srcIdx * h
                    val dstTop = dstIdx * h
                    val sliceH = minOf(h, height - srcTop, height - dstTop)
                    if (sliceH > 0) {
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
                }
                val coveredHeight = stripCount * h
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
                outBitmap.compress(Bitmap.CompressFormat.JPEG, 92, baos)
                baos.toByteArray()
            } finally {
                outBitmap.recycle()
            }
        } finally {
            srcBitmap.recycle()
        }
    }

    class TileDescrambleInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            val rawUrl = req.url.toString()
            val spec = parseFragment(rawUrl) ?: return chain.proceed(req)

            val cleanUrl = stripTileFragment(rawUrl)
            val cleanReq = req.newBuilder().url(cleanUrl).build()
            val response = chain.proceed(cleanReq)
            if (!response.isSuccessful) return response

            val rawBytes = response.body.bytes()
            val descrambled = descrambleBytes(rawBytes, spec) ?: rawBytes
            return response.newBuilder()
                .body(descrambled.toResponseBody("image/jpeg".toMediaType()))
                .build()
        }
    }
}
