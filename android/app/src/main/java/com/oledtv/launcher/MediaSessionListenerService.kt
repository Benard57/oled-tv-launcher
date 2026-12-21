package com.oledtv.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService

/**
 * Logique pure (testable hors Android) pour l'écoute Spotify TV via MediaSessionManager
 * et la détection de la permission NotificationListenerService.
 */
object MediaSessionSpotifyMath {
    const val SPOTIFY_TV_PACKAGE = "com.spotify.tv.android"
    const val SPOTIFY_MOBILE_PACKAGE = "com.spotify.music"
    const val SPOTIFY_PLAY_STORE_URI = "market://details?id=$SPOTIFY_TV_PACKAGE"
    const val SPOTIFY_PLAY_STORE_WEB_URL = "https://play.google.com/store/apps/details?id=$SPOTIFY_TV_PACKAGE"
    const val LISTENER_CLASS_NAME = "com.oledtv.launcher.MediaSessionListenerService"
    const val LISTENER_SHORT_CLASS_NAME = ".MediaSessionListenerService"

    fun isSpotifyPackage(packageName: String?): Boolean {
        val pkg = packageName?.trim().orEmpty()
        return pkg == SPOTIFY_TV_PACKAGE || pkg == SPOTIFY_MOBILE_PACKAGE
    }

    fun isPlayingPlaybackState(state: Int?): Boolean = state == PlaybackState.STATE_PLAYING

    /**
     * Choisit l'index de la meilleure session Spotify parmi les sessions actives :
     * 1. `com.spotify.tv.android` en lecture active
     * 2. `com.spotify.tv.android` en pause / prête
     * 3. `com.spotify.music` en lecture active
     * 4. `com.spotify.music` en pause / prête
     * Retourne -1 si aucune session Spotify n'est présente.
     */
    fun pickBestSpotifySessionIndex(
        packages: List<String?>,
        playingFlags: List<Boolean>
    ): Int {
        var tvPlaying = -1
        var tvAny = -1
        var mobilePlaying = -1
        var mobileAny = -1
        for (i in packages.indices) {
            val pkg = packages[i]?.trim().orEmpty()
            val playing = playingFlags.getOrNull(i) == true
            when (pkg) {
                SPOTIFY_TV_PACKAGE -> {
                    if (playing && tvPlaying < 0) tvPlaying = i
                    if (tvAny < 0) tvAny = i
                }
                SPOTIFY_MOBILE_PACKAGE -> {
                    if (playing && mobilePlaying < 0) mobilePlaying = i
                    if (mobileAny < 0) mobileAny = i
                }
            }
        }
        return when {
            tvPlaying >= 0 -> tvPlaying
            tvAny >= 0 -> tvAny
            mobilePlaying >= 0 -> mobilePlaying
            mobileAny >= 0 -> mobileAny
            else -> -1
        }
    }

    /**
     * Vérifie si notre NotificationListenerService est autorisé dans `enabled_notification_listeners`.
     * Supporte les deux éditions (`com.oledtv.launcher` et `com.oledtv.launcher.tv`) ainsi que
     * les formes courtes (`pkg/.MediaSessionListenerService`) et complètes.
     */
    fun isListenerEnabledInFlatSetting(
        enabledListenersFlat: String?,
        packageName: String,
        serviceClassName: String = LISTENER_CLASS_NAME
    ): Boolean {
        if (enabledListenersFlat.isNullOrBlank() || packageName.isBlank()) return false
        val pkg = packageName.trim()
        val fullTarget = "$pkg/$serviceClassName"
        val shortTarget = "$pkg/$LISTENER_SHORT_CLASS_NAME"
        val shortFromFull = if (serviceClassName.startsWith("$pkg.")) {
            "$pkg/${serviceClassName.removePrefix(pkg)}"
        } else {
            null
        }
        return enabledListenersFlat.split(':').any { rawEntry ->
            val entry = rawEntry.trim()
            entry == fullTarget || entry == shortTarget || (shortFromFull != null && entry == shortFromFull)
        }
    }

