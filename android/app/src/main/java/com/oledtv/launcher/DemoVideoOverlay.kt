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
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class DemoVideoDecision {
    PLAY_STREAM,
    FALLBACK_WELCOME
}

enum class DemoKeyAction {
    PASS_THROUGH,
    CONSUME_BLOCKED,
    SKIP_DEMO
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
    const val MANUAL_REPLAY_TIMEOUT_MS = 10_000L
    const val DOWNLOAD_TIMEOUT_MS = 10_000
    const val REAL_BOOT_MAX_UPTIME_MS = 120_000L
    const val END_BLACK_HOLD_MS = 250L
    const val END_FADE_OUT_MS = 700L

    private val VOLUME_KEYCODES = setOf(
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE
    )

    val FIRST_BOOT_BLOCKED_KEYCODES = setOf(
        KeyEvent.KEYCODE_BACK,
        KeyEvent.KEYCODE_ESCAPE,
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_HOME
    )

    fun isRealTvBoot(elapsedRealtimeMs: Long): Boolean =
        elapsedRealtimeMs in 0L until REAL_BOOT_MAX_UPTIME_MS

    /**
     * Après installation ou mise à jour (`lastSeenVersionCode != currentVersionCode`),
     * arme `pendingFirstBootDemo = true` afin d'attendre le premier vrai redémarrage à froid.
     */
    fun resolvePendingAfterVersionCheck(
        lastSeenVersionCode: Int,
        currentVersionCode: Int,
        currentPending: Boolean
    ): Boolean = if (lastSeenVersionCode != currentVersionCode) true else currentPending

    fun shouldTriggerFirstBootDemo(
        pendingFirstBootDemo: Boolean,
        firstLaunchDemoDone: Boolean,
        elapsedRealtimeMs: Long,
        isHomeLaunch: Boolean = true
    ): Boolean = pendingFirstBootDemo && !firstLaunchDemoDone && isHomeLaunch && isRealTvBoot(elapsedRealtimeMs)

    /**
     * Décide comment gérer une touche télécommande pendant la lecture de la démo :
     * - Volume TV : toujours laissé passer (`PASS_THROUGH`).
     * - Premier boot (`isFirstBoot = true`) : bloque `BACK`, `DPAD_*`, `ENTER`/`DPAD_CENTER`, `HOME`, etc.
     * - Replay manuel (`isFirstBoot = false`) : quitte immédiatement sur `ACTION_DOWN`.
     */
    fun resolveKeyAction(
        demoPlaying: Boolean,
        isFirstBoot: Boolean,
        keyCode: Int,
        isActionDown: Boolean
    ): DemoKeyAction {
        if (!demoPlaying) return DemoKeyAction.PASS_THROUGH
        if (keyCode in VOLUME_KEYCODES) return DemoKeyAction.PASS_THROUGH
        if (isFirstBoot) {
            return DemoKeyAction.CONSUME_BLOCKED
        }
        return if (isActionDown) DemoKeyAction.SKIP_DEMO else DemoKeyAction.CONSUME_BLOCKED
    }

