package com.oledtv.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.util.Log
import android.view.View
import android.widget.ImageView
import java.io.File
import java.util.concurrent.ExecutorService
import kotlin.random.Random

/**
 * Calculs purs (testables) pour la cadence et l'ordre du diaporama photo.
 */
object SlideshowOrderMath {

    /**
     * Génère l'ordre d'un cycle de [count] photos :
     * - Si [shuffle] = false : ordre séquentiel exact `0, 1, ..., count - 1`.
     * - Si [shuffle] = true : permutation `shuffled(rng)` garantissant que chaque photo
     *   apparaît une fois par cycle et que la première photo du cycle n'est jamais
     *   identique à [previousLastIndex] (pour count >= 2).
     */
    fun buildCycleOrder(
        count: Int,
        shuffle: Boolean,
        previousLastIndex: Int? = null,
        rng: Random = Random.Default
    ): List<Int> {
        if (count <= 0) return emptyList()
        if (count == 1) return listOf(0)
        if (!shuffle) return (0 until count).toList()

        val cycle = (0 until count).toMutableList()
        cycle.shuffle(rng)
        if (previousLastIndex != null && cycle[0] == previousLastIndex) {
            val swapIdx = 1 + rng.nextInt(count - 1)
            val tmp = cycle[0]
            cycle[0] = cycle[swapIdx]
            cycle[swapIdx] = tmp
        }
        return cycle
    }
}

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

    const val MAX_DECODE_WIDTH = 1920
    const val MAX_DECODE_HEIGHT = 1080

    fun capTargetDimensions(
        reqWidth: Int,
        reqHeight: Int,
        maxWidth: Int = MAX_DECODE_WIDTH,
        maxHeight: Int = MAX_DECODE_HEIGHT
    ): Pair<Int, Int> {
        val w = reqWidth.coerceIn(1, maxWidth.coerceAtLeast(1))
        val h = reqHeight.coerceIn(1, maxHeight.coerceAtLeast(1))
        return w to h
    }

    fun computeCappedDimensions(
        srcWidth: Int,
        srcHeight: Int,
        maxWidth: Int = MAX_DECODE_WIDTH,
        maxHeight: Int = MAX_DECODE_HEIGHT
    ): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0 || maxWidth <= 0 || maxHeight <= 0) {
            return maxWidth.coerceAtLeast(1) to maxHeight.coerceAtLeast(1)
        }
        if (srcWidth <= maxWidth && srcHeight <= maxHeight) {
            return srcWidth to srcHeight
        }
        val scale = minOf(maxWidth.toFloat() / srcWidth, maxHeight.toFloat() / srcHeight)
        val outW = (srcWidth * scale).toInt().coerceAtLeast(1)
        val outH = (srcHeight * scale).toInt().coerceAtLeast(1)
        return outW to outH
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

    /** Plafonné en RGB_565 (2 octets/px, ~4 Mo en 1080p) sur toutes les variantes pour limiter le Native Heap. */
    fun shouldUseHighBitDepth(@Suppress("UNUSED_PARAMETER") oledFeaturesEnabled: Boolean): Boolean = false
}

