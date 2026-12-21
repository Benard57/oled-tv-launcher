package com.oledtv.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.view.View
import android.widget.ImageView
import java.io.File
import java.util.concurrent.ExecutorService

/**
 * Calculs purs (testables) pour la cadence du diaporama photo.
 */
object SlideshowMath {
    val INTERVALS_SEC = LauncherPrefs.SLIDESHOW_INTERVALS_SEC

    fun formatInterval(seconds: Int): String = when {
        seconds < 60 -> "$seconds s"
        seconds % 60 == 0 -> "${seconds / 60} min"
        else -> "$seconds s"
    }

    fun stepInterval(currentSec: Int, delta: Int, wrap: Boolean): Int {
        val defaultIdx = INTERVALS_SEC.indexOf(LauncherPrefs.DEFAULT_SLIDESHOW_INTERVAL_SEC).coerceAtLeast(0)
        val idx = INTERVALS_SEC.indexOf(currentSec).let { if (it < 0) defaultIdx else it }
        val nextIdx = if (wrap) {
            ((idx + delta) % INTERVALS_SEC.size + INTERVALS_SEC.size) % INTERVALS_SEC.size
        } else {
            (idx + delta).coerceIn(0, INTERVALS_SEC.lastIndex)
        }
        return INTERVALS_SEC[nextIdx]
    }

    fun canDecrement(currentSec: Int): Boolean = INTERVALS_SEC.indexOf(currentSec) > 0

    fun canIncrement(currentSec: Int): Boolean =
        INTERVALS_SEC.indexOf(currentSec).let { it in 0 until INTERVALS_SEC.lastIndex }

    fun arrowBounds(values: IntArray, currentValue: Int): Pair<Boolean, Boolean> {
        val idx = values.indexOf(currentValue)
        if (idx < 0) return false to false
        return (idx > 0) to (idx < values.lastIndex)
    }

    fun calculateInSampleSize(srcWidth: Int, srcHeight: Int, reqWidth: Int, reqHeight: Int): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || reqWidth <= 0 || reqHeight <= 0) return 1
        var inSampleSize = 1
        while ((srcWidth / (inSampleSize * 2)) >= reqWidth &&
            (srcHeight / (inSampleSize * 2)) >= reqHeight
        ) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    fun shouldUseHighBitDepth(oledFeaturesEnabled: Boolean): Boolean = oledFeaturesEnabled
}

/**
 * Gère l'affichage multi-images avec transition en fondu enchaîné doux (1,2 s) sur bgImage / bgImageNext.
 * Décodage hors thread UI adapté à la résolution de l'écran (ARGB_8888 sur OLED, RGB_565 sur TV).
 */
