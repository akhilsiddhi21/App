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
import android.graphics.Shader
import android.net.Uri
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class CarPhotoStyle(
    val bodyColor: Int,
    val bodyHighlightColor: Int,
    val bodyShadowColor: Int,
    val trimColor: Int,
    val rimColor: Int,
    val silhouetteHeightScale: Float,
    val textureAtlas: Bitmap
)

/**
 * Analyzes the user's car photo on-device (foreground color clustering, silhouette aspect estimate)
 * and bakes a crisp 512x512 multi-zone GTA SA vehicle UV texture atlas.
 */
object PhotoCarAnalyzer {

    fun analyzeAndBuildAtlas(context: Context, imageUri: Uri): CarPhotoStyle {
        val sampled = decodeDownsampled(context, imageUri, 256)
            ?: error("Unable to decode selected car photo.")

        val (bodyColor, heightScale) = analyzeCarForeground(sampled)
        val hsv = FloatArray(3)
        Color.colorToHSV(bodyColor, hsv)
        val highlight = Color.HSVToColor(
            floatArrayOf(hsv[0], (hsv[1] * 0.72f).coerceAtLeast(0.05f), (hsv[2] * 1.24f).coerceAtMost(0.98f))
        )
        val shadow = Color.HSVToColor(
            floatArrayOf(hsv[0], (hsv[1] * 1.08f).coerceAtMost(1f), (hsv[2] * 0.56f).coerceAtLeast(0.08f))
        )

        val atlas = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(atlas)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 1. Top-Left (0..255, 0..255): Primary metallic body panels + feathered photo paint sample
        paint.shader = LinearGradient(
            0f, 0f, 0f, 256f,
            highlight, shadow, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, 256f, 256f, paint)
        paint.shader = null

        val srcW = sampled.width
        val srcH = sampled.height
        val cropRect = Rect(srcW / 5, (srcH * 2) / 5, (srcW * 4) / 5, (srcH * 3) / 4)
        val destRect = Rect(18, 18, 238, 238)
        val blendPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 115 }
        canvas.drawBitmap(sampled, cropRect, destRect, blendPaint)

        // Subtle body-panel clearcoat sheen over top-left
        paint.shader = LinearGradient(
            0f, 0f, 256f, 256f,
            Color.argb(48, 255, 255, 255), Color.argb(0, 0, 0, 0), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, 256f, 256f, paint)
        paint.shader = null

        // 2. Top-Right (256..511, 0..255): Hood, roof, and subtle aerodynamic body shading
        paint.shader = LinearGradient(
            256f, 0f, 512f, 256f,
            highlight, bodyColor, Shader.TileMode.CLAMP
        )
        canvas.drawRect(256f, 0f, 512f, 256f, paint)
        paint.shader = null

        // Subtle dark panel seam lines
        paint.color = Color.argb(55, 10, 12, 16)
        paint.strokeWidth = 2f
        canvas.drawLine(256f, 128f, 512f, 128f, paint)

        // 3. Bottom-Left (0..255, 256..511): Tire rubber + 5-spoke sculpted alloy rim
        paint.color = Color.rgb(24, 26, 30)
        canvas.drawRect(0f, 256f, 256f, 512f, paint)

        // Tire sidewall ring
        paint.color = Color.rgb(38, 41, 47)
        canvas.drawCircle(128f, 384f, 108f, paint)

