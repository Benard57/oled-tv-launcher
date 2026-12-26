package com.oledtv.launcher

import android.content.Context
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import java.net.HttpURLConnection
import java.net.URL

enum class DemoVideoDecision {
    PLAY_STREAM,
    FALLBACK_WELCOME
}

data class DemoVideoEligibility(
    val decision: DemoVideoDecision,
    val reason: String
)

/**
 * Politique pure (testable hors Android) décidant si la vidéo de démo de premier
 * lancement doit être streamée ou basculer immédiatement vers WelcomeOverlayView.
 */
object DemoVideoPolicy {
    const val MIN_GPU_SCORE = 6
    const val PREPARE_TIMEOUT_MS = 2_500L
    const val MANUAL_REPLAY_TIMEOUT_MS = 7_500L
    const val REAL_BOOT_MAX_UPTIME_MS = 120_000L

    fun isRealTvBoot(elapsedRealtimeMs: Long): Boolean =
        elapsedRealtimeMs in 0L until REAL_BOOT_MAX_UPTIME_MS

    fun shouldTriggerFirstBootDemo(
        pendingFirstBootDemo: Boolean,
        firstLaunchDemoDone: Boolean,
        elapsedRealtimeMs: Long
    ): Boolean = pendingFirstBootDemo && !firstLaunchDemoDone && isRealTvBoot(elapsedRealtimeMs)

    fun evaluateEligibility(
        pendingFirstBootDemo: Boolean = true,
        firstLaunchDemoDone: Boolean,
        elapsedRealtimeMs: Long = 0L,
        perfScore: Int,
        isLowRamDevice: Boolean,
        performanceMode: Boolean,
        hasActiveNetwork: Boolean,
        videoUrl: String
    ): DemoVideoEligibility {
        if (!pendingFirstBootDemo || firstLaunchDemoDone) {
            return DemoVideoEligibility(DemoVideoDecision.FALLBACK_WELCOME, "already_done")
        }
        if (!isRealTvBoot(elapsedRealtimeMs)) {
            return DemoVideoEligibility(DemoVideoDecision.FALLBACK_WELCOME, "not_real_tv_boot")
        }
        if (performanceMode) {
            return DemoVideoEligibility(DemoVideoDecision.FALLBACK_WELCOME, "performance_mode")
        }
        if (isLowRamDevice) {
            return DemoVideoEligibility(DemoVideoDecision.FALLBACK_WELCOME, "low_ram_device")
        }
        if (perfScore < MIN_GPU_SCORE) {
            return DemoVideoEligibility(DemoVideoDecision.FALLBACK_WELCOME, "gpu_score_below_min")
        }
        if (!hasActiveNetwork) {
            return DemoVideoEligibility(DemoVideoDecision.FALLBACK_WELCOME, "offline")
        }
        if (!OtaUpdateParser.isSafeHttpsUrl(videoUrl)) {
            return DemoVideoEligibility(DemoVideoDecision.FALLBACK_WELCOME, "invalid_url")
        }
        return DemoVideoEligibility(DemoVideoDecision.PLAY_STREAM, "eligible")
    }
}

data class DemoUrlResolution(
    val finalUrl: String,
    val httpCode: Int,
    val redirectCount: Int
)

/**
 * Résout manuellement la chaîne de redirections HTTPS (301/302/307/308) en amont
 * pour fournir l'URL finale directe à MediaPlayer sans dépendre du suivi interne
 * de redirections cross-host d'Android TV.
 */
object DemoVideoUrlResolver {
    const val MAX_REDIRECTS = 6
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    fun isRedirectStatus(code: Int): Boolean = code in REDIRECT_CODES

    fun resolveRedirectTarget(currentUrl: String, locationHeader: String?): String? {
        if (locationHeader.isNullOrBlank()) return null
        val resolved = runCatching { URL(URL(currentUrl), locationHeader.trim()).toString() }.getOrNull()
            ?: return null
        return resolved.takeIf { OtaUpdateParser.isSafeHttpsUrl(it) }
    }