    fun buildAdbEnableCommand(packageName: String): String =
        "adb shell cmd notification allow_listener ${packageName.trim()}/$LISTENER_CLASS_NAME"

    fun buildPlaybackState(
        isPlaying: Boolean,
        title: String?,
        artist: String?,
        album: String?,
        hasSession: Boolean
    ): SpotifyPlaybackState {
        if (!hasSession) return SpotifyPlaybackState.IDLE
        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        val cleanArtist = artist?.trim()?.takeIf { it.isNotEmpty() }
        val cleanAlbum = album?.trim()?.takeIf { it.isNotEmpty() }
        return SpotifyPlaybackState(
            isPlaying = isPlaying,
            trackTitle = cleanTitle,
            artistName = cleanArtist,
            albumName = cleanAlbum,
            deviceName = "Spotify TV",
            hasActiveDevice = true
        )
    }

    fun resolveMiniBarSubtitle(
        state: SpotifyPlaybackState,
        spotifyInstalled: Boolean,
        listenerGranted: Boolean,
        cloudOAuthMode: Boolean,
        cloudConnected: Boolean
    ): String {
        if (cloudOAuthMode) {
            return if (!cloudConnected) {
                "Connecter (QR)"
            } else {
                SpotifyApiParser.formatCompactSubtitle(state)
            }
        }
        return when {
            !spotifyInstalled -> "Installer Spotify TV"
            !listenerGranted -> "Autoriser l’accès"
            else -> SpotifyApiParser.formatCompactSubtitle(state)
        }
    }
}

/**
 * Service minimal requis par Android pour accéder à `MediaSessionManager.getActiveSessions(...)`.
 * Ne traite aucune notification en arrière-plan : zéro polling, zéro allocation inutile.
 */
class MediaSessionListenerService : NotificationListenerService() {

    companion object {
        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, MediaSessionListenerService::class.java)

        fun isNotificationListenerEnabled(context: Context): Boolean {
            val flat = runCatching {
                Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            }.getOrNull()
            return MediaSessionSpotifyMath.isListenerEnabledInFlatSetting(
                enabledListenersFlat = flat,
                packageName = context.packageName
            )
        }

        fun openNotificationListenerSettings(context: Context): Boolean {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
    }
}

/**
 * Pont événementiel vers `MediaSessionManager` pour écouter et piloter `com.spotify.tv.android`
 * localement sans compte OAuth ni réseau.
 *
 * Actif uniquement lorsque l'activité est au premier plan (`startListening` / `stopListening`).
 */
class MediaSessionSpotifyBridge(private val context: Context) {

