package com.oledtv.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Règles pures OAuth 2.0 PKCE + gestion de la source audio (testables hors Android).
 */
object SpotifyAuthMath {
    const val AUTHORIZE_ENDPOINT = "https://accounts.spotify.com/authorize"
    const val TOKEN_ENDPOINT = "https://accounts.spotify.com/api/token"
    const val API_BASE = "https://api.spotify.com/v1"
    const val SCOPES = "user-read-playback-state user-modify-playback-state user-read-currently-playing"

    const val SPOTIFY_TV_PACKAGE = "com.spotify.tv.android"
    const val SPOTIFY_MOBILE_PACKAGE = "com.spotify.music"

    const val TOKEN_REFRESH_MARGIN_MS = 120_000L
    const val POLL_INTERVAL_MS = 7_000L

    /**
     * Client ID Spotify embarqué par défaut (fallback si `DEFAULT_SPOTIFY_CLIENT_ID` n'est pas
     * injecté via `android/local.properties` ou variable d'environnement au moment du build).
     */
    const val DEFAULT_SPOTIFY_CLIENT_ID = ""

    /**
     * URL HTTPS du relais stateless de callback OAuth Spotify (fallback si `SPOTIFY_RELAY_CALLBACK_URL`
     * n'est pas injecté via `android/local.properties` / `BuildConfig`).
     * Vide par défaut = comportement historique en local (`http://<IP_TV>:<PORT>/spotify/callback`).
     */
    const val SPOTIFY_RELAY_CALLBACK_URL = ""

    data class RelayStatePayload(
        val tvCallbackUrl: String,
        val nonce: String
    )

    private const val PKCE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    private val CLIENT_ID_REGEX = Regex("^[a-zA-Z0-9]{16,64}$")

    fun resolveEffectiveClientId(customClientId: String?, defaultClientId: String?): String {
        val custom = customClientId?.trim().orEmpty()
        if (custom.isNotEmpty()) return custom
        return defaultClientId?.trim().orEmpty()
    }

    fun normalizeAudioSource(raw: String?): String = when (raw?.trim()?.lowercase()) {
        LauncherPrefs.AUDIO_SOURCE_SPOTIFY -> LauncherPrefs.AUDIO_SOURCE_SPOTIFY
        else -> LauncherPrefs.AUDIO_SOURCE_LOCAL
    }

    /**
     * Retourne true si les musiques locales / de Noël doivent être coupées ou mises en pause :
     * dès que la source Spotify est sélectionnée OU qu'une lecture Spotify active est détectée.
     */
    fun shouldSuppressLocalMusic(audioSource: String, spotifyIsPlaying: Boolean): Boolean =
        normalizeAudioSource(audioSource) == LauncherPrefs.AUDIO_SOURCE_SPOTIFY || spotifyIsPlaying

    /**
     * Retourne true si la pilule Spotify doit être affichée dans le header d'accueil :
     * uniquement lorsque la source audio active est Spotify (masquée en mode LOCAL).
     */
    fun shouldShowSpotifyMiniBar(audioSource: String): Boolean =
        normalizeAudioSource(audioSource) == LauncherPrefs.AUDIO_SOURCE_SPOTIFY

    fun isValidClientId(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        return CLIENT_ID_REGEX.matches(trimmed)
    }

    fun generateCodeVerifier(rng: SecureRandom = SecureRandom(), length: Int = 64): String {
        val safeLen = length.coerceIn(43, 128)
        val sb = StringBuilder(safeLen)
        repeat(safeLen) {
            sb.append(PKCE_CHARS[rng.nextInt(PKCE_CHARS.length)])
        }
        return sb.toString()
    }