    fun resolveFinalUrl(
        initialUrl: String,
        connectTimeoutMs: Int = 3_500,
        readTimeoutMs: Int = 3_500
    ): DemoUrlResolution {
        require(OtaUpdateParser.isSafeHttpsUrl(initialUrl)) { "URL non HTTPS refusée" }
        var currentUrl = initialUrl
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            val (code, location) = probeUrl(currentUrl, "HEAD", connectTimeoutMs, readTimeoutMs)
            val effectiveResult = if (code == 405 || code == 403) {
                probeUrl(currentUrl, "GET", connectTimeoutMs, readTimeoutMs)
            } else {
                code to location
            }
            val finalCode = effectiveResult.first
            val nextLocation = effectiveResult.second
            if (isRedirectStatus(finalCode)) {
                val nextUrl = resolveRedirectTarget(currentUrl, nextLocation)
                    ?: throw IllegalStateException("Redirection invalide ($finalCode) depuis $currentUrl")
                currentUrl = nextUrl
                redirects++
            } else {
                return DemoUrlResolution(
                    finalUrl = currentUrl,
                    httpCode = finalCode,
                    redirectCount = redirects
                )
            }
        }
        throw IllegalStateException("Trop de redirections (>$MAX_REDIRECTS)")
    }

    private fun probeUrl(
        url: String,
        method: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): Pair<Int, String?> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            setRequestProperty("User-Agent", "OLED-TV-Launcher/${BuildConfig.VERSION_NAME}")
            if (method == "GET") {
                setRequestProperty("Range", "bytes=0-0")
            }
        }
        return try {
            val code = conn.responseCode
            val location = conn.getHeaderField("Location")
            code to location
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Overlay plein écran ultra-léger (MediaPlayer + SurfaceView natifs, zéro dépendance)
 * pour la vidéo de démo produit jouée une seule fois au tout premier lancement.
 *
 * - Crée sa SurfaceView uniquement pendant la lecture et la détruit immédiatement après.
 * - Résout les redirections HTTPS en amont sur un thread IO avant d'appeler MediaPlayer.
 * - Watchdog configurable (2 500 ms au boot, 7 500 ms en replay manuel).
 * - Interruptible instantanément sur n'importe quelle touche (skipAndHide()).
 */
class DemoVideoOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var surfaceView: SurfaceView? = null
    private var surfaceCallback: SurfaceHolder.Callback? = null

    private var onCompletedCallback: (() -> Unit)? = null
    private var onFallbackCallback: (() -> Unit)? = null
    private var active = false
    private var playbackStarted = false
    private var settled = false
    private var playGeneration = 0
    private var activeTimeoutMs = DemoVideoPolicy.PREPARE_TIMEOUT_MS
    private var pendingSurfaceHolder: SurfaceHolder? = null
    private var resolvedVideoUrl: String? = null

    private val prepareTimeoutRunnable = Runnable {
        if (!active || playbackStarted || settled) return@Runnable
        Log.e(TAG, "Demo video prepare timeout (>${activeTimeoutMs} ms) resolvedUrl=$resolvedVideoUrl -> fallback")
        finishWithFallback()
    }

    init {
        setBackgroundColor(Color.BLACK)
        isClickable = true
        isFocusable = false
        visibility = View.GONE
    }

    fun isPlaying(): Boolean = active && !settled

    /**
     * Démarre le streaming progressif de [videoUrl] avec un watchdog [timeoutMs].
     * - [onCompleted] est appelé à la fin naturelle de la vidéo ou si l'utilisateur la passe.
     * - [onFallback] est appelé si la préparation échoue ou dépasse [timeoutMs].
     */
    fun play(
        videoUrl: String,
        timeoutMs: Long = DemoVideoPolicy.PREPARE_TIMEOUT_MS,
        onCompleted: () -> Unit,
        onFallback: () -> Unit
    ) {
        releaseInternal()
        if (!OtaUpdateParser.isSafeHttpsUrl(videoUrl)) {
            onFallback()
            return
        }

        active = true
        playbackStarted = false
        settled = false
        val generation = ++playGeneration
        activeTimeoutMs = timeoutMs.coerceAtLeast(500L)
        pendingSurfaceHolder = null
        resolvedVideoUrl = null
        onCompletedCallback = onCompleted
        onFallbackCallback = onFallback

        visibility = View.VISIBLE
        alpha = 1f
        bringToFront()

        val sv = SurfaceView(context).apply {
            setZOrderMediaOverlay(true)
            layoutParams = LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        }
        surfaceView = sv
        removeAllViews()
        addView(sv)

        mainHandler.postDelayed(prepareTimeoutRunnable, activeTimeoutMs)

        val cb = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (generation != playGeneration || !active || settled) return
                pendingSurfaceHolder = holder
                val url = resolvedVideoUrl
                if (url != null && mediaPlayer == null) {
                    startMediaPlayer(holder, url)
                }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                pendingSurfaceHolder = null
                releaseMediaPlayerOnly()
            }
        }
        surfaceCallback = cb
        sv.holder.addCallback(cb)

        val ioTimeoutMs = activeTimeoutMs.coerceAtMost(5_000L).toInt().coerceAtLeast(1_500)
        Thread({
            val result = runCatching {
                DemoVideoUrlResolver.resolveFinalUrl(
                    initialUrl = videoUrl,
                    connectTimeoutMs = ioTimeoutMs,
                    readTimeoutMs = ioTimeoutMs
                )
            }
            mainHandler.post {
                if (generation != playGeneration || !active || settled) return@post
                result.onSuccess { res ->
                    if (res.httpCode !in 200..299) {
                        Log.e(
                            TAG,
                            "Demo URL HTTP error: httpCode=${res.httpCode} redirects=${res.redirectCount} finalUrl=${res.finalUrl}"
                        )
                        finishWithFallback()
                        return@post
                    }
                    Log.i(
                        TAG,
                        "Demo URL resolved: httpCode=${res.httpCode} redirects=${res.redirectCount} finalUrl=${res.finalUrl}"
                    )
                    resolvedVideoUrl = res.finalUrl
                    val holder = pendingSurfaceHolder
                    if (holder != null && mediaPlayer == null) {
                        startMediaPlayer(holder, res.finalUrl)
                    }
                }.onFailure { err ->
                    Log.e(
                        TAG,
                        "Demo URL resolution failed: initialUrl=$videoUrl error=${err.javaClass.simpleName}: ${err.message}",
                        err
                    )
                    finishWithFallback()
                }
            }
        }, "DemoVideoUrlResolve").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Passe la vidéo sur appui touche utilisateur et enchaîne sur onCompleted.
     */
    fun skipAndHide() {
        if (!active || settled) return
        Log.i(TAG, "Demo video skipped by user")
        finishWithCompleted()
    }

    /**
     * Arrêt silencieux (onPause / onDestroy) sans déclencher les callbacks de transition.
     */
    fun cancelAndHide() {
        settled = true
        active = false
        playbackStarted = false
        onCompletedCallback = null
        onFallbackCallback = null
        releaseInternal()
        visibility = View.GONE
    }

    private fun startMediaPlayer(holder: SurfaceHolder, videoUrl: String) {
        val mp = MediaPlayer()
        mediaPlayer = mp
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            mp.setDisplay(holder)
            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            mp.setOnPreparedListener { player ->
                if (!active || settled) {
                    runCatching { player.release() }
                    return@setOnPreparedListener
                }
                mainHandler.removeCallbacks(prepareTimeoutRunnable)
                playbackStarted = true
                Log.i(TAG, "Demo video prepared (${player.videoWidth}x${player.videoHeight}, ${player.duration} ms) finalUrl=$videoUrl")
                runCatching { player.start() }.onFailure { err ->
                    Log.e(TAG, "MediaPlayer start failed: finalUrl=$videoUrl error=${err.message}", err)
                    finishWithFallback()
                }
            }
            mp.setOnCompletionListener {
                if (!active || settled) return@setOnCompletionListener
                Log.i(TAG, "Demo video completed")
                finishWithCompleted()
            }
            mp.setOnErrorListener { _, what, extra ->
                if (!active || settled) return@setOnErrorListener true
                Log.e(TAG, "MediaPlayer error: what=$what extra=$extra started=$playbackStarted finalUrl=$videoUrl")
                if (!playbackStarted) {
                    finishWithFallback()
                } else {
                    finishWithCompleted()
                }
                true
            }
            mp.setDataSource(videoUrl)
            mp.prepareAsync()
        } catch (t: Throwable) {
            Log.e(TAG, "MediaPlayer setup failed: finalUrl=$videoUrl error=${t.message}", t)
            finishWithFallback()
        }
    }

    private fun finishWithCompleted() {
        if (settled) return
        settled = true
        active = false
        playbackStarted = false
        val cb = onCompletedCallback
        onCompletedCallback = null
        onFallbackCallback = null
        releaseInternal()
        visibility = View.GONE
        cb?.invoke()
    }

    private fun finishWithFallback() {
        if (settled) return
        settled = true
        active = false
        playbackStarted = false
        val cb = onFallbackCallback
        onCompletedCallback = null
        onFallbackCallback = null
        releaseInternal()
        visibility = View.GONE
        cb?.invoke()
    }

    private fun releaseMediaPlayerOnly() {
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            runCatching { mp.setOnPreparedListener(null) }
            runCatching { mp.setOnCompletionListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
    }

    private fun releaseInternal() {
        playGeneration++
        pendingSurfaceHolder = null
        resolvedVideoUrl = null
        mainHandler.removeCallbacks(prepareTimeoutRunnable)
        releaseMediaPlayerOnly()
        val sv = surfaceView
        val cb = surfaceCallback
        surfaceView = null
        surfaceCallback = null
        if (sv != null && cb != null) {
            runCatching { sv.holder.removeCallback(cb) }
        }
        removeAllViews()
    }

    companion object {
        private const val TAG = "DemoVideo"
    }
}
