package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import com.example.data.model.PhotoAngleHint
import com.example.data.model.VehicleLengthScale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class CarPhotoBlueprint(
    val bodyColor: Int,
    val bodyHighlightColor: Int,
    val bodyShadowColor: Int,
    val windowTintColor: Int,
    val trimColor: Int,
    val rimColor: Int,
    val totalLengthMeters: Float,
    val halfWidthMeters: Float,
    val totalHeightMeters: Float,
    val topProfile: FloatArray,
    val botProfile: FloatArray,
    val waistProfile: FloatArray,
    val widthProfile: FloatArray,
    val cabinWidthRatio: Float,
    val rearAxleFrac: Float,
    val frontAxleFrac: Float,
    val wheelRadiusFrac: Float,
    val detectedAngleLabel: String
)

data class AnalyzedCarOutput(
    val blueprint: CarPhotoBlueprint,
    val textureAtlas: Bitmap
)

private data class ForegroundMask(
    val width: Int,
    val height: Int,
    val mask: BooleanArray,
    val minX: Int,
    val maxX: Int,
    val minY: Int,
    val maxY: Int,
    val colTopY: IntArray,
    val colBotY: IntArray
)

/**
 * Reconstructs a per-photo 3D vehicle blueprint directly from 1..3 user photos:
 * - Foreground silhouette segmentation (top/side/ground multi-border rejection + despeckle)
 * - Automatic facing direction & camera-angle estimation
 * - 24-station longitudinal top/waist/bottom profile extraction + wheel circle detection
 * - Optional Front & Rear photo cross-section width/cabin-taper carving
 * - 512x512 projective photo UV atlas baking (side projection + wheel patch + front/rear fascia)
 */
object PhotoCarAnalyzer {

    const val STATION_COUNT = 24

