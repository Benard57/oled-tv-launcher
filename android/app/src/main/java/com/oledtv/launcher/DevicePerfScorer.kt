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
 * Instantané du cache matériel/GPU persisté dans SharedPreferences (pur et testable hors Android).
 */
data class PerfCacheSnapshot(
    val score: Int = -1,
    val glRenderer: String = "",
    val medianFrameMs: Float = -1f,
    val fingerprint: String = "",
    val scorerVersion: Int = 0
)

/**
 * Politique pure de lecture/fusion du cache GPU :
 * - Restaure immédiatement un score valide (> 0) au démarrage sans attendre le contexte EGL.
 * - N'écrase jamais un score valide (> 0) ni un GL_RENDERER connu par un échec temporaire (0 / null / Inconnu).
 */
object PerfCachePolicy {

    fun isValidRenderer(renderer: String?): Boolean {
        val clean = renderer?.trim().orEmpty()
        return clean.isNotEmpty() && !clean.equals("Inconnu", ignoreCase = true)
    }

    fun isUsableCache(
        cache: PerfCacheSnapshot,
        currentFingerprint: String,
        currentScorerVersion: Int = DevicePerfScorer.SCORER_VERSION
    ): Boolean {
        return cache.score > 0 &&
            currentFingerprint.isNotEmpty() &&
            cache.fingerprint == currentFingerprint &&
            cache.scorerVersion == currentScorerVersion
    }

    fun resolveWithCache(
        signals: DevicePerfSignals,
        cache: PerfCacheSnapshot,
        currentFingerprint: String,
        currentScorerVersion: Int = DevicePerfScorer.SCORER_VERSION
    ): DevicePerfResult {
        val evaluated = DevicePerfScorer.evaluate(signals)
        if (signals.performanceMode || signals.systemAnimatorScale <= 0f) {
            return evaluated
        }

        val sameDevice = currentFingerprint.isNotEmpty() && cache.fingerprint == currentFingerprint
        val hasValidCachedScore = cache.score > 0 && sameDevice
        val usableExactCache = isUsableCache(cache, currentFingerprint, currentScorerVersion)

        // Si le cache est valide pour ce build/version, OU si l'évaluation courante échoue à 0 alors qu'un bon score existe
        if (usableExactCache || (hasValidCachedScore && evaluated.score <= 0)) {
            val mergedScore = maxOf(evaluated.score, cache.score).coerceIn(1, DevicePerfScorer.MAX_SCORE)
            val effectiveRenderer = when {
                isValidRenderer(evaluated.glRenderer) -> evaluated.glRenderer
                isValidRenderer(cache.glRenderer) -> cache.glRenderer.trim()
                else -> evaluated.glRenderer
            }
            val decision = when {
                signals.isLowRamDevice && signals.totalRamMb < 1024L -> WelcomeAnimDecision.SKIP
                signals.isLowRamDevice -> WelcomeAnimDecision.FALLBACK
                mergedScore >= 6 -> WelcomeAnimDecision.FULL
                mergedScore >= 3 -> WelcomeAnimDecision.FALLBACK
                else -> WelcomeAnimDecision.SKIP
            }
            val reason = when {
                evaluated.score <= 0 && cache.score > 0 -> "Score GPU restauré depuis le cache"
                signals.isLowRamDevice -> "Appareil Android Low-RAM (cache)"
                decision == WelcomeAnimDecision.FULL -> "TV fluide (60 fps · cache)"
                decision == WelcomeAnimDecision.FALLBACK -> "TV modeste (fondu 2,5 s · cache)"
                else -> "Matériel très modeste (accès direct)"
            }
            return DevicePerfResult(
                score = mergedScore,
                decision = decision,
                reason = reason,
                glRenderer = effectiveRenderer
            )
        }
        return evaluated
    }