    companion object {
        @Suppress("DEPRECATION")
        fun isSpotifyTvInstalled(context: Context): Boolean {
            val pm = context.packageManager
            val hasPackage = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        MediaSessionSpotifyMath.SPOTIFY_TV_PACKAGE,
                        PackageManager.PackageInfoFlags.of(0L)
                    )
                } else {
                    pm.getPackageInfo(MediaSessionSpotifyMath.SPOTIFY_TV_PACKAGE, 0)
                }
                true
            }.getOrDefault(false)
            if (hasPackage) return true
            return pm.getLeanbackLaunchIntentForPackage(MediaSessionSpotifyMath.SPOTIFY_TV_PACKAGE) != null ||
                pm.getLaunchIntentForPackage(MediaSessionSpotifyMath.SPOTIFY_TV_PACKAGE) != null
        }

        fun openSpotifyPlayStore(context: Context): Boolean {
            val marketIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse(MediaSessionSpotifyMath.SPOTIFY_PLAY_STORE_URI)
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(marketIntent); true }.getOrDefault(false)) {
                return true
            }
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse(MediaSessionSpotifyMath.SPOTIFY_PLAY_STORE_WEB_URL)
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching { context.startActivity(webIntent); true }.getOrDefault(false)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mediaSessionManager: MediaSessionManager? =
        runCatching { context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager }
            .getOrNull()

    private var listening = false
    private var activeController: MediaController? = null

    @Volatile
    var lastPlaybackState: SpotifyPlaybackState = SpotifyPlaybackState.IDLE
        private set

    val hasActiveSession: Boolean
        get() = activeController != null

    var onPlaybackUpdated: ((SpotifyPlaybackState) -> Unit)? = null

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        mainHandler.post {
            bindBestSession(controllers.orEmpty())
        }
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishFromController(activeController)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishFromController(activeController)
        }

        override fun onSessionDestroyed() {
            detachController()
            publishState(SpotifyPlaybackState.IDLE)
        }
    }

    fun startListening() {
        val manager = mediaSessionManager ?: return
        if (!MediaSessionListenerService.isNotificationListenerEnabled(context)) {
            stopListening()
            return
        }
        val component = MediaSessionListenerService.componentName(context)
        if (!listening) {
            val registered = runCatching {
                manager.addOnActiveSessionsChangedListener(sessionsChangedListener, component, mainHandler)
                true
            }.getOrDefault(false)
            if (!registered) {
                detachController()
                publishState(SpotifyPlaybackState.IDLE)
                return
            }
            listening = true
        }
        refreshActiveSessions()
    }

    fun refreshActiveSessions() {
        val manager = mediaSessionManager ?: return
        if (!MediaSessionListenerService.isNotificationListenerEnabled(context)) {
            detachController()
            publishState(SpotifyPlaybackState.IDLE)
            return
        }
        val component = MediaSessionListenerService.componentName(context)
        val controllers = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
        bindBestSession(controllers)
    }

    fun stopListening() {
        if (listening) {
            runCatching {
                mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            }
            listening = false
        }
        detachController()
    }

    fun togglePlayPause(): Result<Boolean> {
        val controller = activeController
            ?: return Result.failure(IllegalStateException("Lance Spotify TV pour démarrer la lecture"))
        val currentlyPlaying = MediaSessionSpotifyMath.isPlayingPlaybackState(controller.playbackState?.state)
        return runCatching {
            if (currentlyPlaying) {
                controller.transportControls.pause()
                false
            } else {
                controller.transportControls.play()
                true
            }
        }
    }

    fun skipNext(): Result<Unit> {
        val controller = activeController
            ?: return Result.failure(IllegalStateException("Lance Spotify TV pour démarrer la lecture"))
        return runCatching {
            controller.transportControls.skipToNext()
        }
    }

    private fun bindBestSession(controllers: List<MediaController>) {
        val packages = controllers.map { it.packageName }
        val playingFlags = controllers.map {
            MediaSessionSpotifyMath.isPlayingPlaybackState(it.playbackState?.state)
        }
        val bestIdx = MediaSessionSpotifyMath.pickBestSpotifySessionIndex(packages, playingFlags)
        val selected = if (bestIdx in controllers.indices) controllers[bestIdx] else null

        if (selected?.sessionToken == activeController?.sessionToken) {
            publishFromController(activeController)
            return
        }

        detachController()
        if (selected != null) {
            activeController = selected
            runCatching { selected.registerCallback(controllerCallback, mainHandler) }
            publishFromController(selected)
        } else {
            publishState(SpotifyPlaybackState.IDLE)
        }
    }

    private fun detachController() {
        val prev = activeController ?: return
        runCatching { prev.unregisterCallback(controllerCallback) }
        activeController = null
    }

    private fun publishFromController(controller: MediaController?) {
        if (controller == null) {
            publishState(SpotifyPlaybackState.IDLE)
            return
        }
        val meta = controller.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val isPlaying = MediaSessionSpotifyMath.isPlayingPlaybackState(controller.playbackState?.state)
        val nextState = MediaSessionSpotifyMath.buildPlaybackState(
            isPlaying = isPlaying,
            title = title,
            artist = artist,
            album = album,
            hasSession = true
        )
        publishState(nextState)
    }

    private fun publishState(state: SpotifyPlaybackState) {
        if (state == lastPlaybackState) return
        lastPlaybackState = state
        onPlaybackUpdated?.invoke(state)
    }
}
