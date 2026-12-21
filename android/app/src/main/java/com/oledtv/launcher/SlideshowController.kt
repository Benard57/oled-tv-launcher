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
        val idx = INTERVALS_SEC.indexOf(currentSec).let { if (it < 0) 1 else it }
        val nextIdx = if (wrap) {
            ((idx + delta) % INTERVALS_SEC.size + INTERVALS_SEC.size) % INTERVALS_SEC.size
        } else {
            (idx + delta).coerceIn(0, INTERVALS_SEC.lastIndex)
        }
        return INTERVALS_SEC[nextIdx]
    }
}

/**
 * Gère l'affichage multi-images avec transition en fondu enchaîné doux (1,2 s) sur bgImage / bgImageNext.
 * Décodage hors thread UI (RGB_565 + inSampleSize = 2) pour rester sous ~4 Mo / image.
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
        photos = latest
        if (resetIndex || currentIndex >= photos.size) {
            currentIndex = 0
        }
        active = true
        bgImage.visibility = View.VISIBLE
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
        executor.execute {
            val bmp = decodeScaled(file) ?: return@execute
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
                    bgImage.setImageBitmap(bmp)
                    if (UiMotion.reducedMotion) {
                        bgImage.alpha = 1f
                        bgImage.scaleX = 1f
                        bgImage.scaleY = 1f
                    } else {
                        bgImage.alpha = 0f
                        bgImage.scaleX = 1.015f
                        bgImage.scaleY = 1.015f
                        bgImage.animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(420L)
                            .setInterpolator(android.view.animation.PathInterpolator(0.23f, 1f, 0.32f, 1f))
                            .start()
                    }
                    if (prev != null && prev !== bmp) recycleBitmap(prev)
                } else {
                    bgImageNext.animate().cancel()
                    recycleBitmap(transitionBitmap)
                    transitionBitmap = bmp
                    bgImageNext.setImageBitmap(bmp)
                    bgImageNext.alpha = 0f
                    bgImageNext.scaleX = 1.018f
                    bgImageNext.scaleY = 1.018f
                    bgImageNext.visibility = View.VISIBLE
                    bgImageNext.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(CROSSFADE_MS)
                        .setInterpolator(android.view.animation.PathInterpolator(0.25f, 0.9f, 0.3f, 1f))
                        .withEndAction {
                            if (!active || gen != loadGeneration) return@withEndAction
                            val prev = currentBitmap
                            currentBitmap = bmp
                            transitionBitmap = null
                            bgImage.setImageBitmap(bmp)
                            bgImageNext.visibility = View.GONE
                            bgImageNext.alpha = 0f
                            bgImageNext.scaleX = 1f
                            bgImageNext.scaleY = 1f
                            bgImageNext.setImageDrawable(null)
                            if (prev != null && prev !== bmp) recycleBitmap(prev)
                        }
                        .start()
                }
            }
        }
    }

    private fun decodeScaled(file: File): Bitmap? {
        if (!file.exists()) return null
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inSampleSize = 2 // 1920x1080 sur dalle UI TV (~4 Mo au lieu de ~16 Mo)
        }
        return runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
    }

    private fun recycleBitmap(bmp: Bitmap?) {
        if (bmp != null && !bmp.isRecycled) {
            runCatching { bmp.recycle() }
        }
    }
}