    /**
     * Fusionne une nouvelle mesure avec le cache existant :
     * - Un score <= 0 (échec temporaire) n'écrase JAMAIS un score valide > 0 déjà stocké.
     * - Un GL_RENDERER null/vide/"Inconnu" n'écrase JAMAIS un GL_RENDERER valide déjà stocké.
     */
    fun mergeForSave(
        previous: PerfCacheSnapshot,
        candidateScore: Int,
        candidateRenderer: String?,
        candidateMedianFrameMs: Float?,
        currentFingerprint: String,
        currentScorerVersion: Int = DevicePerfScorer.SCORER_VERSION,
        allowScoreDecrease: Boolean = false
    ): PerfCacheSnapshot {
        val sameDevice = currentFingerprint.isNotEmpty() && previous.fingerprint == currentFingerprint
        val prevValidScore = if (sameDevice && previous.score > 0) previous.score else -1
        val prevValidRenderer = if (sameDevice && isValidRenderer(previous.glRenderer)) previous.glRenderer.trim() else ""
        val prevValidFrameMs = if (sameDevice && previous.medianFrameMs > 0f) previous.medianFrameMs else -1f

        val nextScore = when {
            candidateScore > 0 && prevValidScore > 0 -> {
                if (allowScoreDecrease) candidateScore.coerceIn(1, DevicePerfScorer.MAX_SCORE)
                else maxOf(candidateScore, prevValidScore).coerceIn(1, DevicePerfScorer.MAX_SCORE)
            }
            candidateScore > 0 -> candidateScore.coerceIn(1, DevicePerfScorer.MAX_SCORE)
            prevValidScore > 0 -> prevValidScore
            else -> previous.score
        }
        val nextRenderer = when {
            isValidRenderer(candidateRenderer) -> candidateRenderer!!.trim()
            prevValidRenderer.isNotEmpty() -> prevValidRenderer
            else -> ""
        }
        val nextFrameMs = when {
            candidateMedianFrameMs != null && candidateMedianFrameMs > 0f -> candidateMedianFrameMs
            prevValidFrameMs > 0f -> prevValidFrameMs
            else -> -1f
        }
        val nextFingerprint = if (nextScore > 0 && currentFingerprint.isNotEmpty()) currentFingerprint else previous.fingerprint
        val nextVersion = if (nextScore > 0) currentScorerVersion else previous.scorerVersion

        return PerfCacheSnapshot(
            score = nextScore,
            glRenderer = nextRenderer,
            medianFrameMs = nextFrameMs,
            fingerprint = nextFingerprint,
            scorerVersion = nextVersion
        )
    }
}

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
    const val SCORER_VERSION = 2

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
            decision == WelcomeAnimDecision.FALLBACK -> "TV modeste (fondu 2,5 s)"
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
        LauncherPrefs.WELCOME_MODE_FALLBACK -> "Légère (2,5 s)"
        LauncherPrefs.WELCOME_MODE_OFF -> "Désactivée"
        else -> "Auto (score GPU)"
    }

    fun formatDecisionLabel(decision: WelcomeAnimDecision): String = when (decision) {
        WelcomeAnimDecision.FULL -> "Complète (60 fps)"
        WelcomeAnimDecision.FALLBACK -> "Fallback (2,5 s)"
        WelcomeAnimDecision.SKIP -> "Accès direct (0 ms)"
    }
}

/**
 * Sonde matérielle légère (< 1 ms en lecture, mise en cache par Build.FINGERPRINT).
 * Aucune scène OpenGL factice, aucun blocage du boot.
 */
object DevicePerfProbe {

    fun readCache(prefs: LauncherPrefs): PerfCacheSnapshot = PerfCacheSnapshot(
        score = prefs.cachedPerfScore,
        glRenderer = prefs.cachedGlRenderer,
        medianFrameMs = prefs.cachedMedianFrameMs,
        fingerprint = prefs.cachedPerfFingerprint,
        scorerVersion = prefs.cachedPerfScorerVersion
    )

