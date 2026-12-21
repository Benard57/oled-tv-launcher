package com.oledtv.launcher

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Calculs purs (testables hors Android) pour la détection de luminance
 * de la zone supérieure d'un fond d'écran et le choix du thème de contraste.
 */
object WallpaperReadabilityMath {
    const val LIGHT_TOP_THRESHOLD = 0.58f
    const val LIGHT_WEATHER_THRESHOLD = 0.52f

    /** Luminance relative perceptuelle (Rec. 709) dans [0f..1f]. */
    fun relativeLuminance(r: Int, g: Int, b: Int): Float {
        val rc = r.coerceIn(0, 255)
        val gc = g.coerceIn(0, 255)
        val bc = b.coerceIn(0, 255)
        return (0.2126f * rc + 0.7152f * gc + 0.0722f * bc) / 255f
    }

    /** Luminance moyenne d'un tableau de pixels ARGB (0xAARRGGBB). */
    fun averageLuminance(argbPixels: IntArray): Float {
        if (argbPixels.isEmpty()) return 0f
        var sum = 0.0
        for (px in argbPixels) {
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            sum += relativeLuminance(r, g, b)
        }
        return (sum / argbPixels.size).toFloat().coerceIn(0f, 1f)
    }

    fun isLightSurface(averageLuminance: Float): Boolean =
        averageLuminance >= LIGHT_TOP_THRESHOLD

    fun isLightWeatherSurface(topRightLuminance: Float): Boolean =
        topRightLuminance >= LIGHT_WEATHER_THRESHOLD
}

data class HeaderLuminance(
    val topOverall: Float,
    val topLeft: Float,
    val topRight: Float
)

object WallpaperReadability {
    private const val SAMPLE_COLS = 24
    private const val SAMPLE_ROWS = 8
    private const val TOP_BAND_RATIO = 0.22f
    private const val TOP_RIGHT_BAND_RATIO = 0.25f

    /**
     * Échantillonne rapidement la bande supérieure (22 % du haut) du Bitmap
     * pour évaluer la luminance sous l'horloge et la météo (< 0,3 ms).
     */
    fun sampleTopLuminance(bitmap: Bitmap): Float =
        sampleRegionLuminance(bitmap, 0f, 1f, 0f, TOP_BAND_RATIO)

    /**
     * Échantillonne la zone haut-droite (45 % droite, 25 % haut) spécifiquement sous le widget météo.
     */
    fun sampleTopRightLuminance(bitmap: Bitmap): Float =
        sampleRegionLuminance(bitmap, 0.55f, 1f, 0f, TOP_RIGHT_BAND_RATIO)

    /**
     * Échantillonne la bande supérieure globale, haut-gauche (horloge) et haut-droite (météo).
     */
    fun sampleHeaderLuminance(bitmap: Bitmap): HeaderLuminance = HeaderLuminance(
        topOverall = sampleRegionLuminance(bitmap, 0f, 1f, 0f, TOP_BAND_RATIO),
        topLeft = sampleRegionLuminance(bitmap, 0f, 0.45f, 0f, TOP_RIGHT_BAND_RATIO),
        topRight = sampleRegionLuminance(bitmap, 0.55f, 1f, 0f, TOP_RIGHT_BAND_RATIO)
    )

    private fun sampleRegionLuminance(
        bitmap: Bitmap,
        xStartRatio: Float,
        xEndRatio: Float,
        yStartRatio: Float,
        yEndRatio: Float
    ): Float {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return 0f
        val w = bitmap.width
        val h = bitmap.height
        val x0 = (w * xStartRatio).toInt().coerceIn(0, w - 1)
        val x1 = (w * xEndRatio).toInt().coerceIn(x0 + 1, w)
        val y0 = (h * yStartRatio).toInt().coerceIn(0, h - 1)
        val y1 = (h * yEndRatio).toInt().coerceIn(y0 + 1, h)
        val regionW = (x1 - x0).coerceAtLeast(1)
        val regionH = (y1 - y0).coerceAtLeast(1)
        val samples = IntArray(SAMPLE_COLS * SAMPLE_ROWS)
        var idx = 0
        for (row in 0 until SAMPLE_ROWS) {
            val y = (y0 + ((row + 0.5f) * regionH / SAMPLE_ROWS).toInt()).coerceIn(0, h - 1)
            for (col in 0 until SAMPLE_COLS) {
                val x = (x0 + ((col + 0.5f) * regionW / SAMPLE_COLS).toInt()).coerceIn(0, w - 1)
                samples[idx++] = bitmap.getPixel(x, y)
            }
        }
        return WallpaperReadabilityMath.averageLuminance(samples)
    }

    /**
     * Extrait une couleur de fond dominante et harmonieuse depuis un Bitmap d'icône carrée
     * (privilégie les pixels opaques en bordure, sinon la couleur saturée/moyenne).
     */
    fun extractDominantIconColor(bitmap: Bitmap): Int? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val w = bitmap.width
        val h = bitmap.height
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0L

        // 1. Échantillonnage des bords (souvent la vraie couleur de fond de l'icône)
        for (x in 0 until w) {
            for (y in intArrayOf(0, 1.coerceAtMost(h - 1), (h - 2).coerceAtLeast(0), h - 1)) {
                val px = bitmap.getPixel(x, y)
                if (Color.alpha(px) >= 200) {
                    rSum += Color.red(px)
                    gSum += Color.green(px)
                    bSum += Color.blue(px)
                    count++
                }
            }
        }
        for (y in 0 until h) {
            for (x in intArrayOf(0, 1.coerceAtMost(w - 1), (w - 2).coerceAtLeast(0), w - 1)) {
                val px = bitmap.getPixel(x, y)
                if (Color.alpha(px) >= 200) {
                    rSum += Color.red(px)
                    gSum += Color.green(px)
                    bSum += Color.blue(px)
                    count++
                }
            }
        }

        // 2. Fallback sur tous les pixels opaques si l'icône a des bords transparents
        if (count < 8) {
            rSum = 0L; gSum = 0L; bSum = 0L; count = 0L
            for (y in 0 until h step 2) {
                for (x in 0 until w step 2) {
                    val px = bitmap.getPixel(x, y)
                    if (Color.alpha(px) >= 180) {
                        rSum += Color.red(px)
                        gSum += Color.green(px)
                        bSum += Color.blue(px)
                        count++
                    }
                }
            }
        }

        if (count == 0L) return null
        val r = (rSum / count).toInt().coerceIn(0, 255)
        val g = (gSum / count).toInt().coerceIn(0, 255)
        val b = (bSum / count).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
