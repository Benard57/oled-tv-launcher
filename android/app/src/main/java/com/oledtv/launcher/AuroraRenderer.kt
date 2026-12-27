package com.oledtv.launcher

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import java.io.File
import java.io.FileOutputStream

object AuroraRenderer {

    private const val FILE_NAME = "aurora_v1.png"
    private const val WIDTH = 1920
    private const val HEIGHT = 1080

    private data class Nappe(
        val x: Float,
        val y: Float,
        val rx: Float,
        val ry: Float,
        val rotDeg: Float,
        val r: Int,
        val g: Int,
        val b: Int,
        val alpha: Float
    )

    private val NAPPES = listOf(
        Nappe(420f, 140f, 980f, 360f, 5.73f, 24, 52, 140, 0.55f),
        Nappe(1500f, 220f, 900f, 420f, -17.19f, 78, 28, 140, 0.55f),
        Nappe(980f, 300f, 1150f, 110f, -9.17f, 30, 150, 160, 0.16f),
        Nappe(1250f, 250f, 700f, 70f, -16.04f, 120, 70, 210, 0.22f),
        Nappe(1750f, 760f, 620f, 380f, 0f, 70, 16, 90, 0.25f),
        Nappe(200f, 900f, 700f, 300f, 0f, 16, 24, 90, 0.25f)
    )

    fun loadOrGenerate(
        context: Context,
        maxWidth: Int = WIDTH,
        maxHeight: Int = HEIGHT
    ): Bitmap {
        val (capW, capH) = SlideshowMath.capTargetDimensions(maxWidth, maxHeight, WIDTH, HEIGHT)
        val file = File(context.filesDir, FILE_NAME)
        if (file.exists()) {
            decodeFileRgb565(file, capW, capH)?.let { return it }
        }
        val rendered = render()
        runCatching {
            FileOutputStream(file).use { out ->
                rendered.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
        val rgb565 = ensureRgb565Capped(rendered, capW, capH)
        if (rgb565 !== rendered) {
            runCatching { rendered.recycle() }
        }
        return rgb565
    }

    /**
     * Décode une ressource drawable opaque (ex. `bg_milky_way`) en `RGB_565` bornée
     * à la résolution réelle de la fenêtre sans épingler un `ARGB_8888` dans le cache `Resources`.
     */
    fun decodeResourceRgb565(
        resources: Resources,
        resId: Int,
        maxWidth: Int = WIDTH,
        maxHeight: Int = HEIGHT
    ): Bitmap? {
        val (capW, capH) = SlideshowMath.capTargetDimensions(maxWidth, maxHeight, WIDTH, HEIGHT)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeResource(resources, resId, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = SlideshowMath.calculateInSampleSize(bounds.outWidth, bounds.outHeight, capW, capH)
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inSampleSize = sample
            inScaled = false
        }
        val decoded = runCatching { BitmapFactory.decodeResource(resources, resId, opts) }.getOrNull() ?: return null
        val result = ensureRgb565Capped(decoded, capW, capH)
        if (result !== decoded) {
            runCatching { decoded.recycle() }
        }
        return result
    }

    private fun decodeFileRgb565(file: File, capW: Int, capH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = SlideshowMath.calculateInSampleSize(bounds.outWidth, bounds.outHeight, capW, capH)
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inSampleSize = sample
        }
        val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull() ?: return null
        val result = ensureRgb565Capped(decoded, capW, capH)
        if (result !== decoded) {
            runCatching { decoded.recycle() }
        }
        return result
    }

    private fun ensureRgb565Capped(src: Bitmap, maxWidth: Int, maxHeight: Int): Bitmap {
        val needsResize = src.width > maxWidth || src.height > maxHeight
        val needsConfig = src.config != Bitmap.Config.RGB_565
        if (!needsResize && !needsConfig) return src
        val (targetW, targetH) = SlideshowMath.computeCappedDimensions(
            srcWidth = src.width,
            srcHeight = src.height,
            maxWidth = maxWidth,
            maxHeight = maxHeight
        )
        return try {
            val compact = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.RGB_565)
            val canvas = Canvas(compact)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(src, null, Rect(0, 0, targetW, targetH), paint)
            compact
        } catch (_: Throwable) {
            src
        }
    }

    private fun render(): Bitmap {
        val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, HEIGHT.toFloat(),
                intArrayOf(0xFF070B22.toInt(), 0xFF070618.toInt(), 0xFF020205.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), basePaint)

        val addPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
        for (n in NAPPES) {
            val a0 = (n.alpha * 255f).toInt().coerceIn(0, 255)
            val aMid = (n.alpha * 0.5f * 255f).toInt().coerceIn(0, 255)
            val c0 = Color.argb(a0, n.r, n.g, n.b)
            val cMid = Color.argb(aMid, n.r, n.g, n.b)
            val cEnd = Color.argb(0, n.r, n.g, n.b)
            addPaint.shader = RadialGradient(
                0f, 0f, n.ry,
                intArrayOf(c0, cMid, cEnd),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.save()
            canvas.translate(n.x, n.y)
            canvas.rotate(n.rotDeg)
            canvas.scale(n.rx / n.ry, 1f)
            canvas.drawRect(-n.ry, -n.ry, n.ry, n.ry, addPaint)
            canvas.restore()
        }

        val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, HEIGHT * 0.55f, 0f, HEIGHT.toFloat(),
                Color.TRANSPARENT,
                Color.argb(179, 0, 0, 0),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, HEIGHT * 0.55f, WIDTH.toFloat(), HEIGHT.toFloat(), fadePaint)

        // Grain monochrome ±5/255 (anti-banding OLED) par xorshift32 déterministe
        val pixels = IntArray(WIDTH * HEIGHT)
        bmp.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        var s = 0x9E3779B9.toInt()
        for (i in pixels.indices) {
            s = s xor (s shl 13)
            s = s xor (s ushr 17)
            s = s xor (s shl 5)
            val u = (s.toLong() and 0xFFFFFFFFL) / 4294967296.0
            val n = ((u - 0.5) * 10.0).toInt()
            val px = pixels[i]
            val r = (((px ushr 16) and 0xFF) + n).coerceIn(0, 255)
            val g = (((px ushr 8) and 0xFF) + n).coerceIn(0, 255)
            val b = ((px and 0xFF) + n).coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        bmp.setPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        return bmp
    }
}