    fun analyzeAndBuildBlueprint(
        context: Context,
        primaryImageUri: Uri,
        frontImageUri: Uri? = null,
        rearImageUri: Uri? = null,
        angleHint: PhotoAngleHint = PhotoAngleHint.AUTO,
        lengthScale: VehicleLengthScale = VehicleLengthScale.AUTO
    ): AnalyzedCarOutput {
        val primary = decodeDownsampled(context, primaryImageUri, 320)
            ?: error("Unable to decode selected car photo.")

        val frontBmp = frontImageUri?.let { decodeDownsampled(context, it, 256) }
        val rearBmp = rearImageUri?.let { decodeDownsampled(context, it, 256) }

        val fg = extractForegroundMask(primary)
        val fgW = (fg.maxX - fg.minX + 1).coerceAtLeast(16)
        val fgH = (fg.maxY - fg.minY + 1).coerceAtLeast(16)
        val aspect = fgH.toFloat() / fgW.toFloat()

        // Decide facing direction & angle mode
        val frontIsRight = when (angleHint) {
            PhotoAngleHint.SIDE -> detectFrontIsRight(fg)
            else -> detectFrontIsRight(fg)
        }
        val effectiveAngle = when (angleHint) {
            PhotoAngleHint.AUTO -> when {
                aspect > 0.62f -> "3/4 Perspective Auto"
                else -> "Side Silhouette Auto"
            }
            PhotoAngleHint.SIDE -> "Side Silhouette"
            PhotoAngleHint.THREE_QUARTER -> "3/4 Perspective"
            PhotoAngleHint.FRONT_REAR -> "Symmetry Blend"
        }

        // Extract 24 longitudinal stations ordered from Rear (s=0) to Front (s=23)
        val rawTop = FloatArray(STATION_COUNT)
        val rawBot = FloatArray(STATION_COUNT)
        for (s in 0 until STATION_COUNT) {
            val u = s.toFloat() / (STATION_COUNT - 1).toFloat()
            val mappedU = if (frontIsRight) u else 1f - u
            val x = (fg.minX + mappedU * (fgW - 1)).roundToInt().coerceIn(fg.minX, fg.maxX)

            // Small horizontal window average around x for smoother edge
            var topSum = 0f
            var botSum = 0f
            var cnt = 0
            for (dx in -2..2) {
                val sx = (x + dx).coerceIn(fg.minX, fg.maxX)
                val t = fg.colTopY[sx]
                val b = fg.colBotY[sx]
                if (t <= b) {
                    val normTop = 1f - ((t - fg.minY).toFloat() / fgH.toFloat())
                    val normBot = 1f - ((b - fg.minY).toFloat() / fgH.toFloat())
                    topSum += normTop.coerceIn(0.10f, 1.0f)
                    botSum += normBot.coerceIn(0.0f, 0.42f)
                    cnt++
                }
            }
            if (cnt > 0) {
                rawTop[s] = topSum / cnt
                rawBot[s] = (botSum / cnt).coerceAtMost(rawTop[s] - 0.14f).coerceAtLeast(0f)
            } else {
                rawTop[s] = if (s > 0) rawTop[s - 1] else 0.55f
                rawBot[s] = if (s > 0) rawBot[s - 1] else 0.05f
            }
        }

        // Preserve crisp silhouette creases with mild 3-tap smoothing
        val topProfile = smoothProfile(rawTop, passes = 2)
        val botProfile = smoothProfile(rawBot, passes = 2)

        // Ensure front/rear ends don't drop to zero thickness
        for (s in 0 until STATION_COUNT) {
            topProfile[s] = topProfile[s].coerceIn(0.22f, 1.0f)
            botProfile[s] = botProfile[s].coerceIn(0.0f, (topProfile[s] - 0.18f).coerceAtLeast(0.02f))
        }

        // Estimate beltline (waist) & window tint from photo luminance/edge drop in cabin band
        val waistProfile = estimateWaistProfile(primary, fg, frontIsRight, topProfile, botProfile)

        // Detect wheel axle centers & radii from bottom rubber/wheel-well region
        val wheelMetrics = detectWheelPositions(primary, fg, frontIsRight, botProfile)

        // Extract paint, highlight, shadow & window tint colors from car interior
        val colors = sampleCarPalette(primary, fg, topProfile)

        // Extract cross-sectional width & cabin tumblehome from optional Front / Rear photo
        val frontFg = frontBmp?.let { extractForegroundMask(it) }
        val rearFg = rearBmp?.let { extractForegroundMask(it) }

        val cabinWidthRatio = estimateCabinWidthRatio(frontFg, rearFg, topProfile)
        val widthToHeight = estimateWidthToHeight(frontFg, rearFg, aspect)

        // Compute real-world GTA SA meters directly from silhouette aspect + user length mode
        val carHeightMeters = when {
            aspect > 0.56f && lengthScale == VehicleLengthScale.AUTO -> 1.66f
            aspect < 0.34f && lengthScale == VehicleLengthScale.AUTO -> 1.24f
            else -> (aspect * 3.85f).coerceIn(1.18f, 1.92f)
        }
        val totalLengthMeters = when (lengthScale) {
            VehicleLengthScale.AUTO -> (carHeightMeters / aspect.coerceIn(0.27f, 0.55f)).coerceIn(3.65f, 5.15f)
            else -> lengthScale.meters
        }
        val halfWidthMeters = (carHeightMeters * widthToHeight * 0.5f).coerceIn(0.86f, 1.14f)

        val widthProfile = FloatArray(STATION_COUNT) { s ->
            val u = s.toFloat() / (STATION_COUNT - 1).toFloat()
            when {
                u < 0.10f -> 0.84f + (u / 0.10f) * 0.12f
                u > 0.90f -> 0.82f + ((1f - u) / 0.10f) * 0.14f
                abs(u - wheelMetrics.rearAxleFrac) < 0.10f || abs(u - wheelMetrics.frontAxleFrac) < 0.10f -> 1.02f
                else -> 0.96f
            }
        }

        // Bake 512x512 projective photo UV texture atlas
        val atlas = bakeProjectiveAtlas(
            primary = primary,
            fg = fg,
            frontIsRight = frontIsRight,
            frontBmp = frontBmp,
            frontFg = frontFg,
            rearBmp = rearBmp,
            rearFg = rearFg,
            colors = colors,
            wheelMetrics = wheelMetrics
        )

        primary.recycle()
        frontBmp?.recycle()
        rearBmp?.recycle()

        return AnalyzedCarOutput(
            blueprint = CarPhotoBlueprint(
                bodyColor = colors.body,
                bodyHighlightColor = colors.highlight,
                bodyShadowColor = colors.shadow,
                windowTintColor = colors.windowTint,
                trimColor = Color.rgb(24, 27, 32),
                rimColor = Color.rgb(212, 218, 228),
                totalLengthMeters = totalLengthMeters,
                halfWidthMeters = halfWidthMeters,
                totalHeightMeters = carHeightMeters,
                topProfile = topProfile,
                botProfile = botProfile,
                waistProfile = waistProfile,
                widthProfile = widthProfile,
                cabinWidthRatio = cabinWidthRatio,
                rearAxleFrac = wheelMetrics.rearAxleFrac,
                frontAxleFrac = wheelMetrics.frontAxleFrac,
                wheelRadiusFrac = wheelMetrics.wheelRadiusFrac,
                detectedAngleLabel = "$effectiveAngle • ${if (frontIsRight) "Facing →" else "Facing ←"}"
            ),
            textureAtlas = atlas
        )
    }

