package com.violinassistant.omr.engine

import android.graphics.Bitmap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class ConnectedBox(
    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int,
    val area: Int
) {
    val width: Int get() = maxX - minX + 1
    val height: Int get() = maxY - minY + 1
    val centerX: Double get() = (minX + maxX + 1) * 0.5
    val centerY: Double get() = (minY + maxY + 1) * 0.5
    val solidity: Double get() = area.toDouble() / (width * height).coerceAtLeast(1)
}

internal object BinaryImageUtils {

    fun scaleMaxDimension(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width.coerceAtLeast(1)
        val h = src.height.coerceAtLeast(1)
        val longest = max(w, h)
        if (longest <= maxDim) return src
        val ratio = maxDim.toFloat() / longest.toFloat()
        val nw = (w * ratio).roundToInt().coerceAtLeast(64)
        val nh = (h * ratio).roundToInt().coerceAtLeast(64)
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    fun bitmapToGray(bmp: Bitmap): IntArray {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val gray = IntArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = (r * 77 + g * 150 + b * 29) ushr 8
        }
        return gray
    }

    /**
     * Fast integral-image adaptive thresholding (1 = dark foreground ink, 0 = paper background).
     * Handles shadows, camera gradients, and warm paper cleanly in O(W*H).
     */
    fun adaptiveBinarize(gray: IntArray, w: Int, h: Int, windowRadius: Int = 22, biasRatio: Double = 0.86): ByteArray {
        val iw = w + 1
        val integral = LongArray(iw * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0L
            val srcOff = y * w
            val curOff = (y + 1) * iw
            val prevOff = y * iw
            for (x in 0 until w) {
                rowSum += gray[srcOff + x]
                integral[curOff + x + 1] = integral[prevOff + x + 1] + rowSum
            }
        }
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val y1 = max(0, y - windowRadius)
            val y2 = min(h - 1, y + windowRadius)
            val rowOff = y * w
            val iY1 = y1 * iw
            val iY2 = (y2 + 1) * iw
            for (x in 0 until w) {
                val x1 = max(0, x - windowRadius)
                val x2 = min(w - 1, x + windowRadius)
                val area = (x2 - x1 + 1) * (y2 - y1 + 1)
                val sum = integral[iY2 + x2 + 1] - integral[iY1 + x2 + 1] - integral[iY2 + x1] + integral[iY1 + x1]
                val localMean = sum.toDouble() / area
                val g = gray[rowOff + x]
                // Ink must be noticeably darker than local mean and not near pure paper white
                if (g < localMean * biasRatio && g < 228) {
                    out[rowOff + x] = 1
                }
            }
        }
        return out
    }

    /**
     * Estimates global page tilt angle in [-6.0, +6.0] degrees by maximizing
     * horizontal projection variance of foreground ink on a downsampled grid.
     */
    fun estimateSkewAngleDeg(mask: ByteArray, w: Int, h: Int): Double {
        val step = max(2, max(w, h) / 420)
        val dw = (w / step).coerceAtLeast(32)
        val dh = (h / step).coerceAtLeast(32)
        val small = ByteArray(dw * dh)
        for (dy in 0 until dh) {
            val sy = (dy * step).coerceIn(0, h - 1) * w
            for (dx in 0 until dw) {
                if (mask[sy + (dx * step).coerceIn(0, w - 1)].toInt() != 0) {
                    small[dy * dw + dx] = 1
                }
            }
        }

        val cx = dw * 0.5
        val cy = dh * 0.5
        val proj = IntArray(dh)
        var bestAngle = 0.0
        var bestScore = -1.0

        var deg = -5.5
        while (deg <= 5.5 + 1e-6) {
            proj.fill(0)
            val rad = deg * PI / 180.0
            val tanA = kotlin.math.tan(rad)
            for (dy in 0 until dh) {
                val rowOff = dy * dw
                val yRel = dy - cy
                for (dx in 0 until dw) {
                    if (small[rowOff + dx].toInt() != 0) {
                        val py = (yRel - (dx - cx) * tanA + cy).roundToInt()
                        if (py in 0 until dh) proj[py]++
                    }
                }
            }
            var score = 0.0
            for (v in proj) score += v.toDouble() * v.toDouble()
            if (score > bestScore) {
                bestScore = score
                bestAngle = deg
            }
            deg += 0.25
        }
        return if (kotlin.math.abs(bestAngle) < 0.35) 0.0 else bestAngle
    }

    fun rotateBinary(src: ByteArray, w: Int, h: Int, angleDeg: Double): ByteArray {
        if (kotlin.math.abs(angleDeg) < 0.2) return src.copyOf()
        val rad = angleDeg * PI / 180.0
        val cosA = cos(rad)
        val sinA = sin(rad)
        val cx = w * 0.5
        val cy = h * 0.5
        val dst = ByteArray(w * h)
        for (y in 0 until h) {
            val dy = y - cy
            val rowOff = y * w
            for (x in 0 until w) {
                val dx = x - cx
                val sx = (dx * cosA - dy * sinA + cx).roundToInt()
                val sy = (dx * sinA + dy * cosA + cy).roundToInt()
                if (sx in 0 until w && sy in 0 until h) {
                    dst[rowOff + x] = src[sy * w + sx]
                }
            }
        }
        return dst
    }

    fun extractConnectedComponents(
        mask: ByteArray,
        w: Int,
        h: Int,
        yStart: Int = 0,
        yEnd: Int = h,
        minArea: Int = 6
    ): List<ConnectedBox> {
        val top = yStart.coerceIn(0, h)
        val bot = yEnd.coerceIn(top, h)
        val sliceH = bot - top
        if (sliceH <= 0 || w <= 0) return emptyList()

        val visited = BooleanArray(w * sliceH)
        val queue = IntArray(min(w * sliceH, 262144))
        val out = mutableListOf<ConnectedBox>()

        for (ly in 0 until sliceH) {
            val gy = top + ly
            for (x in 0 until w) {
                val vIdx = ly * w + x
                if (visited[vIdx] || mask[gy * w + x].toInt() == 0) continue

                visited[vIdx] = true
                var head = 0
                var tail = 0
                queue[tail++] = vIdx
                var minX = x; var maxX = x; var minY = gy; var maxY = gy
                var area = 0

                while (head < tail) {
                    val cur = queue[head++]
                    val cyL = cur / w
                    val cx = cur - cyL * w
                    val cgy = top + cyL
                    area++
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cgy < minY) minY = cgy
                    if (cgy > maxY) maxY = cgy

                    for (ny in max(0, cyL - 1)..min(sliceH - 1, cyL + 1)) {
                        val ngy = top + ny
                        val rowV = ny * w
                        val rowM = ngy * w
                        for (nx in max(0, cx - 1)..min(w - 1, cx + 1)) {
                            val nIdx = rowV + nx
                            if (!visited[nIdx] && mask[rowM + nx].toInt() != 0) {
                                visited[nIdx] = true
                                if (tail < queue.size) queue[tail++] = nIdx
                            }
                        }
                    }
                }
                if (area >= minArea) {
                    out.add(ConnectedBox(minX, minY, maxX, maxY, area))
                }
            }
        }
        return out
    }
}
