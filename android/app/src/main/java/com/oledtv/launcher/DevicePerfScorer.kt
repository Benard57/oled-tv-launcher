package com.oledtv.launcher

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.provider.Settings
import android.view.Choreographer
import java.util.Locale

enum class WelcomeAnimDecision {
    FULL,
    FALLBACK,
    SKIP
}

data class DevicePerfSignals(
    val isLowRamDevice: Boolean,
    val totalRamMb: Long,
    val cpuCores: Int,
    val glRenderer: String?,
    val medianFrameMs: Float?,
    val performanceMode: Boolean,
    val systemAnimatorScale: Float = 1f
)

data class DevicePerfResult(
    val score: Int,
    val maxScore: Int = 9,
    val decision: WelcomeAnimDecision,
    val reason: String,
    val glRenderer: String
)

/**
 * Évaluateur pur (testable hors Android) de la capacité GPU / performance d'une TV Android.
 * Barème léger sur 9 points :
 * - RAM totale : >= 2048 Mo (+3), >= 1536 Mo (+1), < 1536 Mo (0)
 * - CPU        : >= 4 cœurs (+2), < 4 cœurs (0)
 * - GPU        : Mali-G5x/G6x/G7x, Immortalis, Adreno 5xx+, PowerVR GM9xxx/B-Series (+2)
 *                Mali-T8xx, PowerVR GE8xxx (+1)
 *                Mali-400/450, Vivante, SwiftShader, inconnu (0)
 * - Frame-time : médiane <= 20 ms (+2), <= 28 ms (+1), > 28 ms (0)
 */
object DevicePerfScorer {

    const val MAX_SCORE = 9

    fun scoreGlRenderer(renderer: String?): Int {
        val r = renderer?.trim()?.lowercase(Locale.US).orEmpty()
        if (r.isEmpty()) return 0
        if (r.contains("swiftshader") || r.contains("llvmpipe") || r.contains("vivante") ||
            r.contains("mali-400") || r.contains("mali-450") || r.contains("mali-t720") ||
            r.contains("software")
        ) {
            return 0
        }
        if (r.contains("immortalis") ||
            Regex("mali-g[5-9]\\d|mali-g\\d{3}").containsMatchIn(r) ||
            Regex("adreno\\s*\\(?tm\\)?\\s*[5-9]\\d\\d").containsMatchIn(r) ||
            Regex("powervr\\s*(gm9|b-series|bxs|bxt)").containsMatchIn(r) ||
            r.contains("tegra") || r.contains("apple") || r.contains("xclipse")
        ) {
            return 2
        }
        if (r.contains("mali-g31") || r.contains("mali-g51") || r.contains("mali-t8") ||
            r.contains("powervr ge8") || r.contains("adreno")
        ) {
            return 1
        }
        return 0
    }

    fun evaluate(signals: DevicePerfSignals): DevicePerfResult {
        val cleanRenderer = signals.glRenderer?.trim().orEmpty().ifEmpty { "Inconnu" }

        if (signals.performanceMode) {
            return DevicePerfResult(
                score = 0,
                decision = WelcomeAnimDecision.SKIP,
                reason = "Mode Performance actif",
                glRenderer = cleanRenderer
            )
        }
        if (signals.systemAnimatorScale <= 0f) {
            return DevicePerfResult(
                score = 0,
                decision = WelcomeAnimDecision.SKIP,
                reason = "Animations système désactivées",
                glRenderer = cleanRenderer
            )
        }

        var score = 0
        score += when {
            signals.totalRamMb >= 2048L -> 3
            signals.totalRamMb >= 1536L -> 1
            else -> 0
        }
        score += if (signals.cpuCores >= 4) 2 else 0
        val unprobedBoot = signals.glRenderer == null && signals.medianFrameMs == null
        val gpuScore = if (signals.glRenderer == null) {
            // Premier boot avant sonde EGL : neutre (+1) sur matériel moderne >= 2 Go / >= 4 cœurs
            if (!signals.isLowRamDevice && signals.totalRamMb >= 2048L && signals.cpuCores >= 4) 1 else 0
        } else {
            scoreGlRenderer(signals.glRenderer)
        }
        score += gpuScore
        score += when {
            signals.medianFrameMs == null -> 1 // neutre avant première sonde Choreographer au repos
            signals.medianFrameMs <= 20f -> 2
            signals.medianFrameMs <= 28f -> 1
            else -> 0
        }
        score = score.coerceIn(0, MAX_SCORE)

        if (signals.isLowRamDevice) {
            val dec = if (signals.totalRamMb < 1024L) WelcomeAnimDecision.SKIP else WelcomeAnimDecision.FALLBACK
            return DevicePerfResult(
                score = score.coerceAtMost(4),
                decision = dec,
                reason = "Appareil Android Low-RAM",
                glRenderer = cleanRenderer
            )
        }

        val decision = when {
            score >= 6 -> WelcomeAnimDecision.FULL
            score >= 3 -> WelcomeAnimDecision.FALLBACK
            else -> WelcomeAnimDecision.SKIP
        }
        val reason = when {
            unprobedBoot && decision == WelcomeAnimDecision.FULL ->
                "Premier démarrage fluide (RAM >= 2 Go, >= 4 cœurs)"
            decision == WelcomeAnimDecision.FULL -> "TV fluide (60 fps)"
            decision == WelcomeAnimDecision.FALLBACK -> "TV modeste (fondu 500 ms)"
            else -> "Matériel très modeste (accès direct)"
        }
        return DevicePerfResult(
            score = score,
            decision = decision,
            reason = reason,
            glRenderer = cleanRenderer
        )
    }