    /**
     * RFC 7636 S256 : BASE64URL-ENCODE(SHA256(ASCII(code_verifier))) sans padding '='.
     */
    fun computeCodeChallenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun generateState(rng: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(16)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun constantTimeEquals(a: String?, b: String?): Boolean {
        if (a.isNullOrEmpty() || b.isNullOrEmpty()) return false
        return MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
    }

    fun buildCallbackUri(ip: String, port: Int): String =
        "http://${ip.trim()}:$port/spotify/callback"

    /**
     * Valide et normalise l'URL du relais HTTPS. Retourne "" si vide ou non-HTTPS.
     */
    fun resolveRelayCallbackUrl(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        if (!trimmed.startsWith("https://") || trimmed.length <= "https://".length) return ""
        if (trimmed.any { it.isWhitespace() }) return ""
        return trimmed
    }

    /**
     * Retourne le `redirect_uri` OAuth effectif : l'URL du relais HTTPS si actif,
     * sinon l'URL de callback locale de la TV.
     */
    fun resolveEffectiveRedirectUri(ip: String, port: Int, relayCallbackUrl: String?): String {
        val relay = resolveRelayCallbackUrl(relayCallbackUrl)
        return if (relay.isNotEmpty()) relay else buildCallbackUri(ip, port)
    }

    /**
     * Encode `{"tv":"http://<IP_TV>:<PORT>/spotify/callback","nonce":"<csrf>"}` en Base64URL sans padding.
     */
    fun encodeRelayState(tvCallbackUrl: String, nonce: String): String {
        val json = MiniJson.encode(
            mapOf("tv" to tvCallbackUrl.trim(), "nonce" to nonce.trim()),
            indent = 0
        )
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(json.toByteArray(Charsets.UTF_8))
    }

    /**
     * Décode un `state` relais Base64URL vers `RelayStatePayload`, ou `null` si invalide.
     */
    fun decodeRelayState(encodedState: String?): RelayStatePayload? {
        val clean = encodedState?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val jsonText = runCatching {
            String(Base64.getUrlDecoder().decode(clean), Charsets.UTF_8)
        }.getOrNull() ?: return null
        val obj = MiniJson.parseObject(jsonText) ?: return null
        val tv = (obj["tv"] as? String)?.trim().orEmpty()
        val nonce = (obj["nonce"] as? String)?.trim().orEmpty()
        if (tv.isEmpty() || nonce.isEmpty()) return null
        return RelayStatePayload(tvCallbackUrl = tv, nonce = nonce)
    }

    /**
     * Construit le paramètre `state` envoyé à Spotify `/authorize` :
     * - Relais actif : Base64URL(`{"tv":..., "nonce":...}`)
     * - Mode local : `nonce` brut
     */
    fun buildAuthorizeState(
        ip: String,
        port: Int,
        nonce: String,
        relayCallbackUrl: String?
    ): String {
        val relay = resolveRelayCallbackUrl(relayCallbackUrl)
        return if (relay.isNotEmpty()) {
            encodeRelayState(buildCallbackUri(ip, port), nonce)
        } else {
            nonce
        }
    }

    /**
     * Vérifie le `state` retourné sur `/spotify/callback` contre le `nonce` CSRF attendu.
     */
    fun verifyCallbackState(expectedNonce: String?, receivedState: String?): Boolean =
        constantTimeEquals(expectedNonce, receivedState)

    fun buildAuthorizeUrl(
        clientId: String,
        redirectUri: String,
        codeChallenge: String,
        state: String
    ): String {
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
        return "$AUTHORIZE_ENDPOINT" +
            "?client_id=${enc(clientId.trim())}" +
            "&response_type=code" +
            "&redirect_uri=${enc(redirectUri)}" +
            "&code_challenge_method=S256" +
            "&code_challenge=${enc(codeChallenge)}" +
            "&state=${enc(state)}" +
            "&scope=${enc(SCOPES)}"
    }

    fun shouldRefreshToken(
        expiresAtMs: Long,
        nowMs: Long,
        marginMs: Long = TOKEN_REFRESH_MARGIN_MS
    ): Boolean {
        if (expiresAtMs <= 0L) return true
        return nowMs >= (expiresAtMs - marginMs)
    }
}

data class SpotifyTokens(
    val accessToken: String,
    val refreshToken: String?,
    val expiresAtMs: Long
)

data class SpotifyPlaybackState(
    val isPlaying: Boolean = false,
    val trackTitle: String? = null,
    val artistName: String? = null,
    val albumName: String? = null,
    val deviceName: String? = null,
    val hasActiveDevice: Boolean = false
) {
    val hasTrack: Boolean get() = !trackTitle.isNullOrBlank()

    companion object {
        val IDLE = SpotifyPlaybackState()
    }
}

/**
 * Parseur JSON pur (testable hors Android) pour les réponses Spotify Accounts & Web API.
 */
object SpotifyApiParser {