    /**
     * Pure JVM-safe fallback blueprint builder for unit tests.
     */
    fun buildDefaultBlueprint(
        lengthMeters: Float = 4.45f,
        halfWidthMeters: Float = 0.97f,
        heightMeters: Float = 1.42f
    ): CarPhotoBlueprint {
        val top = FloatArray(STATION_COUNT) { s ->
            val u = s / (STATION_COUNT - 1f)
            when {
                u < 0.15f -> 0.56f + u * 0.5f
                u < 0.34f -> 0.64f + (u - 0.15f) * 1.85f
                u < 0.62f -> 0.99f
                u < 0.76f -> 0.99f - (u - 0.62f) * 2.9f
                else -> 0.58f - (u - 0.76f) * 0.75f
            }.coerceIn(0.28f, 1.0f)
        }
        val bot = FloatArray(STATION_COUNT) { s ->
            val u = s / (STATION_COUNT - 1f)
            if (u < 0.08f || u > 0.92f) 0.10f else 0.04f
        }
        val waist = FloatArray(STATION_COUNT) { s ->
            (top[s] * 0.62f).coerceIn(0.36f, 0.66f)
        }
        val width = FloatArray(STATION_COUNT) { 0.96f }
        return CarPhotoBlueprint(
            bodyColor = 0xFFC62A2A.toInt(),
            bodyHighlightColor = 0xFFEB5C5C.toInt(),
            bodyShadowColor = 0xFF6E1616.toInt(),
            windowTintColor = 0xFF202C3A.toInt(),
            trimColor = 0xFF181B20.toInt(),
            rimColor = 0xFFD4DAE4.toInt(),
            totalLengthMeters = lengthMeters,
            halfWidthMeters = halfWidthMeters,
            totalHeightMeters = heightMeters,
            topProfile = top,
            botProfile = bot,
            waistProfile = waist,
            widthProfile = width,
            cabinWidthRatio = 0.78f,
            rearAxleFrac = 0.22f,
            frontAxleFrac = 0.78f,
            wheelRadiusFrac = 0.23f,
            detectedAngleLabel = "Test Blueprint"
        )
    }