        // Outer metallic alloy barrel
        paint.shader = RadialGradient(
            128f, 384f, 82f,
            Color.rgb(218, 224, 234), Color.rgb(122, 130, 144), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(128f, 384f, 82f, paint)
        paint.shader = null

        // Dark inner wheel well behind spokes
        paint.color = Color.rgb(28, 32, 38)
        canvas.drawCircle(128f, 384f, 68f, paint)

        // Brake caliper accent
        paint.color = Color.rgb(210, 48, 42)
        canvas.drawCircle(156f, 396f, 16f, paint)

        // 5 metallic alloy spokes
        paint.color = Color.rgb(214, 220, 230)
        for (i in 0 until 5) {
            val angle = (i * 72.0) * PI / 180.0
            val perp = angle + PI / 2.0
            val p = Path()
            val innerR = 14f
            val outerR = 72f
            val wInner = 9f
            val wOuter = 6f
            p.moveTo(
                128f + (cos(angle) * innerR + cos(perp) * wInner).toFloat(),
                384f + (sin(angle) * innerR + sin(perp) * wInner).toFloat()
            )
            p.lineTo(
                128f + (cos(angle) * outerR + cos(perp) * wOuter).toFloat(),
                384f + (sin(angle) * outerR + sin(perp) * wOuter).toFloat()
            )
            p.lineTo(
                128f + (cos(angle) * outerR - cos(perp) * wOuter).toFloat(),
                384f + (sin(angle) * outerR - sin(perp) * wOuter).toFloat()
            )
            p.lineTo(
                128f + (cos(angle) * innerR - cos(perp) * wInner).toFloat(),
                384f + (sin(angle) * innerR - sin(perp) * wInner).toFloat()
            )
            p.close()
            canvas.drawPath(p, paint)
        }
        // Center hub cap
        paint.color = Color.rgb(55, 60, 70)
        canvas.drawCircle(128f, 384f, 16f, paint)

        // 4. Bottom-Right (256..511, 256..511): Glass, headlights, grille, taillights
        // Reflective tinted windshield glass (256..383, 256..383)
        paint.shader = LinearGradient(
            256f, 256f, 384f, 384f,
            Color.rgb(46, 66, 88), Color.rgb(14, 20, 28), Shader.TileMode.CLAMP
        )
        canvas.drawRect(256f, 256f, 384f, 384f, paint)
        paint.shader = null

        // Xenon Headlights (384..511, 256..383)
        paint.shader = RadialGradient(
            448f, 320f, 56f,
            Color.rgb(255, 255, 255), Color.rgb(190, 208, 228), Shader.TileMode.CLAMP
        )
        canvas.drawRect(384f, 256f, 512f, 384f, paint)
        paint.shader = null

        // Honeycomb Dark Grille / Diffuser (256..383, 384..511)
        paint.color = Color.rgb(24, 27, 32)
        canvas.drawRect(256f, 384f, 384f, 512f, paint)
        paint.color = Color.rgb(48, 53, 62)
        paint.strokeWidth = 2f
        for (gx in 264 until 384 step 12) {
            canvas.drawLine(gx.toFloat(), 384f, gx.toFloat(), 512f, paint)
        }
        for (gy in 392 until 512 step 12) {
            canvas.drawLine(256f, gy.toFloat(), 384f, gy.toFloat(), paint)
        }

        // LED Taillights (384..511, 384..511)
        paint.shader = RadialGradient(
            448f, 448f, 58f,
            Color.rgb(255, 65, 60), Color.rgb(165, 14, 20), Shader.TileMode.CLAMP
        )
        canvas.drawRect(384f, 384f, 512f, 512f, paint)
        paint.shader = null

        if (!sampled.isRecycled) sampled.recycle()

        return CarPhotoStyle(
            bodyColor = bodyColor,
            bodyHighlightColor = highlight,
            bodyShadowColor = shadow,
            trimColor = Color.rgb(28, 31, 36),
            rimColor = Color.rgb(214, 220, 230),
            silhouetteHeightScale = heightScale,
            textureAtlas = atlas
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

    private fun analyzeCarForeground(bitmap: Bitmap): Pair<Int, Float> {
        val w = bitmap.width
        val h = bitmap.height

        // Estimate background color from outer border corners/top strip
        var bgR = 0; var bgG = 0; var bgB = 0; var bgCount = 0
        for (x in 0 until w step 4) {
            val cTop = bitmap.getPixel(x, 2.coerceAtMost(h - 1))
            bgR += Color.red(cTop); bgG += Color.green(cTop); bgB += Color.blue(cTop)
            bgCount++
        }
        val avgBgR = if (bgCount > 0) bgR / bgCount else 180
        val avgBgG = if (bgCount > 0) bgG / bgCount else 180
        val avgBgB = if (bgCount > 0) bgB / bgCount else 180

        var minFgX = w; var maxFgX = 0
        var minFgY = h; var maxFgY = 0

        var sumR = 0L; var sumG = 0L; var sumB = 0L; var weightSum = 0L
        val hsv = FloatArray(3)

        val startX = w / 8
        val endX = (w * 7) / 8
        val startY = h / 5
        val endY = (h * 4) / 5

        for (y in startY until endY step 2) {
            for (x in startX until endX step 2) {
                val c = bitmap.getPixel(x, y)
                val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                val distBg = sqrt(
                    ((r - avgBgR) * (r - avgBgR) + (g - avgBgG) * (g - avgBgG) + (b - avgBgB) * (b - avgBgB)).toDouble()
                )
                if (distBg > 36.0) {
                    if (x < minFgX) minFgX = x
                    if (x > maxFgX) maxFgX = x
                    if (y < minFgY) minFgY = y
                    if (y > maxFgY) maxFgY = y
                }

                // Weight bodywork paint pixels in center band
                if (x in (w / 4)..((w * 3) / 4) && y in (h / 3)..((h * 3) / 4)) {
                    Color.colorToHSV(c, hsv)
                    val satWeight = (1 + (hsv[1] * 5f).toInt()).toLong()
                    sumR += r * satWeight
                    sumG += g * satWeight
                    sumB += b * satWeight
                    weightSum += satWeight
                }
            }
        }

        val fgW = (maxFgX - minFgX).coerceAtLeast(w / 3)
        val fgH = (maxFgY - minFgY).coerceAtLeast(h / 4)
        val aspect = fgH.toFloat() / fgW.toFloat()
        val heightScale = (aspect / 0.52f).coerceIn(0.88f, 1.14f)

        val paintColor = if (weightSum == 0L) {
            Color.rgb(192, 42, 42)
        } else {
            Color.rgb(
                (sumR / weightSum).toInt().coerceIn(24, 240),
                (sumG / weightSum).toInt().coerceIn(24, 240),
                (sumB / weightSum).toInt().coerceIn(24, 240)
            )
        }
        return paintColor to heightScale
    }
}