    fun evaluateEligibility(
        pendingFirstBootDemo: Boolean = true,
        firstLaunchDemoDone: Boolean,
        elapsedRealtimeMs: Long = 0L,
        isHomeLaunch: Boolean = true,
        perfScore: Int,
        isLowRamDevice: Boolean,
        performanceMode: Boolean,
        hasActiveNetwork: Boolean,
        videoUrl: String
    ): DemoVideoEligibility {
        if (!pendingFirstBootDemo || firstLaunchDemoDone) {
            return DemoVideoEligibility(DemoVideoDecision.FALLBACK_WELCOME, "already_done")
        }
        if (!isHomeLaunch || !isRealTvBoot(elapsedRealtimeMs)) {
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

class DemoHttpException(val httpCode: Int, val finalUrl: String) : Exception("HTTP $httpCode")

data class DemoDownloadResult(
    val file: File,
    val finalUrl: String,
    val httpCode: Int,
    val redirectCount: Int,
    val bytesDownloaded: Long,
    val contentLength: Long,
    val contentType: String?
)

/**
 * Résout manuellement les redirections HTTPS (301/302/303/307/308) et télécharge
 * la vidéo dans un fichier temporaire local afin que MediaPlayer lise un chemin local
 * sans subir les aléas TLS/buffering/redirects sur Android TV.
 */
object DemoVideoUrlResolver {
    const val MAX_REDIRECTS = 6
    const val CACHE_FILE_NAME = "demo_tv.mp4"
    const val MAX_FILE_BYTES = 25L * 1024L * 1024L
    private const val BUFFER_SIZE = 16 * 1024
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    fun isRedirectStatus(code: Int): Boolean = code in REDIRECT_CODES

    fun resolveRedirectTarget(
        currentUrl: String,
        locationHeader: String?,
        urlValidator: (String) -> Boolean = OtaUpdateParser::isSafeHttpsUrl
    ): String? {
        if (locationHeader.isNullOrBlank()) return null
        val resolved = runCatching { URL(URL(currentUrl), locationHeader.trim()).toString() }.getOrNull()
            ?: return null
        return resolved.takeIf { urlValidator(it) }
    }

    fun formatShortError(error: Throwable): String = when (error) {
        is DemoHttpException -> "HTTP ${error.httpCode}"
        is SocketTimeoutException -> "timeout réseau"
        is UnknownHostException -> "hors-ligne / DNS"
        is SSLException -> {
            val detail = error.message?.trim()?.take(32).orEmpty()
            if (detail.isNotEmpty()) "SSL: $detail" else "SSL"
        }
        else -> {
            val cls = error.javaClass.simpleName.ifBlank { "erreur" }
            val msg = error.message?.trim()?.take(40).orEmpty()
            if (msg.isNotEmpty()) "$cls: $msg" else cls
        }
    }

    fun formatMediaPlayerError(what: Int, extra: Int): String = "MP $what / $extra"

    fun downloadToFile(
        initialUrl: String,
        destFile: File,
        connectTimeoutMs: Int = DemoVideoPolicy.DOWNLOAD_TIMEOUT_MS,
        readTimeoutMs: Int = DemoVideoPolicy.DOWNLOAD_TIMEOUT_MS,
        isCancelled: () -> Boolean = { false },
        onLog: (String) -> Unit = {},
        urlValidator: (String) -> Boolean = OtaUpdateParser::isSafeHttpsUrl
    ): DemoDownloadResult {
        require(urlValidator(initialUrl)) { "URL non autorisée" }
        var currentUrl = initialUrl
        var redirects = 0
        var activeConn: HttpURLConnection? = null
        val tmpFile = File(destFile.parentFile, "${destFile.name}.tmp")
        try {
            while (redirects <= MAX_REDIRECTS) {
                if (isCancelled()) throw InterruptedException("Annulé")
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    setRequestProperty("User-Agent", "OLED-TV-Launcher/${BuildConfig.VERSION_NAME}")
                }
                val code = conn.responseCode
                if (isRedirectStatus(code)) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    val nextUrl = resolveRedirectTarget(currentUrl, location, urlValidator)
                        ?: throw IllegalStateException("Redirection invalide ($code) depuis $currentUrl")
                    onLog("HTTP $code redirect #${redirects + 1} -> $nextUrl")
                    currentUrl = nextUrl
                    redirects++
                } else {
                    val contentLength = conn.contentLengthLong
                    val contentType = conn.contentType
                    onLog("HTTP $code response: contentType=$contentType contentLength=$contentLength url=$currentUrl")
                    if (code !in 200..299) {
                        conn.disconnect()
                        throw DemoHttpException(code, currentUrl)
                    }
                    activeConn = conn
                    if (tmpFile.exists()) tmpFile.delete()
                    var totalBytes = 0L
                    val buffer = ByteArray(BUFFER_SIZE)
                    conn.inputStream.use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            while (true) {
                                if (isCancelled()) throw InterruptedException("Annulé")
                                val read = input.read(buffer)
                                if (read == -1) break
                                totalBytes += read
                                if (totalBytes > MAX_FILE_BYTES) {
                                    throw IllegalStateException("Fichier trop volumineux (>$MAX_FILE_BYTES octets)")
                                }
                                output.write(buffer, 0, read)
                            }
                            output.flush()
                        }
                    }
                    conn.disconnect()
                    activeConn = null
                    if (totalBytes <= 0L) {
                        throw IllegalStateException("Fichier vidéo vide")
                    }
                    if (destFile.exists()) destFile.delete()
                    if (!tmpFile.renameTo(destFile)) {
                        tmpFile.copyTo(destFile, overwrite = true)
                        tmpFile.delete()
                    }
                    if (!destFile.exists() || destFile.length() <= 0L) {
                        throw IllegalStateException("Fichier cache introuvable ou vide (${destFile.length()} o)")
                    }
                    return DemoDownloadResult(
                        file = destFile,
                        finalUrl = currentUrl,
                        httpCode = code,
                        redirectCount = redirects,
                        bytesDownloaded = totalBytes,
                        contentLength = contentLength,
                        contentType = contentType
                    )
                }
            }
            throw IllegalStateException("Trop de redirections (>$MAX_REDIRECTS)")
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            runCatching { destFile.delete() }
            throw t
        } finally {
            runCatching { activeConn?.disconnect() }
        }
    }
}