    private fun decodeDownsampled(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val largest = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sample = 1
        while (largest / sample > maxSide * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
    }

    private fun extractForegroundMask(bmp: Bitmap): ForegroundMask {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)

        // Estimate sky/top-border background color & ground strip color
        var topR = 0L; var topG = 0L; var topB = 0L; var topCnt = 0
        for (x in 0 until w step 2) {
            for (y in 0 until min(4, h)) {
                val c = px[y * w + x]
                topR += Color.red(c); topG += Color.green(c); topB += Color.blue(c); topCnt++
            }
        }
        for (y in 0 until (h * 3) / 4 step 2) {
            val cL = px[y * w + min(2, w - 1)]
            val cR = px[y * w + max(0, w - 3)]
            topR += Color.red(cL) + Color.red(cR)
            topG += Color.green(cL) + Color.green(cR)
            topB += Color.blue(cL) + Color.blue(cR)
            topCnt += 2
        }
        val bgR = (topR / max(1, topCnt)).toInt()
        val bgG = (topG / max(1, topCnt)).toInt()
        val bgB = (topB / max(1, topCnt)).toInt()

        var gndR = 0L; var gndG = 0L; var gndB = 0L; var gndCnt = 0
        for (y in max(0, h - 6) until h) {
            for (x in 0 until w step 3) {
                val c = px[y * w + x]
                gndR += Color.red(c); gndG += Color.green(c); gndB += Color.blue(c); gndCnt++
            }
        }
        val grR = (gndR / max(1, gndCnt)).toInt()
        val grG = (gndG / max(1, gndCnt)).toInt()
        val grB = (gndB / max(1, gndCnt)).toInt()

        val raw = BooleanArray(w * h)
        val hsv = FloatArray(3)
        for (y in 2 until h - 2) {
            for (x in 2 until w - 2) {
                val c = px[y * w + x]
                val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                val dr = r - bgR; val dg = g - bgG; val db = b - bgB
                val distTop = sqrt((dr * dr + dg * dg + db * db).toDouble())

                val gdr = r - grR; val gdg = g - grG; val gdb = b - grB
                val distGnd = sqrt((gdr * gdr + gdg * gdg + gdb * gdb).toDouble())

                val cRight = px[y * w + x + 1]
                val cDown = px[(y + 1) * w + x]
                val edge = abs(r - Color.red(cRight)) + abs(g - Color.green(cRight)) + abs(b - Color.blue(cRight)) +
                    abs(r - Color.red(cDown)) + abs(g - Color.green(cDown)) + abs(b - Color.blue(cDown))

                Color.colorToHSV(c, hsv)
                val inCenterBox = x in (w / 14)..((w * 13) / 14) && y in (h / 10)..((h * 11) / 12)
                val highChroma = hsv[1] > 0.28f && inCenterBox
                val bottomZone = y > (h * 0.78f).toInt()
                val fgByBg = if (bottomZone) (distGnd > 30.0 && distTop > 22.0) else (distTop > 34.0)

                raw[y * w + x] = inCenterBox && (fgByBg || (edge > 52) || highChroma)
            }
        }

        // Morphological close (fill holes) + despeckle
        val closed = BooleanArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                var count = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (raw[(y + dy) * w + (x + dx)]) count++
                    }
                }
                closed[y * w + x] = count >= 4
            }
        }

        val colTop = IntArray(w) { h }
        val colBot = IntArray(w) { -1 }
        val colCounts = IntArray(w)
        var maxColCount = 0
        for (x in 0 until w) {
            var cnt = 0
            for (y in 0 until h) {
                if (closed[y * w + x]) {
                    cnt++
                    if (y < colTop[x]) colTop[x] = y
                    if (y > colBot[x]) colBot[x] = y
                }
            }
            colCounts[x] = cnt
            if (cnt > maxColCount) maxColCount = cnt
        }

        val thresh = max(4, (maxColCount * 0.14f).toInt())
        var minX = w - 1; var maxX = 0
        for (x in 0 until w) {
            if (colCounts[x] >= thresh) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
            }
        }
        if (maxX - minX < w / 5) {
            minX = w / 8
            maxX = (w * 7) / 8
        }

        var minY = h - 1; var maxY = 0
        for (x in minX..maxX) {
            if (colTop[x] <= colBot[x]) {
                if (colTop[x] < minY) minY = colTop[x]
                if (colBot[x] > maxY) maxY = colBot[x]
            }
        }
        if (maxY - minY < h / 6) {
            minY = h / 5
            maxY = (h * 4) / 5
        }

        return ForegroundMask(
            width = w,
            height = h,
            mask = closed,
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY,
            colTopY = colTop,
            colBotY = colBot
        )
    }

    private fun detectFrontIsRight(fg: ForegroundMask): Boolean {
        val span = (fg.maxX - fg.minX).coerceAtLeast(8)
        val leftEnd = fg.minX + span / 4
        val rightStart = fg.maxX - span / 4

        var leftTopAvg = 0f; var leftCnt = 0
        for (x in fg.minX..leftEnd) {
            if (fg.colTopY[x] <= fg.colBotY[x]) {
                leftTopAvg += fg.colTopY[x]
                leftCnt++
            }
        }
        var rightTopAvg = 0f; var rightCnt = 0
        for (x in rightStart..fg.maxX) {
            if (fg.colTopY[x] <= fg.colBotY[x]) {
                rightTopAvg += fg.colTopY[x]
                rightCnt++
            }
        }
        val lAvg = if (leftCnt > 0) leftTopAvg / leftCnt else 0f
        val rAvg = if (rightCnt > 0) rightTopAvg / rightCnt else 0f
        // Lower hood has larger Y value in image coordinates -> nose is lower than rear trunk/roof
        return rAvg >= lAvg
    }

    private fun smoothProfile(src: FloatArray, passes: Int): FloatArray {
        var cur = src.copyOf()
        repeat(passes) {
            val next = cur.copyOf()
            for (i in 1 until cur.size - 1) {
                next[i] = cur[i - 1] * 0.22f + cur[i] * 0.56f + cur[i + 1] * 0.22f
            }
            cur = next
        }
        return cur
    }

    private fun estimateWaistProfile(
        bmp: Bitmap,
        fg: ForegroundMask,
        frontIsRight: Boolean,
        topProfile: FloatArray,
        botProfile: FloatArray
    ): FloatArray {
        val fgW = (fg.maxX - fg.minX + 1).coerceAtLeast(8)
        val fgH = (fg.maxY - fg.minY + 1).coerceAtLeast(8)
        val waist = FloatArray(STATION_COUNT)

        for (s in 0 until STATION_COUNT) {
            val u = s.toFloat() / (STATION_COUNT - 1).toFloat()
            val mappedU = if (frontIsRight) u else 1f - u
            val x = (fg.minX + mappedU * (fgW - 1)).roundToInt().coerceIn(0, fg.width - 1)
            val topZ = topProfile[s]
            val botZ = botProfile[s]
            if (topZ - botZ < 0.55f) {
                waist[s] = (topZ - 0.04f).coerceAtLeast(botZ + 0.14f)
            } else {
                // Scan vertically between 35% and 70% height for strong contrast transition (window glass vs door paint)
                var bestYFrac = 0.54f
                var bestGrad = -1
                val yTopPx = fg.minY + ((1f - topZ) * fgH).toInt()
                val yBotPx = fg.minY + ((1f - botZ) * fgH).toInt()
                val yA = (yTopPx + (yBotPx - yTopPx) * 0.25f).toInt().coerceIn(1, fg.height - 2)
                val yB = (yTopPx + (yBotPx - yTopPx) * 0.65f).toInt().coerceIn(yA + 1, fg.height - 1)
                for (y in yA until yB) {
                    val c1 = bmp.getPixel(x, y - 1)
                    val c2 = bmp.getPixel(x, y + 1)
                    val g = abs(Color.red(c1) - Color.red(c2)) +
                        abs(Color.green(c1) - Color.green(c2)) +
                        abs(Color.blue(c1) - Color.blue(c2))
                    if (g > bestGrad) {
                        bestGrad = g
                        bestYFrac = 1f - ((y - fg.minY).toFloat() / fgH.toFloat())
                    }
                }
                waist[s] = bestYFrac.coerceIn(botZ + 0.20f, topZ - 0.12f)
            }
        }
        return smoothProfile(waist, 1)
    }

    private data class WheelMetrics(
        val rearAxleFrac: Float,
        val frontAxleFrac: Float,
        val wheelRadiusFrac: Float,
        val rearImageX: Int,
        val frontImageX: Int,
        val wheelImageY: Int,
        val wheelPixelRadius: Int
    )

    private fun detectWheelPositions(
        bmp: Bitmap,
        fg: ForegroundMask,
        frontIsRight: Boolean,
        botProfile: FloatArray
    ): WheelMetrics {
        val fgW = (fg.maxX - fg.minX + 1).coerceAtLeast(16)
        val fgH = (fg.maxY - fg.minY + 1).coerceAtLeast(16)
        val yStart = (fg.minY + fgH * 0.62f).toInt().coerceIn(0, fg.height - 2)
        val yEnd = fg.maxY.coerceIn(yStart + 1, fg.height - 1)

        // Score columns by dark low-saturation wheel pixels near bottom
        val colDarkScore = FloatArray(STATION_COUNT)
        val hsv = FloatArray(3)
        for (s in 0 until STATION_COUNT) {
            val u = s.toFloat() / (STATION_COUNT - 1).toFloat()
            val mappedU = if (frontIsRight) u else 1f - u
            val x = (fg.minX + mappedU * (fgW - 1)).roundToInt().coerceIn(0, fg.width - 1)
            var dark = 0f
            for (y in yStart..yEnd step 2) {
                val c = bmp.getPixel(x, y)
                Color.colorToHSV(c, hsv)
                if (hsv[2] < 0.34f && hsv[1] < 0.38f) dark += 1f
            }
            colDarkScore[s] = dark
        }

        // Peak in rear band (s in 3..9) and front band (s in 14..20)
        var bestRearS = 5
        var bestRearVal = -1f
        for (s in 3..9) {
            val score = colDarkScore[s] + colDarkScore[s - 1] * 0.5f + colDarkScore[s + 1] * 0.5f
            if (score > bestRearVal) {
                bestRearVal = score
                bestRearS = s
            }
        }
        var bestFrontS = 18
        var bestFrontVal = -1f
        for (s in 14..20) {
            val score = colDarkScore[s] + colDarkScore[s - 1] * 0.5f + colDarkScore[s + 1] * 0.5f
            if (score > bestFrontVal) {
                bestFrontVal = score
                bestFrontS = s
            }
        }

        val rearFrac = (bestRearS.toFloat() / (STATION_COUNT - 1).toFloat()).coerceIn(0.16f, 0.33f)
        val frontFrac = (bestFrontS.toFloat() / (STATION_COUNT - 1).toFloat()).coerceIn(0.67f, 0.85f)

        val avgClearance = (botProfile[bestRearS] + botProfile[bestFrontS]) * 0.5f
        val wheelRadiusFrac = (0.21f + avgClearance * 0.35f).coerceIn(0.19f, 0.28f)

        val mappedRearU = if (frontIsRight) rearFrac else 1f - rearFrac
        val mappedFrontU = if (frontIsRight) frontFrac else 1f - frontFrac
        val rearPx = (fg.minX + mappedRearU * fgW).roundToInt().coerceIn(fg.minX, fg.maxX)
        val frontPx = (fg.minX + mappedFrontU * fgW).roundToInt().coerceIn(fg.minX, fg.maxX)
        val wheelPxR = (fgH * wheelRadiusFrac * 0.88f).roundToInt().coerceIn(10, fgH / 2)
        val wheelY = (fg.maxY - wheelPxR).coerceIn(fg.minY + wheelPxR, fg.maxY)

        return WheelMetrics(
            rearAxleFrac = rearFrac,
            frontAxleFrac = frontFrac,
            wheelRadiusFrac = wheelRadiusFrac,
            rearImageX = rearPx,
            frontImageX = frontPx,
            wheelImageY = wheelY,
            wheelPixelRadius = wheelPxR
        )
    }

    private data class CarColors(
        val body: Int,
        val highlight: Int,
        val shadow: Int,
        val windowTint: Int
    )

    private fun sampleCarPalette(bmp: Bitmap, fg: ForegroundMask, topProfile: FloatArray): CarColors {
        val fgW = (fg.maxX - fg.minX + 1).coerceAtLeast(8)
        val fgH = (fg.maxY - fg.minY + 1).coerceAtLeast(8)
        val hsv = FloatArray(3)
        var sumR = 0L; var sumG = 0L; var sumB = 0L; var weightSum = 0L
        var winR = 0L; var winG = 0L; var winB = 0L; var winCnt = 0

        val maxTop = topProfile.maxOrNull() ?: 1f
        val winStartY = fg.minY + (fgH * 0.14f).toInt()
        val winEndY = fg.minY + (fgH * 0.44f).toInt()
        val bodyStartY = fg.minY + (fgH * 0.45f).toInt()
        val bodyEndY = fg.minY + (fgH * 0.82f).toInt()

        for (x in (fg.minX + fgW / 6)..(fg.maxX - fgW / 6) step 2) {
            for (y in winStartY..winEndY step 2) {
                if (fg.mask[y * fg.width + x]) {
                    val c = bmp.getPixel(x, y)
                    Color.colorToHSV(c, hsv)
                    if (hsv[2] < 0.45f) {
                        winR += Color.red(c); winG += Color.green(c); winB += Color.blue(c); winCnt++
                    }
                }
            }
            for (y in bodyStartY..bodyEndY step 2) {
                if (fg.mask[y * fg.width + x]) {
                    val c = bmp.getPixel(x, y)
                    Color.colorToHSV(c, hsv)
                    if (hsv[2] in 0.12f..0.95f) {
                        val w = (1 + (hsv[1] * 6f).toInt()).toLong()
                        sumR += Color.red(c) * w
                        sumG += Color.green(c) * w
                        sumB += Color.blue(c) * w
                        weightSum += w
                    }
                }
            }
        }

        val bodyColor = if (weightSum == 0L) {
            Color.rgb(192, 42, 42)
        } else {
            Color.rgb(
                (sumR / weightSum).toInt().coerceIn(24, 242),
                (sumG / weightSum).toInt().coerceIn(24, 242),
                (sumB / weightSum).toInt().coerceIn(24, 242)
            )
        }

        Color.colorToHSV(bodyColor, hsv)
        val highlight = Color.HSVToColor(
            floatArrayOf(hsv[0], (hsv[1] * 0.72f).coerceAtLeast(0.05f), (hsv[2] * 1.24f).coerceAtMost(0.98f))
        )
        val shadow = Color.HSVToColor(
            floatArrayOf(hsv[0], (hsv[1] * 1.08f).coerceAtMost(1f), (hsv[2] * 0.56f).coerceAtLeast(0.08f))
        )
        val windowTint = if (winCnt > 8) {
            Color.rgb(
                (winR / winCnt).toInt().coerceIn(16, 95),
                (winG / winCnt).toInt().coerceIn(20, 110),
                (winB / winCnt).toInt().coerceIn(28, 130)
            )
        } else {
            Color.rgb(28, 40, 54)
        }
        return CarColors(bodyColor, highlight, shadow, windowTint)
    }

    private fun estimateCabinWidthRatio(frontFg: ForegroundMask?, rearFg: ForegroundMask?, topProfile: FloatArray): Float {
        val ref = frontFg ?: rearFg
        if (ref != null) {
            val h = (ref.maxY - ref.minY + 1).coerceAtLeast(10)
            val roofY = (ref.minY + h * 0.16f).toInt().coerceIn(0, ref.height - 1)
            val waistY = (ref.minY + h * 0.58f).toInt().coerceIn(0, ref.height - 1)
            val roofW = rowSpan(ref, roofY)
            val waistW = rowSpan(ref, waistY).coerceAtLeast(4)
            return (roofW.toFloat() / waistW.toFloat()).coerceIn(0.62f, 0.94f)
        }
        // Infer boxy vs sleek tumblehome from roofline flatness
        val avgTop = topProfile.average().toFloat()
        return if (avgTop > 0.78f) 0.86f else 0.74f
    }

    private fun estimateWidthToHeight(frontFg: ForegroundMask?, rearFg: ForegroundMask?, sideAspect: Float): Float {
        val ref = frontFg ?: rearFg
        if (ref != null) {
            val w = (ref.maxX - ref.minX + 1).toFloat()
            val h = (ref.maxY - ref.minY + 1).coerceAtLeast(8).toFloat()
            return (w / h).coerceIn(1.02f, 1.68f)
        }
        return if (sideAspect > 0.44f) 1.18f else 1.46f
    }

    private fun rowSpan(fg: ForegroundMask, y: Int): Int {
        var minX = fg.width; var maxX = 0
        for (x in fg.minX..fg.maxX) {
            if (fg.mask[y * fg.width + x]) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
            }
        }
        return (maxX - minX).coerceAtLeast(2)
    }

    /**
     * Bakes a 512x512 Projective Texture Atlas directly from the user's photo(s):
     * - Top Half (0..511, 0..255): Column-rectified Side Body Photo Projection (Rear U=0 -> Front U=1)
     * - Bottom-Left (0..255, 256..511): Real Extracted Wheel/Rim Patch + Dark Tire Tread
     * - Bottom-Right TL (256..383, 256..383): Hood / Roof Bodywork Paint Sample
     * - Bottom-Right TR (384..511, 256..383): Front Fascia (real Front photo crop or styled grille/lights)
     * - Bottom-Right BL (256..383, 384..511): Rear Fascia (real Rear photo crop or styled taillights)
     * - Bottom-Right BR (384..511, 384..511): Glass & Trim Sample
     */
    private fun bakeProjectiveAtlas(
        primary: Bitmap,
        fg: ForegroundMask,
        frontIsRight: Boolean,
        frontBmp: Bitmap?,
        frontFg: ForegroundMask?,
        rearBmp: Bitmap?,
        rearFg: ForegroundMask?,
        colors: CarColors,
        wheelMetrics: WheelMetrics
    ): Bitmap {
        val atlas = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(atlas)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 1. Top Half (0..511, 0..255): Column-rectified projection of the actual car pixels!
        val fgW = (fg.maxX - fg.minX + 1).coerceAtLeast(8)
        val sidePixels = IntArray(512 * 256)
        val srcPixels = IntArray(primary.width * primary.height)
        primary.getPixels(srcPixels, 0, primary.width, 0, 0, primary.width, primary.height)

        for (ax in 0 until 512) {
            val u = ax.toFloat() / 511f
            val mappedU = if (frontIsRight) u else 1f - u
            val sx = (fg.minX + mappedU * (fgW - 1)).roundToInt().coerceIn(fg.minX, fg.maxX)

            var topY = fg.colTopY[sx]
            var botY = fg.colBotY[sx]
            if (topY > botY) {
                topY = fg.minY
                botY = fg.maxY
            }
            // Trim 3% outer edge inward so background sky/asphalt pixels never bleed onto the body skin
            val spanY = (botY - topY).coerceAtLeast(6)
            val safeTop = (topY + spanY * 0.03f).roundToInt().coerceIn(0, primary.height - 1)
            val safeBot = (botY - spanY * 0.03f).roundToInt().coerceIn(safeTop + 1, primary.height - 1)

            for (ay in 0 until 256) {
                val v = ay.toFloat() / 255f
                val sy = (safeTop + v * (safeBot - safeTop)).roundToInt().coerceIn(0, primary.height - 1)
                var c = srcPixels[sy * primary.width + sx]
                // If this exact sample wasn't inside foreground mask, nudge slightly toward body paint
                if (!fg.mask[sy * fg.width + sx]) {
                    c = blendColor(colors.body, c, 0.35f)
                }
                sidePixels[ay * 512 + ax] = c
            }
        }
        atlas.setPixels(sidePixels, 0, 512, 0, 0, 512, 256)

        // 2. Bottom-Left (0..255, 256..511): Tire + Extracted Photo Wheel Rim!
        paint.color = Color.rgb(22, 24, 28)
        canvas.drawRect(0f, 256f, 256f, 512f, paint)
        paint.color = Color.rgb(36, 39, 45)
        canvas.drawCircle(128f, 384f, 110f, paint)

        // Extract wheel circle directly from front or rear wheel region of user's photo
        val r = wheelMetrics.wheelPixelRadius.coerceAtLeast(8)
        val wx = wheelMetrics.frontImageX.coerceIn(r, primary.width - r - 1)
        val wy = wheelMetrics.wheelImageY.coerceIn(r, primary.height - r - 1)
        val wheelCrop = Rect(wx - r, wy - r, wx + r, wy + r)
        val wheelDest = RectF(46f, 302f, 210f, 466f)
        val clipCircle = Path().apply { addCircle(128f, 384f, 82f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clipCircle)
        canvas.drawBitmap(primary, wheelCrop, wheelDest, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()

        // Crisp subtle rim ring highlight around extracted wheel
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        paint.color = Color.argb(140, 215, 222, 232)
        canvas.drawCircle(128f, 384f, 82f, paint)
        paint.style = Paint.Style.FILL

        // 3. Bottom-Right TL (256..383, 256..383): Hood / Roof Paint Tone + Clearcoat
        paint.shader = LinearGradient(
            256f, 256f, 384f, 384f,
            colors.highlight, colors.body, Shader.TileMode.CLAMP
        )
        canvas.drawRect(256f, 256f, 384f, 384f, paint)
        paint.shader = null

        // 4. Bottom-Right TR (384..511, 256..383): Front Fascia (from Front Photo if available!)
        if (frontBmp != null && frontFg != null) {
            val fRect = Rect(frontFg.minX, frontFg.minY, frontFg.maxX, frontFg.maxY)
            canvas.drawBitmap(frontBmp, fRect, Rect(384, 256, 512, 384), Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            paint.color = colors.body
            canvas.drawRect(384f, 256f, 512f, 384f, paint)
            // Grille center
            paint.color = Color.rgb(22, 24, 28)
            canvas.drawRoundRect(416f, 314f, 480f, 368f, 8f, 8f, paint)
            // Dual xenon headlights
            paint.shader = RadialGradient(402f, 306f, 16f, Color.WHITE, Color.rgb(185, 210, 235), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(390f, 294f, 416f, 318f, 6f, 6f, paint)
            paint.shader = RadialGradient(494f, 306f, 16f, Color.WHITE, Color.rgb(185, 210, 235), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(480f, 294f, 506f, 318f, 6f, 6f, paint)
            paint.shader = null
        }

        // 5. Bottom-Right BL (256..383, 384..511): Rear Fascia (from Rear Photo if available!)
        if (rearBmp != null && rearFg != null) {
            val rRect = Rect(rearFg.minX, rearFg.minY, rearFg.maxX, rearFg.maxY)
            canvas.drawBitmap(rearBmp, rRect, Rect(256, 384, 384, 512), Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            paint.color = colors.shadow
            canvas.drawRect(256f, 384f, 384f, 512f, paint)
            paint.shader = RadialGradient(274f, 424f, 18f, Color.rgb(255, 65, 55), Color.rgb(155, 14, 18), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(262f, 410f, 292f, 434f, 5f, 5f, paint)
            paint.shader = RadialGradient(366f, 424f, 18f, Color.rgb(255, 65, 55), Color.rgb(155, 14, 18), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(348f, 410f, 378f, 434f, 5f, 5f, paint)
            paint.shader = null
        }

        // 6. Bottom-Right BR (384..511, 384..511): Sampled Tinted Glass & Dark Trim
        paint.shader = LinearGradient(
            384f, 384f, 512f, 512f,
            colors.windowTint, Color.rgb(14, 18, 24), Shader.TileMode.CLAMP
        )
        canvas.drawRect(384f, 384f, 512f, 512f, paint)
        paint.shader = null

        return atlas
    }

    private fun blendColor(a: Int, b: Int, weightA: Float): Int {
        val wb = 1f - weightA
        return Color.rgb(
            (Color.red(a) * weightA + Color.red(b) * wb).roundToInt().coerceIn(0, 255),
            (Color.green(a) * weightA + Color.green(b) * wb).roundToInt().coerceIn(0, 255),
            (Color.blue(a) * weightA + Color.blue(b) * wb).roundToInt().coerceIn(0, 255)
        )
    }
}