/**
 * Gère l'affichage multi-images avec transition en fondu enchaîné doux (1,2 s) sur bgImage / bgImageNext.
 * Décodage hors thread UI plafonné à 1080p (1920x1080) en RGB_565 pour minimiser le Native Heap.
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
    private var order: List<Int> = emptyList()
    private var orderPos = 0
    private var lastShuffleMode = false
    private val rng = Random(System.nanoTime())
    private var currentBitmap: Bitmap? = null
    private var transitionBitmap: Bitmap? = null
    private var loadGeneration = 0
    private var loadingInFlight = false

    var onTopLuminanceChanged: ((Float) -> Unit)? = null
    var onHeaderLuminanceChanged: ((HeaderLuminance) -> Unit)? = null

    private val advanceRunnable = object : Runnable {
        override fun run() {
            if (!active) return
            val list = photos
            if (list.size <= 1) return
            val shuffle = prefs.slideshowShuffle
            if (order.size != list.size || shuffle != lastShuffleMode) {
                rebuildOrderKeepingCurrent(list.size, shuffle)
            }
            orderPos++
            if (orderPos >= order.size) {
                val prevLast = order.lastOrNull() ?: currentIndex
                order = SlideshowOrderMath.buildCycleOrder(
                    count = list.size,
                    shuffle = shuffle,
                    previousLastIndex = prevLast,
                    rng = rng
                )
                lastShuffleMode = shuffle
                orderPos = 0
            }
            currentIndex = order[orderPos]
            showPhotoAt(currentIndex, crossfade = true)
            scheduleNext()
        }
    }

    private fun rebuildOrderKeepingCurrent(count: Int, shuffle: Boolean) {
        lastShuffleMode = shuffle
        if (count <= 0) {
            order = emptyList()
            orderPos = 0
            currentIndex = 0
            return
        }
        val safeCur = currentIndex.coerceIn(0, count - 1)
        if (!shuffle) {
            order = SlideshowOrderMath.buildCycleOrder(count, shuffle = false)
            orderPos = safeCur
        } else {
            val rest = SlideshowOrderMath.buildCycleOrder(
                count = count,
                shuffle = true,
                previousLastIndex = safeCur,
                rng = rng
            ).filter { it != safeCur }
            order = listOf(safeCur) + rest
            orderPos = 0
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
        if (active && !resetIndex && latest == photos) {
            val bmp = currentBitmap
            if (bmp != null && !bmp.isRecycled) {
                bgImage.animate().cancel()
                bgImage.alpha = 1f
                bgImage.visibility = View.VISIBLE
                bgImage.scaleType = ImageView.ScaleType.CENTER_CROP
                bgImage.scaleX = 1f
                bgImage.scaleY = 1f
                bgImage.translationX = 0f
                bgImage.translationY = 0f
                bgImage.setImageBitmap(bmp)
                scheduleNext()
                return true
            }
            if (loadingInFlight) {
                bgImage.visibility = View.VISIBLE
                return true
            }
        }
        photos = latest
        val shuffle = prefs.slideshowShuffle
        if (resetIndex || currentIndex >= photos.size || order.size != photos.size || shuffle != lastShuffleMode) {
            order = SlideshowOrderMath.buildCycleOrder(
                count = photos.size,
                shuffle = shuffle,
                previousLastIndex = if (resetIndex) null else currentIndex.takeIf { it in photos.indices },
                rng = rng
            )
            lastShuffleMode = shuffle
            orderPos = 0
            currentIndex = order.firstOrNull() ?: 0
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

    fun onShuffleChanged() {
        if (!active || photos.isEmpty()) return
        rebuildOrderKeepingCurrent(photos.size, prefs.slideshowShuffle)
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
        loadingInFlight = false
        loadGeneration++
        mainHandler.removeCallbacks(advanceRunnable)
        bgImage.animate().cancel()
        bgImage.alpha = 1f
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
        loadingInFlight = true
        val dm = context.resources.displayMetrics
        val (reqW, reqH) = SlideshowMath.capTargetDimensions(
            reqWidth = maxOf(bgImage.width, dm.widthPixels),
            reqHeight = maxOf(bgImage.height, dm.heightPixels)
        )
        executor.execute {
            val bmp = decodeScaled(file, reqW, reqH)
            if (bmp == null) {
                Log.w("Slideshow", "decodeScaled returned null for ${file.name} (${file.length()} bytes)")
                mainHandler.post {
                    if (gen == loadGeneration) {
                        loadingInFlight = false
                    }
                }
                return@execute
            }
            val headerLum = WallpaperReadability.sampleHeaderLuminance(bmp)
            mainHandler.post {
                if (!active || gen != loadGeneration) {
                    recycleBitmap(bmp)
                    return@post
                }
                loadingInFlight = false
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
                    bgImage.visibility = View.VISIBLE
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

        val (cappedW, cappedH) = SlideshowMath.capTargetDimensions(reqW, reqH)
        val sampleSize = SlideshowMath.calculateInSampleSize(bounds.outWidth, bounds.outHeight, cappedW, cappedH)
        val preferredConfig = if (SlideshowMath.shouldUseHighBitDepth(FlavorConfig.ENABLE_OLED_FEATURES)) {
            Bitmap.Config.ARGB_8888
        } else {
            Bitmap.Config.RGB_565
        }
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = preferredConfig
            inSampleSize = sampleSize
        }
        var decoded = try {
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
        // Fallback ARGB_8888 si le codec natif échoue sur RGB_565 (ex. certains JPEG/PNG/WebP)
        if (decoded == null && preferredConfig == Bitmap.Config.RGB_565) {
            val argbOpts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = sampleSize
            }
            decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath, argbOpts) }.getOrNull()
        }
        val validDecoded = decoded ?: return null

        val needsResize = validDecoded.width > cappedW || validDecoded.height > cappedH
        val needsConfigDowncast = preferredConfig == Bitmap.Config.RGB_565 &&
            validDecoded.config != Bitmap.Config.RGB_565
        if (!needsResize && !needsConfigDowncast) {
            return validDecoded
        }

        val (targetW, targetH) = SlideshowMath.computeCappedDimensions(
            srcWidth = validDecoded.width,
            srcHeight = validDecoded.height,
            maxWidth = cappedW,
            maxHeight = cappedH
        )
        return try {
            val compact = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.RGB_565)
            val canvas = Canvas(compact)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(validDecoded, null, Rect(0, 0, targetW, targetH), paint)
            recycleBitmap(validDecoded)
            compact
        } catch (_: Throwable) {
            validDecoded
        }
    }

    private fun recycleBitmap(bmp: Bitmap?) {
        if (bmp != null && !bmp.isRecycled) {
            runCatching { bmp.recycle() }
        }
    }
}