internal interface DemoPlayerHandle {
    fun setAudioAttributes()
    fun setDataSourceFromFile(file: File)
    fun setDisplayIfValid(): Boolean
    fun prepareAsync()
    fun setVideoScalingModeSafe()
    fun start()
    fun release()
}

internal object DemoPlayerSequencer {
    fun prepare(
        player: DemoPlayerHandle,
        file: File,
        isStillActive: () -> Boolean
    ): Boolean {
        if (!isStillActive()) return false
        player.setAudioAttributes()
        player.setDataSourceFromFile(file)
        if (!isStillActive()) {
            player.release()
            return false
        }
        if (!player.setDisplayIfValid()) {
            player.release()
            return false
        }
        player.prepareAsync()
        return true
    }

    fun handlePrepared(
        player: DemoPlayerHandle,
        isStillActive: () -> Boolean
    ): Boolean {
        if (!isStillActive()) {
            player.release()
            return false
        }
        runCatching { player.setVideoScalingModeSafe() }
        player.start()
        return true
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

    private var onBeforeFadeOutCallback: (() -> Unit)? = null
    private var onCompletedCallback: (() -> Unit)? = null
    private var onFallbackCallback: ((String) -> Unit)? = null
    private var active = false
    private var playbackStarted = false
    private var settled = false
    private var fadingOut = false
    private var isFirstBootPlayback = false
    private var playGeneration = 0
    private var activeTimeoutMs = DemoVideoPolicy.PREPARE_TIMEOUT_MS
    private var pendingSurfaceHolder: SurfaceHolder? = null
    private var downloadedFile: File? = null
    private var pendingFadeOutRunnable: Runnable? = null

    private val prepareTimeoutRunnable = Runnable {
        if (!active || playbackStarted || settled || fadingOut) return@Runnable
        Log.e(TAG, "Demo video prepare timeout (>${activeTimeoutMs} ms) downloaded=${downloadedFile != null} -> fallback")
        finishWithFallback("timeout")
    }

    init {
        setBackgroundColor(Color.BLACK)
        isClickable = true
        isFocusable = false
        visibility = View.GONE
    }

    fun isPlaying(): Boolean = active && !settled

    val isFirstBoot: Boolean get() = isFirstBootPlayback

    /**
     * Télécharge temporairement [videoUrl] dans `cacheDir/demo_tv.mp4` puis lit le fichier local
     * avec un watchdog [timeoutMs], et supprime le fichier dès la fin / skip / erreur.
     * - [isFirstBoot] : si true, interdit skipAndHide() (démo non-interruptible au premier boot).
     * - [onBeforeFadeOut] : appelé au début du maintien noir (#000000, ~250 ms) pour préparer le launcher en arrière-plan.
     * - [onCompleted] : appelé à la fin du fondu au noir (~700 ms) ou après skip immédiat.
     * - [onFallback] : appelé avec la raison courte si le téléchargement ou la lecture échoue.
     */
    fun play(
        videoUrl: String,
        timeoutMs: Long = DemoVideoPolicy.PREPARE_TIMEOUT_MS,
        isFirstBoot: Boolean = false,
        onBeforeFadeOut: (() -> Unit)? = null,
        onCompleted: () -> Unit,
        onFallback: (String) -> Unit
    ) {
        releaseInternal()
        if (!OtaUpdateParser.isSafeHttpsUrl(videoUrl)) {
            onFallback("URL invalide")
            return
        }

        active = true
        playbackStarted = false
        settled = false
        fadingOut = false
        isFirstBootPlayback = isFirstBoot
        val generation = ++playGeneration
        activeTimeoutMs = timeoutMs.coerceAtLeast(500L)
        pendingSurfaceHolder = null
        downloadedFile = null
        onBeforeFadeOutCallback = onBeforeFadeOut
        onCompletedCallback = onCompleted
        onFallbackCallback = onFallback

        animate().cancel()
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
                val file = downloadedFile
                if (file != null && file.exists() && mediaPlayer == null) {
                    startMediaPlayer(holder, file)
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

        val cacheFile = File(context.cacheDir, DemoVideoUrlResolver.CACHE_FILE_NAME)
        val ioTimeoutMs = activeTimeoutMs
            .coerceIn(2_000L, DemoVideoPolicy.DOWNLOAD_TIMEOUT_MS.toLong())
            .toInt()
        Thread({
            val result = runCatching {
                DemoVideoUrlResolver.downloadToFile(
                    initialUrl = videoUrl,
                    destFile = cacheFile,
                    connectTimeoutMs = ioTimeoutMs,
                    readTimeoutMs = ioTimeoutMs,
                    isCancelled = { generation != playGeneration || !active || settled },
                    onLog = { msg -> Log.i(TAG, msg) }
                )
            }
            mainHandler.post {
                if (generation != playGeneration || !active || settled) {
                    cleanupCacheFiles()
                    return@post
                }
                result.onSuccess { res ->
                    Log.i(
                        TAG,
                        "Demo downloaded: httpCode=${res.httpCode} redirects=${res.redirectCount} " +
                            "bytes=${res.bytesDownloaded} fileLen=${res.file.length()} " +
                            "contentType=${res.contentType} contentLength=${res.contentLength} finalUrl=${res.finalUrl}"
                    )
                    downloadedFile = res.file
                    val holder = pendingSurfaceHolder
                    if (holder != null && mediaPlayer == null) {
                        startMediaPlayer(holder, res.file)
                    }
                }.onFailure { err ->
                    val reason = DemoVideoUrlResolver.formatShortError(err)
                    Log.e(
                        TAG,
                        "Demo download failed ($reason): initialUrl=$videoUrl error=${err.javaClass.simpleName}: ${err.message}",
                        err
                    )
                    finishWithFallback(reason)
                }
            }
        }, "DemoVideoDownload").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Passe la vidéo sur appui touche utilisateur et enchaîne immédiatement sur onCompleted.
     * Bloqué automatiquement lorsque [isFirstBootPlayback] est true.
     */
    fun skipAndHide() {
        if (!active || settled || isFirstBootPlayback) return
        Log.i(TAG, "Demo video skipped by user")
        finishWithCompletedImmediate()
    }

    /**
     * Arrêt silencieux (onPause / onDestroy) sans déclencher les callbacks de transition.
     */
    fun cancelAndHide() {
        settled = true
        active = false
        playbackStarted = false
        fadingOut = false
        isFirstBootPlayback = false
        onBeforeFadeOutCallback = null
        onCompletedCallback = null
        onFallbackCallback = null
        releaseInternal()
        alpha = 1f
        visibility = View.GONE
    }

    private fun startMediaPlayer(holder: SurfaceHolder, file: File) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { startMediaPlayer(holder, file) }
            return
        }
        if (!active || settled) return
        if (!file.exists() || file.length() <= 0L) {
            val reason = "fichier vide (${file.length()} o)"
            Log.e(TAG, "MediaPlayer abort: $reason path=${file.absolutePath}")
            finishWithFallback(reason)
            return
        }
        val surface = holder.surface
        if (surface == null || !surface.isValid) {
            Log.w(TAG, "MediaPlayer deferred: surface invalid")
            return
        }

        val mp = MediaPlayer()
        mediaPlayer = mp
        val handle = object : DemoPlayerHandle {
            override fun setAudioAttributes() {
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
            }

            override fun setDataSourceFromFile(file: File) {
                runCatching {
                    FileInputStream(file).use { fis -> mp.setDataSource(fis.fd) }
                }.onFailure { fdErr ->
                    Log.w(TAG, "setDataSource(fd) fallback to path: ${fdErr.message}")
                    mp.setDataSource(file.absolutePath)
                }
            }

            override fun setDisplayIfValid(): Boolean {
                val currentSurface = holder.surface
                if (currentSurface == null || !currentSurface.isValid) {
                    Log.w(TAG, "Surface became invalid before setDisplay")
                    return false
                }
                mp.setDisplay(holder)
                return true
            }

            override fun prepareAsync() {
                mp.prepareAsync()
            }

            override fun setVideoScalingModeSafe() {
                mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            }

            override fun start() {
                mp.start()
            }

            override fun release() {
                releaseMediaPlayerOnly()
            }
        }
        try {
            mp.setOnPreparedListener { player ->
                if (!active || settled || mediaPlayer !== player) {
                    runCatching { player.release() }
                    return@setOnPreparedListener
                }
                mainHandler.removeCallbacks(prepareTimeoutRunnable)
                playbackStarted = true
                Log.i(TAG, "Demo video prepared (${player.videoWidth}x${player.videoHeight}, ${player.duration} ms) file=${file.name} len=${file.length()}")
                runCatching {
                    DemoPlayerSequencer.handlePrepared(handle) { active && !settled && mediaPlayer === player }
                }.onFailure { err ->
                    val reason = DemoVideoUrlResolver.formatShortError(err)
                    Log.e(TAG, "MediaPlayer start failed ($reason): file=${file.absolutePath} error=${err.message}", err)
                    finishWithFallback(reason)
                }
            }
            mp.setOnCompletionListener { player ->
                if (!active || settled || fadingOut || mediaPlayer !== player) return@setOnCompletionListener
                Log.i(TAG, "Demo video completed -> black hold (${DemoVideoPolicy.END_BLACK_HOLD_MS} ms) + fade (${DemoVideoPolicy.END_FADE_OUT_MS} ms)")
                finishWithSmoothBlackFade()
            }
            mp.setOnErrorListener { player, what, extra ->
                if (!active || settled || fadingOut || mediaPlayer !== player) return@setOnErrorListener true
                val reason = DemoVideoUrlResolver.formatMediaPlayerError(what, extra)
                Log.e(TAG, "MediaPlayer error ($reason): started=$playbackStarted file=${file.absolutePath} len=${file.length()}")
                if (!playbackStarted) {
                    finishWithFallback(reason)
                } else {
                    finishWithSmoothBlackFade()
                }
                true
            }
            DemoPlayerSequencer.prepare(handle, file) { active && !settled && mediaPlayer === mp }
        } catch (t: Throwable) {
            val reason = DemoVideoUrlResolver.formatShortError(t)
            Log.e(TAG, "MediaPlayer setup failed ($reason): file=${file.absolutePath} len=${file.length()} error=${t.javaClass.simpleName}: ${t.message}", t)
            finishWithFallback(reason)
        }
    }

    /**
     * Fin naturelle : libère MediaPlayer et SurfaceView pour exposer un écran noir pur #000000
     * pendant ~250 ms pendant que le launcher se prépare dessous, puis fondu alpha 1 → 0 sur ~700 ms.
     */
    private fun finishWithSmoothBlackFade() {
        if (settled || fadingOut) return
        fadingOut = true
        playbackStarted = false
        val fadeGen = playGeneration

        // Libère immédiatement MediaPlayer + SurfaceView + cache tout en gardant le fond #000000 opaque
        releasePlaybackAndSurfaceOnly()
        setBackgroundColor(Color.BLACK)
        visibility = View.VISIBLE
        alpha = 1f
        bringToFront()

        // Prépare l'écran cible du launcher sous le voile noir opaque
        val beforeFade = onBeforeFadeOutCallback
        onBeforeFadeOutCallback = null
        beforeFade?.invoke()

        val fadeRunnable = Runnable {
            pendingFadeOutRunnable = null
            if (settled || fadeGen != playGeneration) return@Runnable
            animate().cancel()
            animate()
                .alpha(0f)
                .setDuration(DemoVideoPolicy.END_FADE_OUT_MS)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    if (settled || fadeGen != playGeneration) return@withEndAction
                    settled = true
                    active = false
                    fadingOut = false
                    isFirstBootPlayback = false
                    val cb = onCompletedCallback
                    onCompletedCallback = null
                    onFallbackCallback = null
                    alpha = 1f
                    visibility = View.GONE
                    cb?.invoke()
                }
                .start()
        }
        pendingFadeOutRunnable = fadeRunnable
        mainHandler.postDelayed(fadeRunnable, DemoVideoPolicy.END_BLACK_HOLD_MS)
    }

