package com.oledtv.launcher

import android.os.Handler
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Calculs purs de protection anti-burn-in OLED :
 * 1. Pixel shifting léger en orbite Lissajous continue (±6dp X, ±4dp Y) pour l'UI.
 * 2. Respiration et dérive très lente du fond d'écran.
 * 3. Bascule automatique vers le mode « Fond d'écran pur / Diaporama photo » au bout de 5 min (300 s) d'inactivité.
 */
object OledProtectionMath {

    const val AUTO_PURE_MODE_SEC = 300f    // 5 min : bascule auto vers diaporama photo / fond pur OLED
    const val PURE_TRANSITION_SEC = 4f     // Fondu doux de 4 s pour masquer l'UI sans à-coup
    const val PURE_TOGGLE_COOLDOWN_MS = 450L // Anti-rebond > durée d'animation (360 ms) pour éviter tout clignotement

    /** Retourne true si un basculement du mode fond pur est autorisé après le délai anti-rebond. */
    fun canTogglePureMode(
        nowMs: Long,
        lastTransitionMs: Long,
        cooldownMs: Long = PURE_TOGGLE_COOLDOWN_MS
    ): Boolean {
        if (lastTransitionMs <= 0L) return true
        return (nowMs - lastTransitionMs) >= cooldownMs
    }

    /** Retourne true si le mode fond pur manuel peut être activé (réservé à l'édition OLED). */
    fun canEnterManualPureMode(
        oledFeaturesEnabled: Boolean,
        homeVisible: Boolean,
        alreadyPure: Boolean,
        isAnimating: Boolean,
        nowMs: Long,
        lastTransitionMs: Long
    ): Boolean {
        if (!oledFeaturesEnabled || !homeVisible || alreadyPure || isAnimating) return false
        return canTogglePureMode(nowMs, lastTransitionMs)
    }

    const val UI_SHIFT_AMP_X_DP = 6.0f
    const val UI_SHIFT_AMP_Y_DP = 4.0f

    const val BG_SHIFT_AMP_X_DP = 8.0f
    const val BG_SHIFT_AMP_Y_DP = 5.0f

    data class FrameState(
        val uiShiftXDp: Float,
        val uiShiftYDp: Float,
        val bgScale: Float,
        val bgShiftXDp: Float,
        val bgShiftYDp: Float,
        val uiAlpha: Float,
        val isPureMode: Boolean
    )

    fun formatDelay(delaySec: Int): String = when {
        delaySec <= 0 -> "Jamais"
        delaySec % 60 == 0 -> "${delaySec / 60} min"
        else -> "$delaySec s"
    }

    fun stepDelay(currentSec: Int, delta: Int, wrap: Boolean = true): Int {
        val options = LauncherPrefs.OLED_PURE_DELAYS_SEC
        val idx = options.indexOfFirst { it == currentSec }.takeIf { it >= 0 } ?: 1
        val next = if (wrap) {
            ((idx + delta) % options.size + options.size) % options.size
        } else {
            (idx + delta).coerceIn(0, options.lastIndex)
        }
        return options[next]
    }

    fun evaluate(
        elapsedSec: Float,
        idleSec: Float,
        allowAutoPure: Boolean,
        manualPure: Boolean = false,
        autoPureDelaySec: Float = AUTO_PURE_MODE_SEC,
        protectionEnabled: Boolean = true
    ): FrameState {
        if (!protectionEnabled && !manualPure) {
            return FrameState(
                uiShiftXDp = 0f,
                uiShiftYDp = 0f,
                bgScale = 1f,
                bgShiftXDp = 0f,
                bgShiftYDp = 0f,
                uiAlpha = 1f,
                isPureMode = false
            )
        }
        val t = elapsedSec.coerceAtLeast(0f)
        val idle = if (allowAutoPure && protectionEnabled) idleSec.coerceAtLeast(0f) else 0f
        val twoPi = (2.0 * PI).toFloat()

        // 1. Pixel shift en orbite Lissajous (périodes incommensurables 240s / 317s)
        val uiShiftX = if (protectionEnabled) sin((t * twoPi / 240f).toDouble()).toFloat() * UI_SHIFT_AMP_X_DP else 0f
        val uiShiftY = if (protectionEnabled) sin((t * twoPi / 317f).toDouble()).toFloat() * UI_SHIFT_AMP_Y_DP else 0f

        // 2. Respiration douce du fond (scale >= 1.015 pour éviter toute bordure noire pendant la dérive)
        val bgScale = if (protectionEnabled) 1.028f + 0.013f * sin((t * twoPi / 48f).toDouble()).toFloat() else 1f
        val bgShiftX = if (protectionEnabled) -sin((t * twoPi / 55f).toDouble()).toFloat() * BG_SHIFT_AMP_X_DP else 0f
        val bgShiftY = if (protectionEnabled) cos((t * twoPi / 69f).toDouble()).toFloat() * BG_SHIFT_AMP_Y_DP else 0f

        // 3. Mode fond pur / diaporama (manuel ou automatique selon délai OLED configuré)
        val autoEnabled = protectionEnabled && autoPureDelaySec > 0f
        val pureProgress = when {
            manualPure -> 1f
            autoEnabled -> smoothStep(autoPureDelaySec, autoPureDelaySec + PURE_TRANSITION_SEC, idle)
            else -> 0f
        }
        val uiAlpha = (1f - pureProgress).coerceIn(0f, 1f)

        return FrameState(
            uiShiftXDp = uiShiftX,
            uiShiftYDp = uiShiftY,
            bgScale = bgScale,
            bgShiftXDp = bgShiftX,
            bgShiftYDp = bgShiftY,
            uiAlpha = uiAlpha,
            isPureMode = manualPure || (autoEnabled && idle >= autoPureDelaySec)
        )
    }

