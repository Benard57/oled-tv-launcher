package com.oledtv.launcher

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.view.Choreographer

/**
 * Buffer circulaire sans allocation pour le calcul du frame-time moyen (ms) et des FPS UI.
 * Pur et testable hors Android.
 */
class FrameMetricsBuffer(private val capacity: Int = 30) {
    private val samplesMs = FloatArray(capacity)
    private var count = 0
    private var index = 0

    fun recordFrameDeltaMs(deltaMs: Float) {
        if (deltaMs <= 0f || deltaMs > 250f) return
        samplesMs[index] = deltaMs
        index = (index + 1) % capacity
        if (count < capacity) count++
    }

    fun reset() {
        count = 0
        index = 0
    }

    fun averageFrameTimeMs(): Float {
        if (count == 0) return 0f
        var sum = 0f
        for (i in 0 until count) sum += samplesMs[i]
        return sum / count
    }

    fun estimatedFps(): Int {
        val avg = averageFrameTimeMs()
        if (avg <= 0.1f) return 0
        return (1000f / avg).toInt().coerceIn(1, 240)
    }
}

data class TvHealthSnapshot(
    val freeRamMb: Long,
    val totalRamMb: Long,
    val appPssMb: Int,
    val avgFrameTimeMs: Float,
    val fps: Int,
    val perfScore: Int,
    val perfMaxScore: Int,
    val glRenderer: String,
    val welcomeDecisionLabel: String,
    val oledFlavorEnabled: Boolean,
    val oledProtectionActive: Boolean,
    val oledAutoPureDelayLabel: String,
    val isPureModeActive: Boolean
)

/**
 * Moniteur « Santé TV » strictement à la demande :
 * la sonde Choreographer tourne UNIQUEMENT quand le tableau de bord Santé TV est ouvert
 * et s'arrête immédiatement dès sa fermeture ou onPause().
 */
class TvHealthMonitor(private val context: Context) {

    private val frameBuffer = FrameMetricsBuffer(30)
    private var monitoring = false
    private var lastFrameNanos = 0L

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!monitoring) return
            if (lastFrameNanos > 0L) {
                val deltaMs = (frameTimeNanos - lastFrameNanos) / 1_000_000f
                frameBuffer.recordFrameDeltaMs(deltaMs)
            }
            lastFrameNanos = frameTimeNanos
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun startSampling() {
        if (monitoring) return
        monitoring = true
        lastFrameNanos = 0L
        frameBuffer.reset()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun stopSampling() {
        if (!monitoring) return
        monitoring = false
        lastFrameNanos = 0L
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    fun captureSnapshot(
        prefs: LauncherPrefs,
        oledPureModeActive: Boolean
    ): TvHealthSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        var freeMb = 0L
        var totalMb = 0L
        if (am != null) {
            am.getMemoryInfo(memInfo)
            freeMb = memInfo.availMem / (1024L * 1024L)
            totalMb = memInfo.totalMem / (1024L * 1024L)
        }
        val pssMb = runCatching {
            val dbg = Debug.MemoryInfo()
            Debug.getMemoryInfo(dbg)
            dbg.totalPss / 1024
        }.getOrDefault(0)

        val autoPerf = DevicePerfProbe.evaluateNow(context, prefs)
        val effectiveDecision = DevicePerfScorer.resolveEffectiveDecision(
            userMode = prefs.welcomeAnimMode,
            autoResult = autoPerf,
            performanceMode = prefs.performanceMode
        )

        val oledActive = FlavorConfig.ENABLE_OLED_FEATURES && prefs.oledProtectionEnabled && !prefs.performanceMode
        return TvHealthSnapshot(
            freeRamMb = freeMb,
            totalRamMb = totalMb,
            appPssMb = pssMb,
            avgFrameTimeMs = frameBuffer.averageFrameTimeMs(),
            fps = frameBuffer.estimatedFps(),
            perfScore = autoPerf.score,
            perfMaxScore = autoPerf.maxScore,
            glRenderer = autoPerf.glRenderer,
            welcomeDecisionLabel = DevicePerfScorer.formatDecisionLabel(effectiveDecision),
            oledFlavorEnabled = FlavorConfig.ENABLE_OLED_FEATURES,
            oledProtectionActive = oledActive,
            oledAutoPureDelayLabel = OledProtectionMath.formatDelay(prefs.oledPureDelaySec),
            isPureModeActive = oledPureModeActive
        )
    }
}