    private fun finishWithCompletedImmediate() {
        if (settled) return
        settled = true
        active = false
        playbackStarted = false
        fadingOut = false
        isFirstBootPlayback = false
        val beforeFade = onBeforeFadeOutCallback
        val cb = onCompletedCallback
        onBeforeFadeOutCallback = null
        onCompletedCallback = null
        onFallbackCallback = null
        releaseInternal()
        alpha = 1f
        visibility = View.GONE
        beforeFade?.invoke()
        cb?.invoke()
    }

    private fun finishWithFallback(reason: String) {
        if (settled) return
        settled = true
        active = false
        playbackStarted = false
        fadingOut = false
        isFirstBootPlayback = false
        val cb = onFallbackCallback
        onBeforeFadeOutCallback = null
        onCompletedCallback = null
        onFallbackCallback = null
        releaseInternal()
        alpha = 1f
        visibility = View.GONE
        cb?.invoke(reason)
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

    private fun cleanupCacheFiles() {
        val dir = context.cacheDir ?: return
        runCatching { File(dir, DemoVideoUrlResolver.CACHE_FILE_NAME).delete() }
        runCatching { File(dir, "${DemoVideoUrlResolver.CACHE_FILE_NAME}.tmp").delete() }
    }

    private fun releasePlaybackAndSurfaceOnly() {
        pendingSurfaceHolder = null
        downloadedFile = null
        mainHandler.removeCallbacks(prepareTimeoutRunnable)
        releaseMediaPlayerOnly()
        cleanupCacheFiles()
        val sv = surfaceView
        val cb = surfaceCallback
        surfaceView = null
        surfaceCallback = null
        if (sv != null && cb != null) {
            runCatching { sv.holder.removeCallback(cb) }
        }
        removeAllViews()
    }

    private fun releaseInternal() {
        playGeneration++
        pendingFadeOutRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingFadeOutRunnable = null
        animate().cancel()
        releasePlaybackAndSurfaceOnly()
    }

    companion object {
        private const val TAG = "DemoVideo"
    }
}
