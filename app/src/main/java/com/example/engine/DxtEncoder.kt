package com.example.engine

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin DXT1 (BC1) block compressor and mipmap chain generator for GTA SA mobile TXDs.
 */
object DxtEncoder {

    fun buildMipmapChain(source: Bitmap, maxDim: Int = 512): List<Bitmap> {
        val targetW = clampPowerOfTwo(source.width, maxDim)
        val targetH = clampPowerOfTwo(source.height, maxDim)
        val base = if (source.width == targetW && source.height == targetH) {
            source
        } else {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        }

        val mips = mutableListOf(base)
        var w = targetW
        var h = targetH
        while (w > 4 && h > 4) {
            w = max(4, w / 2)
            h = max(4, h / 2)
            mips.add(Bitmap.createScaledBitmap(mips.last(), w, h, true))
        }
        return mips
    }

    fun encodeBitmapToDxt1(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val blocksX = max(1, (w + 3) / 4)
        val blocksY = max(1, (h + 3) / 4)
        val out = ByteArray(blocksX * blocksY * 8)
        var outPos = 0

        val blockR = IntArray(16)
        val blockG = IntArray(16)
        val blockB = IntArray(16)

        for (by in 0 until blocksY) {
            for (bx in 0 until blocksX) {
                var minLum = Int.MAX_VALUE
                var maxLum = Int.MIN_VALUE
                var minIdx = 0
                var maxIdx = 0

                for (py in 0 until 4) {
                    val sy = min(h - 1, by * 4 + py)
                    for (px in 0 until 4) {
                        val sx = min(w - 1, bx * 4 + px)
                        val argb = pixels[sy * w + sx]
                        val r = Color.red(argb)
                        val g = Color.green(argb)
                        val b = Color.blue(argb)
                        val i = py * 4 + px
                        blockR[i] = r
                        blockG[i] = g
                        blockB[i] = b
                        val lum = r * 299 + g * 587 + b * 114
                        if (lum < minLum) {
                            minLum = lum
                            minIdx = i
                        }
                        if (lum > maxLum) {
                            maxLum = lum
                            maxIdx = i
                        }
                    }
                }

                var c0r = blockR[maxIdx]
                var c0g = blockG[maxIdx]
                var c0b = blockB[maxIdx]
                var c1r = blockR[minIdx]
                var c1g = blockG[minIdx]
                var c1b = blockB[minIdx]

                var c0 = toRgb565(c0r, c0g, c0b)
                var c1 = toRgb565(c1r, c1g, c1b)

                if (c0 < c1) {
                    val tmp = c0; c0 = c1; c1 = tmp
                    val tr = c0r; c0r = c1r; c1r = tr
                    val tg = c0g; c0g = c1g; c1g = tg
                    val tb = c0b; c0b = c1b; c1b = tb
                }

                val palR = intArrayOf(c0r, c1r, (2 * c0r + c1r) / 3, (c0r + 2 * c1r) / 3)
                val palG = intArrayOf(c0g, c1g, (2 * c0g + c1g) / 3, (c0g + 2 * c1g) / 3)
                val palB = intArrayOf(c0b, c1b, (2 * c0b + c1b) / 3, (c0b + 2 * c1b) / 3)

                var indices = 0
                for (i in 0 until 16) {
                    var bestIdx = 0
                    var bestDist = Int.MAX_VALUE
                    val limit = if (c0 == c1) 1 else 4
                    for (p in 0 until limit) {
                        val dr = blockR[i] - palR[p]
                        val dg = blockG[i] - palG[p]
                        val db = blockB[i] - palB[p]
                        val dist = dr * dr + dg * dg + db * db
                        if (dist < bestDist) {
                            bestDist = dist
                            bestIdx = p
                        }
                    }
                    indices = indices or (bestIdx shl (i * 2))
                }

                out[outPos++] = (c0 and 0xFF).toByte()
                out[outPos++] = ((c0 shr 8) and 0xFF).toByte()
                out[outPos++] = (c1 and 0xFF).toByte()
                out[outPos++] = ((c1 shr 8) and 0xFF).toByte()
                out[outPos++] = (indices and 0xFF).toByte()
                out[outPos++] = ((indices shr 8) and 0xFF).toByte()
                out[outPos++] = ((indices shr 16) and 0xFF).toByte()
                out[outPos++] = ((indices shr 24) and 0xFF).toByte()
            }
        }
        return out
    }

    fun encodeBitmapToBgra32(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = ByteArrayOutputStream(w * h * 4)
        for (argb in pixels) {
            out.write(Color.blue(argb))
            out.write(Color.green(argb))
            out.write(Color.red(argb))
            out.write(Color.alpha(argb))
        }
        return out.toByteArray()
    }

    private fun toRgb565(r: Int, g: Int, b: Int): Int {
        val r5 = (r * 31f / 255f).roundToInt().coerceIn(0, 31)
        val g6 = (g * 63f / 255f).roundToInt().coerceIn(0, 63)
        val b5 = (b * 31f / 255f).roundToInt().coerceIn(0, 31)
        return (r5 shl 11) or (g6 shl 5) or b5
    }

    private fun clampPowerOfTwo(value: Int, maxDim: Int): Int {
        var pot = 1
        while (pot * 2 <= value && pot * 2 <= maxDim) {
            pot *= 2
        }
        if (pot < value && pot * 2 <= maxDim) {
            pot *= 2
        }
        return pot.coerceIn(16, maxDim)
    }
}