    private fun writeCache(prefs: LauncherPrefs, snapshot: PerfCacheSnapshot) {
        if (snapshot.score > 0) {
            prefs.cachedPerfScore = snapshot.score
            prefs.cachedPerfFingerprint = snapshot.fingerprint
            prefs.cachedPerfScorerVersion = snapshot.scorerVersion
        }
        if (PerfCachePolicy.isValidRenderer(snapshot.glRenderer)) {
            prefs.cachedGlRenderer = snapshot.glRenderer
        }
        if (snapshot.medianFrameMs > 0f) {
            prefs.cachedMedianFrameMs = snapshot.medianFrameMs
        }
    }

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
        val cachedRenderer = if (sameBuild && PerfCachePolicy.isValidRenderer(prefs.cachedGlRenderer)) {
            prefs.cachedGlRenderer.trim()
        } else {
            null
        }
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
        val cache = readCache(prefs)
        val signals = collectInstantSignals(context, prefs)
        val resolved = PerfCachePolicy.resolveWithCache(
            signals = signals,
            cache = cache,
            currentFingerprint = Build.FINGERPRINT,
            currentScorerVersion = DevicePerfScorer.SCORER_VERSION
        )
        // Persiste immédiatement dès qu'un score valide (> 0) est calculé au premier lancement
        if (!signals.performanceMode && signals.systemAnimatorScale > 0f && resolved.score > 0) {
            val merged = PerfCachePolicy.mergeForSave(
                previous = cache,
                candidateScore = resolved.score,
                candidateRenderer = resolved.glRenderer,
                candidateMedianFrameMs = signals.medianFrameMs,
                currentFingerprint = Build.FINGERPRINT,
                currentScorerVersion = DevicePerfScorer.SCORER_VERSION,
                allowScoreDecrease = false
            )
            if (merged != cache) {
                writeCache(prefs, merged)
            }
        }
        return resolved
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
     * puis fusionne prudemment dans SharedPreferences (sans jamais écraser un score > 0 par 0).
     */
    fun calibrateIfNeeded(
        context: Context,
        prefs: LauncherPrefs,
        backgroundExecutor: java.util.concurrent.Executor,
        force: Boolean = false,
        onUpdated: (DevicePerfResult) -> Unit = {}
    ) {
        val currentCache = readCache(prefs)
        if (!force &&
            PerfCachePolicy.isUsableCache(currentCache, Build.FINGERPRINT, DevicePerfScorer.SCORER_VERSION) &&
            PerfCachePolicy.isValidRenderer(currentCache.glRenderer)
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
                        val probedRenderer = queryGlRendererOffThread() ?: Build.HARDWARE?.takeIf { it.isNotBlank() }
                        val latestCache = readCache(prefs)
                        val effectiveRenderer = when {
                            PerfCachePolicy.isValidRenderer(probedRenderer) -> probedRenderer!!.trim()
                            PerfCachePolicy.isValidRenderer(latestCache.glRenderer) -> latestCache.glRenderer.trim()
                            else -> null
                        }
                        // Évalue la capacité matérielle réelle (indépendamment du toggle Mode Performance)
                        val hwSignals = collectInstantSignals(context, prefs).copy(
                            glRenderer = effectiveRenderer,
                            medianFrameMs = medianMs,
                            performanceMode = false,
                            systemAnimatorScale = 1f
                        )
                        val hwResult = DevicePerfScorer.evaluate(hwSignals)
                        val merged = PerfCachePolicy.mergeForSave(
                            previous = latestCache,
                            candidateScore = hwResult.score,
                            candidateRenderer = effectiveRenderer,
                            candidateMedianFrameMs = medianMs,
                            currentFingerprint = Build.FINGERPRINT,
                            currentScorerVersion = DevicePerfScorer.SCORER_VERSION,
                            allowScoreDecrease = force
                        )
                        writeCache(prefs, merged)
                        val finalResult = evaluateNow(context, prefs)
                        onUpdated(finalResult)
                    }
                }
            }
        }
        choreographer.postFrameCallback(cb)
    }

    /** Recalcul manuel à la demande (depuis le tableau de bord Santé TV). */
    fun recalibrateNow(
        context: Context,
        prefs: LauncherPrefs,
        backgroundExecutor: java.util.concurrent.Executor,
        onUpdated: (DevicePerfResult) -> Unit = {}
    ) {
        calibrateIfNeeded(context, prefs, backgroundExecutor, force = true, onUpdated = onUpdated)
    }
}