class SlideshowController(
    private val context: Context,
    private val prefs: LauncherPrefs,
    private val bgImage: ImageView,
    private val bgImageNext: ImageView,
    private val mainHandler: Handler,
    private val executor: ExecutorService
) {

    companion object {
        private const val CROSSFADE_MS = 1200L
    }

    private var active = false
    private var photos: List<File> = emptyList()
    private var currentIndex = 0
    private var currentBitmap: Bitmap? = null
    private var transitionBitmap: Bitmap? = null
    private var loadGeneration = 0

    var onTopLuminanceChanged: ((Float) -> Unit)? = null
    var onHeaderLuminanceChanged: ((HeaderLuminance) -> Unit)? = null

    private val advanceRunnable = object : Runnable {
        override fun run() {
            if (!active) return
            val list = photos
            if (list.size <= 1) return
            currentIndex = (currentIndex + 1) % list.size
            showPhotoAt(currentIndex, crossfade = true)
            scheduleNext()
        }
    }

    fun isRunning(): Boolean = active

    fun currentPhotoCount(): Int = prefs.slideshowPhotoFiles(context).size

    /**
     * Démarre ou actualise le diaporama sur les photos importées.
     * Retourne true si au moins une photo est disponible.
     */
    fun start(resetIndex: Boolean = false): Boolean {
        val latest = prefs.slideshowPhotoFiles(context)
        if (latest.isEmpty()) {
            stop(clearViews = false)
            return false
        }
        if (active && !resetIndex && latest == photos && currentBitmap != null && !currentBitmap!!.isRecycled) {
            bgImage.visibility = View.VISIBLE
            bgImage.scaleType = ImageView.ScaleType.CENTER_CROP
            bgImage.scaleX = 1f
            bgImage.scaleY = 1f
            bgImage.translationX = 0f
            bgImage.translationY = 0f
            scheduleNext()
            return true
        }
        photos = latest
        if (resetIndex || currentIndex >= photos.size) {
            currentIndex = 0
        }
        active = true
        bgImage.visibility = View.VISIBLE
        bgImage.scaleType = ImageView.ScaleType.CENTER_CROP
        showPhotoAt(currentIndex, crossfade = false)
        scheduleNext()
        return true
    }

    fun onIntervalChanged() {
        if (!active) return
        scheduleNext()
    }

    fun pause() {
        mainHandler.removeCallbacks(advanceRunnable)
    }

    fun resume() {
        if (active && photos.size > 1) {
            scheduleNext()
        }
    }

    fun stop(clearViews: Boolean = false) {
        active = false
        loadGeneration++
        mainHandler.removeCallbacks(advanceRunnable)
        bgImageNext.animate().cancel()
        bgImageNext.visibility = View.GONE
        bgImageNext.alpha = 0f
        bgImageNext.setImageDrawable(null)
        recycleBitmap(transitionBitmap)
        transitionBitmap = null
        if (clearViews) {
            bgImage.setImageDrawable(null)
            recycleBitmap(currentBitmap)
            currentBitmap = null
        }
    }

    fun release() {
        stop(clearViews = true)
    }

    private fun scheduleNext() {
        mainHandler.removeCallbacks(advanceRunnable)
        if (!active || photos.size <= 1) return
        val delayMs = prefs.slideshowIntervalSec * 1000L
        mainHandler.postDelayed(advanceRunnable, delayMs)
    }

    private fun showPhotoAt(index: Int, crossfade: Boolean) {
        val file = photos.getOrNull(index) ?: return
        val gen = ++loadGeneration
        val dm = context.resources.displayMetrics
        val reqW = maxOf(bgImage.width, dm.widthPixels).coerceAtLeast(1)
        val reqH = maxOf(bgImage.height, dm.heightPixels).coerceAtLeast(1)
        executor.execute {
            val bmp = decodeScaled(file, reqW, reqH) ?: return@execute
            val headerLum = WallpaperReadability.sampleHeaderLuminance(bmp)
            mainHandler.post {
                if (!active || gen != loadGeneration) {
                    recycleBitmap(bmp)
                    return@post
                }
                onTopLuminanceChanged?.invoke(headerLum.topOverall)
                onHeaderLuminanceChanged?.invoke(headerLum)
                if (!crossfade || currentBitmap == null || UiMotion.reducedMotion) {
                    bgImageNext.animate().cancel()
                    bgImageNext.visibility = View.GONE
                    bgImageNext.alpha = 0f
                    bgImageNext.setImageDrawable(null)
                    recycleBitmap(transitionBitmap)
                    transitionBitmap = null
                    val prev = currentBitmap
                    currentBitmap = bmp
                    bgImage.animate().cancel()
                    bgImage.scaleType = ImageView.ScaleType.CENTER_CROP
                    bgImage.scaleX = 1f
                    bgImage.scaleY = 1f
                    bgImage.translationX = 0f
                    bgImage.translationY = 0f
                    bgImage.setImageBitmap(bmp)
                    if (UiMotion.reducedMotion) {
                        bgImage.alpha = 1f
                    } else {
                        bgImage.alpha = 0f
                        bgImage.animate()
                            .alpha(1f)
                            .setDuration(320L)
                            .setInterpolator(UiMotion.EASE_OUT)
                            .start()
                    }
                    if (prev != null && prev !== bmp) recycleBitmap(prev)
                } else {
                    bgImageNext.animate().cancel()
                    recycleBitmap(transitionBitmap)
                    transitionBitmap = bmp
                    bgImageNext.scaleType = ImageView.ScaleType.CENTER_CROP
                    bgImageNext.scaleX = 1f
                    bgImageNext.scaleY = 1f
                    bgImageNext.translationX = 0f
                    bgImageNext.translationY = 0f
                    bgImageNext.setImageBitmap(bmp)
                    bgImageNext.alpha = 0f
                    bgImageNext.visibility = View.VISIBLE
                    bgImageNext.animate()
                        .alpha(1f)
                        .setDuration(CROSSFADE_MS)
                        .setInterpolator(UiMotion.EASE_OUT)
                        .withEndAction {
                            if (!active || gen != loadGeneration) return@withEndAction
                            val prev = currentBitmap
                            currentBitmap = bmp
                            transitionBitmap = null
                            bgImage.scaleType = ImageView.ScaleType.CENTER_CROP
                            bgImage.scaleX = 1f
                            bgImage.scaleY = 1f
                            bgImage.translationX = 0f
                            bgImage.translationY = 0f
                            bgImage.setImageBitmap(bmp)
                            bgImageNext.visibility = View.GONE
                            bgImageNext.alpha = 0f
                            bgImageNext.setImageDrawable(null)
                            if (prev != null && prev !== bmp) recycleBitmap(prev)
                        }
                        .start()
                }
            }
        }
    }

    private fun decodeScaled(file: File, reqW: Int, reqH: Int): Bitmap? {
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sampleSize = SlideshowMath.calculateInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
        val preferredConfig = if (SlideshowMath.shouldUseHighBitDepth(FlavorConfig.ENABLE_OLED_FEATURES)) {
            Bitmap.Config.ARGB_8888
        } else {
            Bitmap.Config.RGB_565
        }
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = preferredConfig
            inSampleSize = sampleSize
        }
        return try {
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (_: OutOfMemoryError) {
            val fallbackOpts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
                inSampleSize = (sampleSize * 2).coerceAtLeast(2)
            }
            runCatching { BitmapFactory.decodeFile(file.absolutePath, fallbackOpts) }.getOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    private fun recycleBitmap(bmp: Bitmap?) {
        if (bmp != null && !bmp.isRecycled) {
            runCatching { bmp.recycle() }
        }
    }
}