    /**
     * Retourne true si la respiration/dérive (bgScale/bgShift) doit s'appliquer au fond.
     * Jamais sur les photos importées/diaporama afin de figer strictement scale/bounds en CENTER_CROP.
     */
    fun shouldApplyBackgroundTransform(bgAnimated: Boolean, isPhotoMode: Boolean): Boolean =
        bgAnimated && !isPhotoMode

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val u = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }
}

/**
 * Pilote l'anti-burn-in OLED + mode « Fond d'écran pur / Diaporama photo » dans MainActivity.
 */
class OledProtectionController(
    private val handler: Handler,
    private val density: Float,
    private val bgImage: View,
    private val bgImageNext: View,
    private val bgVeil: View,
    private val ambientBreathing: AmbientBreathingView,
    private val oledDimVeil: View,
    private val homeContainer: View,
    private val clockBlock: View,
    private val weatherContainer: View,
    private val btnGear: View,
    private val appsSection: View,
    private val consolesSection: View,
    private val hintsBar: View,
    private val seasonalOverlay: SeasonalOverlayView,
    private val onPureModeChanged: (Boolean) -> Unit
) {

    private val oledFeaturesEnabled: Boolean = FlavorConfig.ENABLE_OLED_FEATURES
    private var running = false
    private var hostStarted = false
    private var homeVisible = true
    private var bgAnimated = true
    private var isPhotoMode = false
    private var protectionEnabled = oledFeaturesEnabled
    private var performanceMode = false
    private var startUptimeMs = 0L
    private var lastActivityUptimeMs = 0L
    private var manualPureMode = false
    private var pureModeActive = false
    private var isAnimatingPureTransition = false
    private var lastPureTransitionUptimeMs = 0L
    private var autoPureDelaySec: Int = OledProtectionMath.AUTO_PURE_MODE_SEC.toInt()

    fun setAutoPureDelaySeconds(delaySec: Int) {
        autoPureDelaySec = if (delaySec > 0) delaySec else 0
    }

    fun setProtectionEnabled(enabled: Boolean) {
        if (protectionEnabled == enabled) return
        protectionEnabled = enabled
        updateTickLoopAndVisuals()
    }

    fun setPerformanceMode(enabled: Boolean) {
        if (performanceMode == enabled) return
        performanceMode = enabled
        updateTickLoopAndVisuals()
    }

    private fun updateTickLoopAndVisuals() {
        val activeProtection = oledFeaturesEnabled && protectionEnabled && !performanceMode
        if (!oledFeaturesEnabled) {
            ambientBreathing.visibility = View.GONE
            oledDimVeil.visibility = View.GONE
        }
        ambientBreathing.setBreathingEnabled(bgAnimated && activeProtection && !isPhotoMode)
        if (!activeProtection || isPhotoMode) {
            if (!activeProtection) {
                homeContainer.translationX = 0f
                homeContainer.translationY = 0f
                hintsBar.translationX = 0f
                hintsBar.translationY = 0f
            }
            resetTransform(bgImage)
            resetTransform(bgImageNext)
            if (!activeProtection && pureModeActive && !manualPureMode) {
                exitPureModeSmoothly()
            }
        }
        if (hostStarted) {
            if (activeProtection && !running) {
                running = true
                handler.post(tickRunnable)
            } else if (!activeProtection && running) {
                running = false
                handler.removeCallbacks(tickRunnable)
            }
        }
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            applyFrame()
            handler.postDelayed(this, 125L)
        }
    }

    val isPureModeActive: Boolean get() = pureModeActive

    fun start() {
        val now = SystemClock.uptimeMillis()
        if (startUptimeMs == 0L) startUptimeMs = now
        lastActivityUptimeMs = now
        hostStarted = true
        manualPureMode = false
        if (pureModeActive) {
            pureModeActive = false
            onPureModeChanged(false)
        }
        resetUiAlphaImmediate()
        val activeProtection = oledFeaturesEnabled && protectionEnabled && !performanceMode
        if (!oledFeaturesEnabled) {
            ambientBreathing.visibility = View.GONE
            oledDimVeil.visibility = View.GONE
        }
        ambientBreathing.setBreathingEnabled(bgAnimated && activeProtection && !isPhotoMode)
        if (isPhotoMode) {
            resetTransform(bgImage)
            resetTransform(bgImageNext)
        }
        if (activeProtection) {
            if (!running) {
                running = true
                handler.post(tickRunnable)
            }
            applyFrame()
        } else {
            running = false
            handler.removeCallbacks(tickRunnable)
            homeContainer.translationX = 0f
            homeContainer.translationY = 0f
            hintsBar.translationX = 0f
            hintsBar.translationY = 0f
            resetTransform(bgImage)
            resetTransform(bgImageNext)
        }
    }

    fun stop() {
        hostStarted = false
        running = false
        handler.removeCallbacks(tickRunnable)
    }

    fun setHomeVisible(visible: Boolean) {
        homeVisible = visible
        if (!visible) {
            lastActivityUptimeMs = SystemClock.uptimeMillis()
            if (pureModeActive || manualPureMode) {
                exitPureModeSmoothly()
            }
        }
        if (running) applyFrame()
    }

    fun setPhotoMode(photoMode: Boolean) {
        if (isPhotoMode == photoMode) return
        isPhotoMode = photoMode
        if (photoMode) {
            ambientBreathing.setBreathingEnabled(false)
            resetTransform(bgImage)
            resetTransform(bgImageNext)
        } else {
            val activeProtection = oledFeaturesEnabled && protectionEnabled && !performanceMode
            ambientBreathing.setBreathingEnabled(bgAnimated && activeProtection)
        }
    }

    fun setBackgroundAnimated(enabled: Boolean) {
        bgAnimated = enabled
        val effective = enabled && oledFeaturesEnabled && protectionEnabled && !performanceMode && !isPhotoMode
        ambientBreathing.setBreathingEnabled(effective)
        if (!effective) {
            resetTransform(bgImage)
            resetTransform(bgImageNext)
        }
        if (running) applyFrame()
    }

    /** Active immédiatement le mode « Fond d'écran pur / Diaporama photo » (accès manuel, OLED uniquement). */
    fun enterManualPureMode(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (!OledProtectionMath.canEnterManualPureMode(
                oledFeaturesEnabled = oledFeaturesEnabled,
                homeVisible = homeVisible,
                alreadyPure = pureModeActive || manualPureMode,
                isAnimating = isAnimatingPureTransition,
                nowMs = now,
                lastTransitionMs = lastPureTransitionUptimeMs
            )
        ) return false
        lastPureTransitionUptimeMs = now
        manualPureMode = true
        pureModeActive = true
        onPureModeChanged(true)
        animateToPureMode()
        return true
    }

    /**
     * Enregistre une interaction utilisateur.
     * - Si [allowWake] == false (ex: répétition d'appui long repeatCount > 0), consomme l'événement
     *   si le mode fond pur est actif sans sortir du mode pur.
     * - Retourne true si le launcher était en mode Fond pur / Diaporama (consomme la touche).
     */
    fun onUserActivity(allowWake: Boolean = true): Boolean {
        val now = SystemClock.uptimeMillis()
        val wasPure = pureModeActive || manualPureMode
        lastActivityUptimeMs = now
        if (wasPure) {
            if (!allowWake) return true
            if (isAnimatingPureTransition || !OledProtectionMath.canTogglePureMode(now, lastPureTransitionUptimeMs)) {
                return true
            }
            lastPureTransitionUptimeMs = now
            exitPureModeSmoothly()
            return true
        }
        if (!isAnimatingPureTransition && (homeContainer.alpha < 0.99f || oledDimVeil.alpha > 0.02f)) {
            exitPureModeSmoothly()
        }
        return false
    }

    private fun resetTransform(v: View) {
        v.scaleX = 1f
        v.scaleY = 1f
        v.translationX = 0f
        v.translationY = 0f
    }

    private fun resetUiAlphaImmediate() {
        isAnimatingPureTransition = false
        homeContainer.animate().cancel()
        hintsBar.animate().cancel()
        bgVeil.animate().cancel()
        oledDimVeil.animate().cancel()
        homeContainer.alpha = 1f
        appsSection.alpha = 1f
        consolesSection.alpha = 1f
        btnGear.alpha = 1f
        clockBlock.alpha = 1f
        weatherContainer.animate().cancel()
        weatherContainer.translationY = 0f
        weatherContainer.alpha = 1f
        hintsBar.alpha = 1f
        bgVeil.alpha = 1f
        oledDimVeil.alpha = 0f
        seasonalOverlay.alpha = 1f
    }

    private fun animateToPureMode() {
        val dur = 360L
        isAnimatingPureTransition = true
        homeContainer.animate().cancel()
        hintsBar.animate().cancel()
        bgVeil.animate().cancel()
        oledDimVeil.animate().cancel()
        seasonalOverlay.animate().cancel()
        homeContainer.animate()
            .alpha(0f)
            .setDuration(dur)
            .withEndAction { isAnimatingPureTransition = false }
            .start()
        hintsBar.animate().alpha(0f).setDuration(dur).start()
        bgVeil.animate().alpha(0f).setDuration(dur).start()
        oledDimVeil.animate().alpha(0f).setDuration(dur).start()
        seasonalOverlay.animate().alpha(1f).setDuration(dur).start()
    }

    private fun exitPureModeSmoothly() {
        val changed = pureModeActive
        manualPureMode = false
        pureModeActive = false
        val dur = 240L
        isAnimatingPureTransition = true
        homeContainer.animate().cancel()
        hintsBar.animate().cancel()
        bgVeil.animate().cancel()
        oledDimVeil.animate().cancel()
        seasonalOverlay.animate().cancel()
        homeContainer.animate()
            .alpha(1f)
            .setDuration(dur)
            .withEndAction { isAnimatingPureTransition = false }
            .start()
        appsSection.animate().alpha(1f).setDuration(dur).start()
        consolesSection.animate().alpha(1f).setDuration(dur).start()
        btnGear.animate().alpha(1f).setDuration(dur).start()
        clockBlock.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(dur).start()
        weatherContainer.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(dur).start()
        hintsBar.animate().alpha(1f).setDuration(dur).start()
        bgVeil.animate().alpha(1f).setDuration(dur).start()
        oledDimVeil.animate().alpha(0f).setDuration(dur).start()
        seasonalOverlay.animate().alpha(1f).setDuration(dur).start()
        if (changed) {
            onPureModeChanged(false)
        }
    }

    private fun applyFrame() {
        val now = SystemClock.uptimeMillis()
        val elapsedSec = (now - startUptimeMs) / 1000f
        val idleSec = (now - lastActivityUptimeMs) / 1000f
        val state = OledProtectionMath.evaluate(
            elapsedSec = elapsedSec,
            idleSec = idleSec,
            allowAutoPure = homeVisible,
            manualPure = manualPureMode,
            autoPureDelaySec = autoPureDelaySec.toFloat(),
            protectionEnabled = oledFeaturesEnabled && protectionEnabled && !performanceMode
        )

        // 1. Pixel shift global de l'interface (compositor-only, zéro relayout)
        val uiTx = state.uiShiftXDp * density
        val uiTy = state.uiShiftYDp * density
        homeContainer.translationX = uiTx
        homeContainer.translationY = uiTy
        hintsBar.translationX = uiTx
        hintsBar.translationY = uiTy

        // 2. Respiration / dérive subtile du fond (jamais sur les photos importées / diaporama)
        if (OledProtectionMath.shouldApplyBackgroundTransform(bgAnimated, isPhotoMode)) {
            val tx = state.bgShiftXDp * density
            val ty = state.bgShiftYDp * density
            bgImage.scaleX = state.bgScale
            bgImage.scaleY = state.bgScale
            bgImage.translationX = tx
            bgImage.translationY = ty
            bgImageNext.scaleX = state.bgScale
            bgImageNext.scaleY = state.bgScale
            bgImageNext.translationX = tx
            bgImageNext.translationY = ty
            ambientBreathing.updatePhase(elapsedSec)
        } else {
            resetTransform(bgImage)
            resetTransform(bgImageNext)
        }

        // 3. Transition automatique à 5 minutes d'inactivité vers le mode Fond pur / Diaporama
        if (!manualPureMode && state.isPureMode) {
            if (!pureModeActive) {
                pureModeActive = true
                onPureModeChanged(true)
            }
            homeContainer.alpha = state.uiAlpha
            hintsBar.alpha = state.uiAlpha
            bgVeil.alpha = state.uiAlpha
            oledDimVeil.alpha = 0f
        }
    }
}