    fun resolveEffectiveDecision(
        userMode: String,
        autoResult: DevicePerfResult,
        performanceMode: Boolean
    ): WelcomeAnimDecision {
        if (performanceMode) return WelcomeAnimDecision.SKIP
        return when (userMode) {
            LauncherPrefs.WELCOME_MODE_FULL -> WelcomeAnimDecision.FULL
            LauncherPrefs.WELCOME_MODE_FALLBACK -> WelcomeAnimDecision.FALLBACK
            LauncherPrefs.WELCOME_MODE_OFF -> WelcomeAnimDecision.SKIP
            else -> autoResult.decision
        }
    }

    fun formatModeLabel(mode: String): String = when (mode) {
        LauncherPrefs.WELCOME_MODE_FULL -> "Complète (60 fps)"
        LauncherPrefs.WELCOME_MODE_FALLBACK -> "Rapide (500 ms)"
        LauncherPrefs.WELCOME_MODE_OFF -> "Désactivée"
        else -> "Auto (score GPU)"
    }

    fun formatDecisionLabel(decision: WelcomeAnimDecision): String = when (decision) {
        WelcomeAnimDecision.FULL -> "Complète (60 fps)"
        WelcomeAnimDecision.FALLBACK -> "Fallback (500 ms)"
        WelcomeAnimDecision.SKIP -> "Accès direct (0 ms)"
    }
}

/**
 * Sonde matérielle légère (< 1 ms en lecture, mise en cache par Build.FINGERPRINT).
 * Aucune scène OpenGL factice, aucun blocage du boot.
 */
object DevicePerfProbe {

    fun collectInstantSignals(context: Context, prefs: LauncherPrefs): DevicePerfSignals {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice ?: false
        val memInfo = ActivityManager.MemoryInfo()
        val totalRamMb = if (am != null) {
            am.getMemoryInfo(memInfo)
            memInfo.totalMem / (1024L * 1024L)
        } else {
            2048L
        }
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val animatorScale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)

        val sameBuild = prefs.cachedPerfFingerprint == Build.FINGERPRINT
        val cachedRenderer = if (sameBuild) prefs.cachedGlRenderer.takeIf { it.isNotBlank() } else null
        val cachedFrameMs = if (sameBuild && prefs.cachedMedianFrameMs > 0f) prefs.cachedMedianFrameMs else null

