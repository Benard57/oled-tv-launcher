package com.oledtv.launcher

import android.content.Context
import android.graphics.Canvas
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/**
 * Overlay Canvas ultra-léger pour effets saisonniers (Hiver, Printemps, Été, Automne) et Météo live.
 * Met automatiquement l'animation en pause quand le Mode Performance est actif, hors effet,
 * ou quand l'activité passe en arrière-plan.
 */
class SeasonalOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var effectsEnabled = true
    private var hostActive = false
    private var activeEffectKey: String = "none"
    private var effect: SeasonalEffect? = null
    private var winterProfile: WinterRenderProfile = SeasonalPerfProfile.FULL_WINTER_PROFILE

    private var homeContainerRef: View? = null
    private var tileRows: List<ViewGroup> = emptyList()

    // Buffers pré-alloués (zéro allocation par frame)
    private val maxTargets = 24
    private val tileTargets = Array(maxTargets) { SnowTileTarget() }
    private var activeTileCount = 0
    private val overlayLoc = IntArray(2)
    private val tileLoc = IntArray(2)

    private var running = false
    private var lastFrameMs = 0L

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val winterEffect = effect as? WinterSnowEffect
            val frameDelayMs = if (winterEffect != null) {
                winterProfile.frameIntervalMs
            } else {
                SeasonalPerfProfile.FULL_FRAME_INTERVAL_MS
            }
            val now = SystemClock.uptimeMillis()
            val dtMs = if (lastFrameMs == 0L) frameDelayMs else (now - lastFrameMs).coerceIn(1L, 100L)
            lastFrameMs = now
            if (winterEffect != null && !winterEffect.lightMode) {
                refreshVisibleTileTargets()
            } else {
                activeTileCount = 0
            }
            effect?.update(dtMs / 1000f, width, height, tileTargets, activeTileCount)
            invalidate()
            // Mode complet : ~30–40 fps ; Mode Hiver Léger (GPU <= 4/9) : ~24–30 fps sans freiner le D-pad 60 fps
            postOnAnimationDelayed(this, frameDelayMs)
        }
    }

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setTileSources(homeContainer: View, vararg rows: ViewGroup) {
        homeContainerRef = homeContainer
        tileRows = rows.toList()
    }

    fun configure(
        enabled: Boolean,
        effectMode: String = LauncherPrefsDefaults.SEASONAL_EFFECT_MODE,
        performanceMode: Boolean = false,
        liveWeatherCode: Int? = null,
        garlandEnabled: Boolean = true,
        gpuPerfScore: Int = DevicePerfScorer.MAX_SCORE,
        pureBackgroundActive: Boolean = false,
        snowOnlyOnPureBg: Boolean = SeasonalPerfProfile.isLowGpuScore(gpuPerfScore)
    ) {
        val allowedNow = SeasonalPerfProfile.shouldRenderOverlay(
            effectsEnabled = enabled,
            performanceMode = performanceMode,
            snowOnlyOnPureBg = snowOnlyOnPureBg,
            pureBackgroundActive = pureBackgroundActive
        )
        val nextKey = if (!allowedNow) {
            "none"
        } else {
            SeasonalCatalog.resolveActiveEffectKey(
                effectMode = effectMode,
                performanceMode = false,
                liveWeatherCode = liveWeatherCode
            )
        }

        val nextProfile = SeasonalPerfProfile.resolveWinterProfile(gpuPerfScore)
        val keyChanged = nextKey != activeEffectKey
        val winterProfileChanged = nextProfile.lightMode != winterProfile.lightMode &&
            (nextKey == "season:winter" || nextKey == "weather:snow")
        effectsEnabled = allowedNow && nextKey != "none"
        activeEffectKey = nextKey
        winterProfile = nextProfile

        if (keyChanged || winterProfileChanged) {
            effect?.release()
            effect = SeasonalCatalog.createEffectForKey(nextKey, gpuPerfScore)
            if (width > 0 && height > 0) {
                effect?.init(width, height, resources.displayMetrics.density)
            }
        }
        (effect as? WinterSnowEffect)?.garlandEnabled = garlandEnabled && nextKey == "season:winter"
        updateRunningState()
    }

    fun setHostActive(active: Boolean) {
        hostActive = active
        updateRunningState()
    }

    /**
     * Libère les sprites Bitmap saisonniers en arrière-plan / pression mémoire.
     * Rechargés automatiquement au prochain configure() / onResume().
     */
    fun releaseResources() {
        stopLoop()
        effect?.release()
        effect = null
        activeEffectKey = "none"
        visibility = GONE
    }

    fun resetParticles() {
        if (width > 0 && height > 0) {
            effect?.resetFromTop(width, height)
            lastFrameMs = 0L
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            effect?.init(w, h, resources.displayMetrics.density)
        }
        updateRunningState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (width > 0 && height > 0) {
            effect?.init(width, height, resources.displayMetrics.density)
        }
        updateRunningState()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopLoop()
        effect?.release()
    }

    private fun updateRunningState() {
        val shouldRun = effectsEnabled && hostActive && effect != null && isAttachedToWindow && width > 0 && height > 0
        visibility = if (effectsEnabled && effect != null) VISIBLE else GONE
        if (shouldRun && !running) {
            running = true
            lastFrameMs = 0L
            postOnAnimation(frameRunnable)
        } else if (!shouldRun && running) {
            stopLoop()
        }
    }

    private fun stopLoop() {
        running = false
        removeCallbacks(frameRunnable)
    }

    private fun refreshVisibleTileTargets() {
        val home = homeContainerRef
        if (home == null || home.visibility != VISIBLE || home.alpha < 0.08f) {
            activeTileCount = 0
            return
        }

        getLocationInWindow(overlayLoc)
        val ox = overlayLoc[0].toFloat()
        val oy = overlayLoc[1].toFloat()
        val cornerPx = 11f * resources.displayMetrics.density

        var count = 0
        for (rowIdx in tileRows.indices) {
            val row = tileRows[rowIdx]
            if (row.visibility != VISIBLE) continue
            val sectionAlpha = ((row.parent as? View)?.parent as? View)?.alpha ?: 1f
            if (sectionAlpha < 0.15f) continue
            for (i in 0 until row.childCount) {
                if (count >= maxTargets) break
                val child = row.getChildAt(i)
                if (child.visibility != VISIBLE) continue
                val box = child.findViewById<View>(R.id.tileBox) ?: continue
                if (box.width <= 0 || box.height <= 0) continue

                box.getLocationInWindow(tileLoc)
                val scaledW = box.width * box.scaleX
                val scaledH = box.height * box.scaleY
                val left = tileLoc[0].toFloat() - ox
                val top = tileLoc[1].toFloat() - oy
                val right = left + scaledW
                val bottom = top + scaledH

                // Ignorer les tuiles entièrement hors écran (scroll horizontal)
                if (right <= 0f || left >= width.toFloat()) continue

                val target = tileTargets[count]
                target.left = left
                target.top = top
                target.right = right
                target.bottom = bottom
                target.cornerRadius = cornerPx * box.scaleX
                target.seed = rowIdx * 31 + i + 7
                count++
            }
        }
        activeTileCount = count
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!effectsEnabled) return
        effect?.draw(canvas, tileTargets, activeTileCount)
    }
}