    fun parseTokenResponse(jsonBody: String, nowMs: Long = System.currentTimeMillis()): SpotifyTokens? {
        val obj = MiniJson.parseObject(jsonBody) ?: return null
        val accessToken = (obj["access_token"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val refreshToken = (obj["refresh_token"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val expiresInSec = (obj["expires_in"] as? Number)?.toLong()?.coerceAtLeast(60L) ?: 3600L
        return SpotifyTokens(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtMs = nowMs + expiresInSec * 1000L
        )
    }

    fun parseErrorMessage(jsonBody: String?): String? {
        if (jsonBody.isNullOrBlank()) return null
        val obj = MiniJson.parseObject(jsonBody) ?: return null
        (obj["error_description"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val errField = obj["error"]
        if (errField is String && errField.isNotBlank()) return errField.trim()
        if (errField is Map<*, *>) {
            (errField["message"] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return null
    }

    fun parsePlaybackState(jsonBody: String?): SpotifyPlaybackState {
        if (jsonBody.isNullOrBlank()) return SpotifyPlaybackState.IDLE
        val root = MiniJson.parseObject(jsonBody) ?: return SpotifyPlaybackState.IDLE

        val isPlaying = (root["is_playing"] as? Boolean) ?: false
        val device = root["device"] as? Map<*, *>
        val deviceName = (device?.get("name") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val hasDevice = device != null

        val item = root["item"] as? Map<*, *>
        val trackTitle = (item?.get("name") as? String)?.trim()?.takeIf { it.isNotEmpty() }

        val artistsList = item?.get("artists") as? List<*>
        val artistNames = artistsList
            ?.mapNotNull { entry ->
                (entry as? Map<*, *>)?.get("name")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            }
            ?.joinToString(", ")
            ?.takeIf { it.isNotEmpty() }

        val showMap = item?.get("show") as? Map<*, *>
        val showPublisher = (showMap?.get("name") as? String)?.trim()?.takeIf { it.isNotEmpty() }

        val albumMap = item?.get("album") as? Map<*, *>
        val albumName = (albumMap?.get("name") as? String)?.trim()?.takeIf { it.isNotEmpty() }

        return SpotifyPlaybackState(
            isPlaying = isPlaying,
            trackTitle = trackTitle,
            artistName = artistNames ?: showPublisher,
            albumName = albumName,
            deviceName = deviceName,
            hasActiveDevice = hasDevice || trackTitle != null
        )
    }

    fun formatCompactSubtitle(state: SpotifyPlaybackState): String = when {
        state.hasTrack && !state.artistName.isNullOrBlank() -> state.artistName
        state.hasTrack && !state.deviceName.isNullOrBlank() -> state.deviceName
        state.hasTrack -> if (state.isPlaying) "En lecture" else "En pause"
        else -> "Ouvrir Spotify"
    }
}

/**
 * Contrôleur Spotify Web API ultra-léger (HttpURLConnection + OAuth 2.0 PKCE, zéro SDK tiers).
 *
 * Respecte strictement les règles de performance :
 * - Zéro service en arrière-plan.
 * - Polling léger (7 s) uniquement lorsque l'activité est au premier plan,
 *   que le compte Spotify est connecté et que la source audio Spotify est active.
 * - Arrêt immédiat dans onHostPause() / onHostStop().
 */
class SpotifyController(
    private val context: Context,
    private val prefs: LauncherPrefs
) {
    data class PendingPkceSession(
        val clientId: String,
        val redirectUri: String,
        val codeVerifier: String,
        val state: String,
        val createdAtMs: Long
    )

    companion object {
        private const val TIMEOUT_MS = 6500
        private const val PKCE_SESSION_TTL_MS = 10 * 60 * 1000L
        private const val USER_AGENT = "OLED-TV-Launcher/${BuildConfig.VERSION_NAME}"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val tokenLock = Any()
    private val mediaSessionBridge = MediaSessionSpotifyBridge(context).apply {
        onPlaybackUpdated = { state ->
            if (!isCloudOAuthMode) {
                this@SpotifyController.lastPlaybackState = state
                this@SpotifyController.onPlaybackUpdated?.invoke(state)
            }
        }
    }

    @Volatile
    private var hostActive = false

    @Volatile
    private var pollingScheduled = false

    @Volatile
    private var pollInFlight = false

    @Volatile
    var lastPlaybackState: SpotifyPlaybackState = SpotifyPlaybackState.IDLE
        private set

    @Volatile
    private var pendingPkce: PendingPkceSession? = null

    var onPlaybackUpdated: ((SpotifyPlaybackState) -> Unit)? = null
    var onAuthChanged: ((Boolean) -> Unit)? = null

    private val pollRunnable = object : Runnable {
        override fun run() {
            pollingScheduled = false
            if (!shouldPollNow()) return
            fetchPlaybackAsync(scheduleNext = true)
        }
    }

    val defaultClientId: String
        get() = BuildConfig.DEFAULT_SPOTIFY_CLIENT_ID
            .ifBlank { SpotifyAuthMath.DEFAULT_SPOTIFY_CLIENT_ID }
            .trim()

    val relayCallbackUrl: String
        get() = SpotifyAuthMath.resolveRelayCallbackUrl(
            BuildConfig.SPOTIFY_RELAY_CALLBACK_URL
                .ifBlank { SpotifyAuthMath.SPOTIFY_RELAY_CALLBACK_URL }
        )

    val isUsingRelay: Boolean
        get() = relayCallbackUrl.isNotEmpty()

    val customClientId: String
        get() = prefs.spotifyClientId.trim()

    val effectiveClientId: String
        get() = SpotifyAuthMath.resolveEffectiveClientId(customClientId, defaultClientId)

    val isUsingDefaultClientId: Boolean
        get() = customClientId.isEmpty() && SpotifyAuthMath.isValidClientId(defaultClientId)

    val hasValidClientId: Boolean
        get() = SpotifyAuthMath.isValidClientId(effectiveClientId)

    val isCloudOAuthMode: Boolean
        get() = prefs.spotifyCloudOAuthEnabled

    val isSpotifyTvInstalled: Boolean
        get() = MediaSessionSpotifyBridge.isSpotifyTvInstalled(context)

    val isNotificationAccessGranted: Boolean
        get() = MediaSessionListenerService.isNotificationListenerEnabled(context)

    val isReady: Boolean
        get() = if (isCloudOAuthMode) isConnected else (isSpotifyTvInstalled && isNotificationAccessGranted)

    val isConnected: Boolean
        get() = prefs.spotifyRefreshToken.isNotBlank() || prefs.spotifyAccessToken.isNotBlank()

    fun isSpotifyPlaying(): Boolean = if (isCloudOAuthMode) {
        isConnected && lastPlaybackState.isPlaying
    } else {
        mediaSessionBridge.lastPlaybackState.isPlaying
    }

    fun setCloudOAuthMode(enabled: Boolean) {
        prefs.spotifyCloudOAuthEnabled = enabled
        if (enabled) {
            mediaSessionBridge.stopListening()
            lastPlaybackState = SpotifyPlaybackState.IDLE
            syncPolling()
        } else {
            stopPolling()
            lastPlaybackState = mediaSessionBridge.lastPlaybackState
            syncPolling()
        }
        onPlaybackUpdated?.invoke(lastPlaybackState)
    }

    fun openSpotifyPlayStore(): Boolean = MediaSessionSpotifyBridge.openSpotifyPlayStore(context)

    fun openNotificationAccessSettings(): Boolean =
        MediaSessionListenerService.openNotificationListenerSettings(context)

    fun beginPkceFlow(ip: String, port: Int): Result<String> {
        val clientId = effectiveClientId
        if (!SpotifyAuthMath.isValidClientId(clientId)) {
            return Result.failure(
                IllegalStateException("Client ID Spotify manquant. Ouvre « Options avancées » pour renseigner un Client ID.")
            )
        }
        val verifier = SpotifyAuthMath.generateCodeVerifier()
        val challenge = SpotifyAuthMath.computeCodeChallenge(verifier)
        val nonce = SpotifyAuthMath.generateState()
        val activeRelayUrl = relayCallbackUrl
        val redirectUri = SpotifyAuthMath.resolveEffectiveRedirectUri(ip, port, activeRelayUrl)
        val authorizeState = SpotifyAuthMath.buildAuthorizeState(ip, port, nonce, activeRelayUrl)
        pendingPkce = PendingPkceSession(
            clientId = clientId,
            redirectUri = redirectUri,
            codeVerifier = verifier,
            state = nonce,
            createdAtMs = System.currentTimeMillis()
        )
        return Result.success(
            SpotifyAuthMath.buildAuthorizeUrl(
                clientId = clientId,
                redirectUri = redirectUri,
                codeChallenge = challenge,
                state = authorizeState
            )
        )
    }

    /**
     * Appelé sur le thread NanoHTTPD lors de la redirection `/spotify/callback`.
     * Vérifie le paramètre `state` (anti-CSRF) puis échange le `code` contre les tokens PKCE.
     */
    fun completePkceCallback(code: String?, state: String?): Result<Unit> {
        val session = pendingPkce
        if (session == null || System.currentTimeMillis() - session.createdAtMs > PKCE_SESSION_TTL_MS) {
            pendingPkce = null
            return Result.failure(IllegalStateException("Session d’authentification expirée. Recommence depuis le portail."))
        }
        if (!SpotifyAuthMath.verifyCallbackState(session.state, state)) {
            return Result.failure(IllegalArgumentException("Paramètre state OAuth invalide."))
        }
        val cleanCode = code?.trim().orEmpty()
        if (cleanCode.isEmpty()) {
            return Result.failure(IllegalArgumentException("Code d’autorisation Spotify manquant."))
        }
        // Consomme la session PKCE à usage unique
        pendingPkce = null

        val tokenRes = exchangeAuthorizationCode(
            clientId = session.clientId,
            code = cleanCode,
            redirectUri = session.redirectUri,
            codeVerifier = session.codeVerifier
        )
        return tokenRes.map { tokens ->
            synchronized(tokenLock) {
                prefs.saveSpotifyTokens(
                    accessToken = tokens.accessToken,
                    refreshToken = tokens.refreshToken ?: prefs.spotifyRefreshToken,
                    expiresAtMs = tokens.expiresAtMs
                )
            }
            mainHandler.post {
                onAuthChanged?.invoke(true)
                syncPolling()
                if (hostActive) {
                    fetchPlaybackAsync(scheduleNext = shouldPollNow())
                }
            }
        }
    }

    fun disconnect() {
        synchronized(tokenLock) {
            pendingPkce = null
            prefs.clearSpotifyTokens()
        }
        lastPlaybackState = SpotifyPlaybackState.IDLE
        stopPolling()
        mainHandler.post {
            onPlaybackUpdated?.invoke(SpotifyPlaybackState.IDLE)
            onAuthChanged?.invoke(false)
        }
    }

    fun onHostResume() {
        hostActive = true
        syncPolling()
    }

    fun onHostPause() {
        hostActive = false
        stopPolling()
        mediaSessionBridge.stopListening()
    }

    fun onHostStop() {
        hostActive = false
        stopPolling()
        mediaSessionBridge.stopListening()
    }

    fun onHostDestroy() {
        hostActive = false
        stopPolling()
        mediaSessionBridge.stopListening()
        networkExecutor.shutdownNow()
    }

    fun syncPolling() {
        if (!isCloudOAuthMode) {
            stopPolling()
            if (hostActive) {
                mediaSessionBridge.startListening()
                val current = mediaSessionBridge.lastPlaybackState
                if (current != lastPlaybackState) {
                    lastPlaybackState = current
                    onPlaybackUpdated?.invoke(current)
                }
            } else {
                mediaSessionBridge.stopListening()
            }
            return
        }
        mediaSessionBridge.stopListening()
        if (shouldPollNow()) {
            if (!pollingScheduled && !pollInFlight) {
                fetchPlaybackAsync(scheduleNext = true)
            }
        } else {
            stopPolling()
        }
    }

    private fun shouldPollNow(): Boolean =
        hostActive && isCloudOAuthMode && isConnected && prefs.audioSource == LauncherPrefs.AUDIO_SOURCE_SPOTIFY

    private fun stopPolling() {
        pollingScheduled = false
        mainHandler.removeCallbacks(pollRunnable)
    }

    private fun scheduleNextPoll() {
        if (!shouldPollNow()) return
        mainHandler.removeCallbacks(pollRunnable)
        pollingScheduled = true
        mainHandler.postDelayed(pollRunnable, SpotifyAuthMath.POLL_INTERVAL_MS)
    }

    fun fetchPlaybackAsync(scheduleNext: Boolean = false) {
        if (!isConnected) return
        if (pollInFlight) return
        pollInFlight = true
        runCatching {
            networkExecutor.execute {
                val state = runCatching { fetchCurrentPlaybackSync() }.getOrNull()
                pollInFlight = false
                mainHandler.post {
                    if (state != null) {
                        lastPlaybackState = state
                        onPlaybackUpdated?.invoke(state)
                    }
                    if (scheduleNext) {
                        scheduleNextPoll()
                    }
                }
            }
        }.onFailure {
            pollInFlight = false
        }
    }

    fun togglePlayPauseAsync(onResult: (Result<Boolean>) -> Unit) {
        if (!isCloudOAuthMode) {
            val res = mediaSessionBridge.togglePlayPause()
            res.onSuccess { playing ->
                lastPlaybackState = lastPlaybackState.copy(isPlaying = playing)
                onPlaybackUpdated?.invoke(lastPlaybackState)
            }
            onResult(res)
            return
        }
        val targetPlaying = !lastPlaybackState.isPlaying
        runCatching {
            networkExecutor.execute {
                val endpoint = if (targetPlaying) {
                    "${SpotifyAuthMath.API_BASE}/me/player/play"
                } else {
                    "${SpotifyAuthMath.API_BASE}/me/player/pause"
                }
                val res = executeAuthorizedCommand("PUT", endpoint)
                val updated = if (res.isSuccess) {
                    lastPlaybackState = lastPlaybackState.copy(isPlaying = targetPlaying)
                    // Rafraîchit l'état réel après un court délai
                    mainHandler.postDelayed({ fetchPlaybackAsync(scheduleNext = false) }, 650L)
                    Result.success(targetPlaying)
                } else {
                    Result.failure(res.exceptionOrNull() ?: IllegalStateException("Erreur Spotify"))
                }
                mainHandler.post {
                    onPlaybackUpdated?.invoke(lastPlaybackState)
                    onResult(updated)
                }
            }
        }
    }

    fun skipNextAsync(onResult: (Result<Unit>) -> Unit) {
        if (!isCloudOAuthMode) {
            onResult(mediaSessionBridge.skipNext())
            return
        }
        runCatching {
            networkExecutor.execute {
                val res = executeAuthorizedCommand("POST", "${SpotifyAuthMath.API_BASE}/me/player/next")
                if (res.isSuccess) {
                    mainHandler.postDelayed({ fetchPlaybackAsync(scheduleNext = false) }, 650L)
                }
                mainHandler.post { onResult(res) }
            }
        }
    }

    fun launchSpotifyTvApp(): Boolean {
        val packages = listOf(SpotifyAuthMath.SPOTIFY_TV_PACKAGE, SpotifyAuthMath.SPOTIFY_MOBILE_PACKAGE)
        for (pkg in packages) {
            if (AppRepository.launchApp(context, pkg)) return true
        }
        return false
    }

    private fun exchangeAuthorizationCode(
        clientId: String,
        code: String,
        redirectUri: String,
        codeVerifier: String
    ): Result<SpotifyTokens> = runCatching {
        val form = mapOf(
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to redirectUri,
            "client_id" to clientId,
            "code_verifier" to codeVerifier
        )
        postTokenRequest(form)
    }

    private fun refreshAccessTokenSync(): String? = synchronized(tokenLock) {
        val now = System.currentTimeMillis()
        val currentAccess = prefs.spotifyAccessToken
        val currentExpires = prefs.spotifyTokenExpiresAtMs
        if (currentAccess.isNotBlank() && !SpotifyAuthMath.shouldRefreshToken(currentExpires, now)) {
            return@synchronized currentAccess
        }
        val refreshToken = prefs.spotifyRefreshToken
        val clientId = effectiveClientId
        if (refreshToken.isBlank() || !SpotifyAuthMath.isValidClientId(clientId)) {
            return@synchronized currentAccess.takeIf { it.isNotBlank() }
        }
        val form = mapOf(
            "grant_type" to "refresh_token",
            "refresh_token" to refreshToken,
            "client_id" to clientId
        )
        return@synchronized runCatching {
            val tokens = postTokenRequest(form)
            prefs.saveSpotifyTokens(
                accessToken = tokens.accessToken,
                refreshToken = tokens.refreshToken ?: refreshToken,
                expiresAtMs = tokens.expiresAtMs
            )
            tokens.accessToken
        }.getOrElse { err ->
            val msg = err.message.orEmpty().lowercase()
            if (msg.contains("invalid_grant") || msg.contains("revoked")) {
                prefs.clearSpotifyTokens()
                lastPlaybackState = SpotifyPlaybackState.IDLE
                mainHandler.post {
                    onPlaybackUpdated?.invoke(SpotifyPlaybackState.IDLE)
                    onAuthChanged?.invoke(false)
                }
            }
            null
        }
    }

    private fun postTokenRequest(params: Map<String, String>): SpotifyTokens {
        val body = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val conn = (URL(SpotifyAuthMath.TOKEN_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = SpotifyApiParser.parseErrorMessage(responseText) ?: "HTTP $code"
                throw IllegalStateException("Erreur Spotify ($msg)")
            }
            SpotifyApiParser.parseTokenResponse(responseText)
                ?: throw IllegalStateException("Réponse token Spotify invalide")
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchCurrentPlaybackSync(): SpotifyPlaybackState? {
        var token = refreshAccessTokenSync() ?: return null
        repeat(2) { attempt ->
            val conn = (URL("${SpotifyAuthMath.API_BASE}/me/player").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                when (val code = conn.responseCode) {
                    204 -> return SpotifyPlaybackState.IDLE
                    in 200..299 -> {
                        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        return SpotifyApiParser.parsePlaybackState(body)
                    }
                    401 -> {
                        if (attempt == 0) {
                            synchronized(tokenLock) { prefs.spotifyTokenExpiresAtMs = 0L }
                            token = refreshAccessTokenSync() ?: return null
                        } else {
                            return null
                        }
                    }
                    else -> return null
                }
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun executeAuthorizedCommand(method: String, endpoint: String): Result<Unit> {
        var token = refreshAccessTokenSync()
            ?: return Result.failure(IllegalStateException("Compte Spotify non connecté"))
        repeat(2) { attempt ->
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                doOutput = true
                setFixedLengthStreamingMode(0)
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Length", "0")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                val code = conn.responseCode
                if (code in 200..299) {
                    return Result.success(Unit)
                }
                if (code == 401 && attempt == 0) {
                    synchronized(tokenLock) { prefs.spotifyTokenExpiresAtMs = 0L }
                    token = refreshAccessTokenSync()
                        ?: return Result.failure(IllegalStateException("Session Spotify expirée"))
                } else {
                    val errText = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    val friendly = when (code) {
                        403 -> "Spotify Premium requis pour contrôler la lecture"
                        404 -> "Aucun appareil Spotify actif — ouvre Spotify TV"
                        429 -> "Trop de requêtes Spotify — réessaie dans un instant"
                        else -> SpotifyApiParser.parseErrorMessage(errText) ?: "Erreur Spotify (HTTP $code)"
                    }
                    return Result.failure(IllegalStateException(friendly))
                }
            } catch (t: Throwable) {
                return Result.failure(IllegalStateException("Réseau indisponible", t))
            } finally {
                conn.disconnect()
            }
        }
        return Result.failure(IllegalStateException("Échec commande Spotify"))
    }
}