        return DevicePerfSignals(
            isLowRamDevice = isLowRam,
            totalRamMb = totalRamMb,
            cpuCores = cpuCores,
            glRenderer = cachedRenderer,
            medianFrameMs = cachedFrameMs,
            performanceMode = prefs.performanceMode,
            systemAnimatorScale = animatorScale
        )
    }

    fun evaluateNow(context: Context, prefs: LauncherPrefs): DevicePerfResult {
        val signals = collectInstantSignals(context, prefs)
        val evaluated = DevicePerfScorer.evaluate(signals)
        // Si une note validée existe déjà en cache pour ce build (et qu'aucun veto global n'est actif),
        // on s'assure de rester cohérent avec la dernière calibration au repos.
        if (!signals.performanceMode &&
            signals.systemAnimatorScale > 0f &&
            !signals.isLowRamDevice &&
            prefs.cachedPerfFingerprint == Build.FINGERPRINT &&
            prefs.cachedPerfScore >= 0
        ) {
            val stableScore = maxOf(evaluated.score, prefs.cachedPerfScore).coerceIn(0, DevicePerfScorer.MAX_SCORE)
            if (stableScore != evaluated.score) {
                val dec = when {
                    stableScore >= 6 -> WelcomeAnimDecision.FULL
                    stableScore >= 3 -> WelcomeAnimDecision.FALLBACK
                    else -> WelcomeAnimDecision.SKIP
                }
                return evaluated.copy(score = stableScore, decision = dec)
            }
        }
        return evaluated
    }

    /**
     * Lit GL_RENDERER via un minuscule contexte EGL pbuffer 1×1 (à exécuter sur un thread de fond, une seule fois par build).
     */
    fun queryGlRendererOffThread(): String? {
        var display = EGL14.EGL_NO_DISPLAY
        var surface = EGL14.EGL_NO_SURFACE
        var eglContext = EGL14.EGL_NO_CONTEXT
        return try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return null
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
            val configAttrs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttrs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                return null
            }
            val ctxAttrs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttrs, 0)
            if (eglContext == EGL14.EGL_NO_CONTEXT) return null
            val surfAttrs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfAttrs, 0)
            if (surface == EGL14.EGL_NO_SURFACE) return null
            if (!EGL14.eglMakeCurrent(display, surface, surface, eglContext)) return null
            GLES20.glGetString(GLES20.GL_RENDERER)?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                runCatching {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                    if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, eglContext)
                    EGL14.eglTerminate(display)
                }
            }
        }
    }

    /**
     * Sonde calme Choreographer (à appeler uniquement APRÈS l'affichage de l'accueil, hors pic onCreate()).
     * Échantillonne 5 frames en ignorant les pics isolés (> 100 ms), lit GL_RENDERER hors thread UI,
     * puis enregistre la note validée dans SharedPreferences pour les prochains démarrages.
     */
    fun calibrateIfNeeded(
        context: Context,
        prefs: LauncherPrefs,
        backgroundExecutor: java.util.concurrent.Executor,
        onUpdated: (DevicePerfResult) -> Unit = {}
    ) {
        if (prefs.cachedPerfFingerprint == Build.FINGERPRINT &&
            prefs.cachedPerfScore >= 0 &&
            prefs.cachedGlRenderer.isNotBlank()
        ) {
            return
        }
        val deltas = FloatArray(5)
        var count = 0
        var skippedWarmup = false
        var prevNanos = 0L
        val choreographer = Choreographer.getInstance()
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!skippedWarmup) {
                    skippedWarmup = true
                    prevNanos = frameTimeNanos
                    choreographer.postFrameCallback(this)
                    return
                }
                if (prevNanos > 0L && count < deltas.size) {
                    val deltaMs = (frameTimeNanos - prevNanos) / 1_000_000f
                    if (deltaMs in 4f..100f) {
                        deltas[count++] = deltaMs
                    } else if (deltaMs > 100f) {
                        // Évite de bloquer indéfiniment sur une TV très lente : plafonne après un pic
                        deltas[count++] = 33.3f
                    }
                }
                prevNanos = frameTimeNanos
                if (count < deltas.size) {
                    choreographer.postFrameCallback(this)
                } else {
                    deltas.sort()
                    val medianMs = deltas[deltas.size / 2]
                    backgroundExecutor.execute {
                        val renderer = queryGlRendererOffThread() ?: Build.HARDWARE.orEmpty()
                        prefs.cachedGlRenderer = renderer
                        prefs.cachedMedianFrameMs = medianMs
                        prefs.cachedPerfFingerprint = Build.FINGERPRINT
                        val result = DevicePerfScorer.evaluate(collectInstantSignals(context, prefs))
                        prefs.cachedPerfScore = result.score
                        onUpdated(result)
                    }
                }
            }
        }
        choreographer.postFrameCallback(cb)
    }
}
