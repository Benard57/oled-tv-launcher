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
    const val PREPARE_TIMEOUT_MS = 2_000L
    const val MANUAL_REPLAY_TIMEOUT_MS = 4_000L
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

/**
 * Overlay plein écran ultra-léger (MediaPlayer + SurfaceView natifs, zéro dépendance)
 * pour la vidéo de démo produit jouée une seule fois au tout premier lancement.
 *
 * - Crée sa SurfaceView uniquement pendant la lecture et la détruit immédiatement après.
 * - Watchdog strict de 2 000 ms sur onPrepared pour éviter tout écran noir si le réseau rame.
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

    private val prepareTimeoutRunnable = Runnable {
        if (!active || playbackStarted || settled) return@Runnable
        Log.w(TAG, "Demo video prepare timeout (>${DemoVideoPolicy.PREPARE_TIMEOUT_MS} ms) -> fallback")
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

        mainHandler.postDelayed(prepareTimeoutRunnable, timeoutMs.coerceAtLeast(500L))

        val cb = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (!active || settled) return
                startMediaPlayer(holder, videoUrl)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                releaseMediaPlayerOnly()
            }
        }
        surfaceCallback = cb
        sv.holder.addCallback(cb)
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
                Log.i(TAG, "Demo video prepared (${player.videoWidth}x${player.videoHeight}, ${player.duration} ms)")
                runCatching { player.start() }.onFailure { err ->
                    Log.w(TAG, "Demo video start failed: ${err.message}")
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
                Log.w(TAG, "Demo video MediaPlayer error what=$what extra=$extra started=$playbackStarted")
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
            Log.w(TAG, "Demo video setup failed: ${t.message}")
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
        private const val TAG = "DemoVideoOverlay"
    }
}
