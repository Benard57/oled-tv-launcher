package com.oledtv.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLDecoder
import java.security.SecureRandom

/**
 * Routage pur (testable hors Android) du mini serveur HTTP local.
 */
object LocalServerRoutes {
    enum class Action {
        INDEX,
        STATE,
        UPLOAD_PHOTO,
        UPLOAD_AUDIO,
        WEATHER_SEARCH,
        WEATHER_SET,
        CONFIG_EXPORT,
        CONFIG_IMPORT,
        SLIDESHOW_CONFIG,
        SPOTIFY_START,
        SPOTIFY_CONFIG,
        SPOTIFY_DISCONNECT,
        SPOTIFY_CALLBACK
    }

    data class ParsedRoute(val token: String, val action: Action)

    private val ROUTE_REGEX = Regex(
        "^/u/([0-9a-f]{32})(?:/(upload|upload-audio|state|weather/search|weather|config/export|config/import|slideshow/config|spotify/start|spotify/config|spotify/disconnect))?/?$"
    )
    private val SPOTIFY_CALLBACK_REGEX = Regex("^/spotify/callback/?$")

    fun parse(uri: String): ParsedRoute? {
        if (SPOTIFY_CALLBACK_REGEX.matches(uri)) {
            return ParsedRoute("", Action.SPOTIFY_CALLBACK)
        }
        val m = ROUTE_REGEX.matchEntire(uri) ?: return null
        val token = m.groupValues[1]
        val action = when (m.groupValues[2]) {
            "" -> Action.INDEX
            "state" -> Action.STATE
            "upload" -> Action.UPLOAD_PHOTO
            "upload-audio" -> Action.UPLOAD_AUDIO
            "weather/search" -> Action.WEATHER_SEARCH
            "weather" -> Action.WEATHER_SET
            "config/export" -> Action.CONFIG_EXPORT
            "config/import" -> Action.CONFIG_IMPORT
            "slideshow/config" -> Action.SLIDESHOW_CONFIG
            "spotify/start" -> Action.SPOTIFY_START
            "spotify/config" -> Action.SPOTIFY_CONFIG
            "spotify/disconnect" -> Action.SPOTIFY_DISCONNECT
            else -> return null
        }
        return ParsedRoute(token, action)
    }

    fun escapeHtml(raw: String): String = buildString(raw.length + 8) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    fun sanitizeUploadedFileName(raw: String?, fallback: String): String {
        val decoded = raw?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            .orEmpty()
        return decoded.ifEmpty { fallback }
    }

    /**
     * Parse l'en-tête optionnel `X-Crop-Rect: x,y,w,h` (coordonnées normalisées 0..1).
     */
    fun parseCropRect(raw: String?): Upscaler4K.NormalizedCropRect? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(',')
        if (parts.size != 4) return null
        val x = parts[0].trim().toFloatOrNull() ?: return null
        val y = parts[1].trim().toFloatOrNull() ?: return null
        val w = parts[2].trim().toFloatOrNull() ?: return null
        val h = parts[3].trim().toFloatOrNull() ?: return null
        if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite()) return null
        if (x < 0f || y < 0f || w <= 0.01f || h <= 0.01f || x >= 1f || y >= 1f) return null
        return Upscaler4K.NormalizedCropRect(
            x = x.coerceIn(0f, 1f),
            y = y.coerceIn(0f, 1f),
            w = w.coerceIn(0.01f, 1f - x.coerceIn(0f, 1f)),
            h = h.coerceIn(0.01f, 1f - y.coerceIn(0f, 1f))
        )
    }
}

/**
 * Mini-serveur HTTP local embarqué pour configurer la TV depuis le téléphone sur le Wi-Fi local :
 * - Upload de photos de diaporama (adaptation 4K)
 * - Upload de musiques d'ambiance (.mp3, .ogg, .m4a, .wav, .flac, .aac, .opus)
 * - Recherche et édition de la ville météo (Open-Meteo à la demande)
 * - Export / Import de la configuration `.json`
 *
 * Zéro cloud, zéro service persistant : démarré UNIQUEMENT quand l'écran QR est affiché
 * et arrêté immédiatement à sa fermeture.
 */
class LocalUploadServer private constructor(
    private val context: Context,
    port: Int,
    private val listener: Listener
) : NanoHTTPD(port) {

    data class PortalStatus(
        val weatherCity: String,
        val photoCount: Int,
        val musicCount: Int,
        val currentSeason: String = AmbientMusicMath.SEASON_WINTER,
        val currentSeasonLabel: String = "Hiver",
        val missingWinterSlots: List<String> = emptyList(),
        val spotifyConnected: Boolean = false,
        val spotifyClientId: String = "",
        val spotifyHasClientId: Boolean = false,
        val spotifyUsingDefaultClientId: Boolean = false,
        val audioSource: String = LauncherPrefs.AUDIO_SOURCE_LOCAL,
        val photoDenoiseLevel: String = Upscaler4K.DenoiseLevel.DEFAULT.key,
        val slideshowShuffle: Boolean = false
    )

    interface Listener {
        fun onPageOpened()
        fun onUploadProgress(progress: Float, batchIndex: Int, batchTotal: Int, kind: String)
        fun onUploadReceived(
            tempFile: File,
            batchIndex: Int,
            batchTotal: Int,
            cropRect: Upscaler4K.NormalizedCropRect? = null,
            denoiseLevel: Upscaler4K.DenoiseLevel? = null
        )
        fun onSlideshowConfigUpdated(shuffle: Boolean?, denoiseLevel: String?) {}
        fun onAudioUploadReceived(
            tempFile: File,
            originalFileName: String,
            seasonTag: String,
            batchIndex: Int,
            batchTotal: Int
        )
        fun onWeatherCityUpdated(name: String?, lat: Double?, lon: Double?)
        fun onConfigJsonRequested(): String
        fun onConfigJsonImported(rawJson: String): Result<Unit>
        fun onPortalStatusRequested(): PortalStatus
        fun onSpotifyClientIdUpdated(clientId: String)
        fun onSpotifyAuthStartRequested(hostIp: String, port: Int): Result<String>
        fun onSpotifyCallbackReceived(code: String?, state: String?): Result<Unit>
        fun onSpotifyDisconnectRequested()
        fun onUploadError(message: String)
    }

    enum class State { WAITING, OPENED, UPLOADING, EXPIRED }

    companion object {
        private const val TOKEN_TTL_MS = 10 * 60 * 1000L
        private const val MAX_PHOTO_BYTES = 40L * 1024L * 1024L
        private const val MAX_AUDIO_BYTES = 50L * 1024L * 1024L
        private const val MAX_JSON_BYTES = 256L * 1024L

        fun startOnAvailablePort(context: Context, listener: Listener): LocalUploadServer {
            var lastError: Throwable? = null
            for (port in 8765..8775) {
                val server = LocalUploadServer(context, port, listener)
                try {
                    server.start(SOCKET_READ_TIMEOUT, false)
                    return server
                } catch (t: Throwable) {
                    lastError = t
                    runCatching { server.stop() }
                }
            }
            throw IllegalStateException("Impossible de démarrer le serveur HTTP local", lastError)
        }

        fun findLocalIpAddress(): String? {
            val candidates = ArrayList<Pair<String, Int>>()
            val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
            while (ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement()
                val name = ni.name.orEmpty().lowercase()
                if (!runCatching { ni.isUp }.getOrDefault(false)) continue
                if (runCatching { ni.isLoopback }.getOrDefault(true)) continue
                if (Regex("dummy|tun|tap|rmnet|p2p|veth|docker").containsMatchIn(name)) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    var score = when {
                        ip.startsWith("192.168.") -> 3
                        ip.startsWith("10.") -> 2
                        ip.startsWith("172.") -> 1
                        else -> 0
                    }
                    if (name.startsWith("wlan") || name.startsWith("wifi")) score += 2
                    else if (name.startsWith("eth")) score += 1
                    candidates.add(ip to score)
                }
            }
            return candidates.maxByOrNull { it.second }?.first
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val rng = SecureRandom()
    private val mobileHtml: String by lazy {
        context.assets.open("mobile.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    @Volatile
    var token: String = ""
        private set

    @Volatile
    var expiresAt: Long = 0L
        private set

    @Volatile
    var state: State = State.EXPIRED
        private set

    fun issueNewToken(): String {
        val bytes = ByteArray(16)
        rng.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        token = hex
        expiresAt = System.currentTimeMillis() + TOKEN_TTL_MS
        state = State.WAITING
        return hex
    }

    private fun touchSession() {
        expiresAt = System.currentTimeMillis() + TOKEN_TTL_MS
    }

    fun isExpired(): Boolean {
        if (state == State.UPLOADING) return false
        if (System.currentTimeMillis() > expiresAt) {
            state = State.EXPIRED
            return true
        }
        return state == State.EXPIRED
    }

    override fun serve(session: IHTTPSession): Response {
        val parsed = LocalServerRoutes.parse(session.uri)
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Introuvable")

        if (parsed.action == LocalServerRoutes.Action.SPOTIFY_CALLBACK) {
            if (session.method != Method.GET) return methodNotAllowed()
            if (isExpired() || state == State.EXPIRED) {
                return newFixedLengthResponse(
                    Response.Status.GONE,
                    "text/html; charset=utf-8",
                    expiredPageHtml("Ce QR code a expiré.")
                )
            }
            touchSession()
            return handleSpotifyCallback(session)
        }

        val usable = parsed.token == token && !isExpired() && state != State.EXPIRED
        if (!usable) {
            return if (session.method == Method.GET && parsed.action == LocalServerRoutes.Action.INDEX) {
                newFixedLengthResponse(
                    Response.Status.GONE,
                    "text/html; charset=utf-8",
                    expiredPageHtml("Ce QR code a expiré.")
                )
            } else {
                newFixedLengthResponse(
                    Response.Status.GONE,
                    "text/plain; charset=utf-8",
                    "Session expirée — génère un nouveau QR code sur la TV."
                )
            }
        }

        touchSession()

        return when (parsed.action) {
            LocalServerRoutes.Action.INDEX -> {
                if (session.method != Method.GET) return methodNotAllowed()
                if (state == State.WAITING) state = State.OPENED
                mainHandler.post { listener.onPageOpened() }
                newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", mobileHtml).apply {
                    addHeader("Cache-Control", "no-store")
                }
            }

            LocalServerRoutes.Action.STATE -> {
                if (session.method != Method.GET) return methodNotAllowed()
                val st = listener.onPortalStatusRequested()
                val hostIp = resolveHostIp(session)
                val relayUrl = BuildConfig.SPOTIFY_RELAY_CALLBACK_URL
                    .ifBlank { SpotifyAuthMath.SPOTIFY_RELAY_CALLBACK_URL }
                val callbackUrl = SpotifyAuthMath.resolveEffectiveRedirectUri(hostIp, listeningPort, relayUrl)
                val json = MiniJson.encode(
                    mapOf(
                        "weatherCity" to st.weatherCity,
                        "photoCount" to st.photoCount,
                        "musicCount" to st.musicCount,
                        "currentSeason" to st.currentSeason,
                        "currentSeasonLabel" to st.currentSeasonLabel,
                        "missingWinterSlots" to st.missingWinterSlots,
                        "spotifyConnected" to st.spotifyConnected,
                        "spotifyClientId" to st.spotifyClientId,
                        "spotifyHasClientId" to st.spotifyHasClientId,
                        "spotifyUsingDefaultClientId" to st.spotifyUsingDefaultClientId,
                        "spotifyCallbackUrl" to callbackUrl,
                        "audioSource" to st.audioSource,
                        "photoDenoiseLevel" to st.photoDenoiseLevel,
                        "slideshowShuffle" to st.slideshowShuffle
                    ),
                    indent = 0
                )
                jsonResponse(Response.Status.OK, json)
            }

            LocalServerRoutes.Action.UPLOAD_PHOTO -> {
                if (session.method != Method.POST) return methodNotAllowed()
                handlePhotoUpload(session)
            }

            LocalServerRoutes.Action.UPLOAD_AUDIO -> {
                if (session.method != Method.POST) return methodNotAllowed()
                handleAudioUpload(session)
            }

            LocalServerRoutes.Action.WEATHER_SEARCH -> {
                if (session.method != Method.GET) return methodNotAllowed()
                handleWeatherSearch(session)
            }

            LocalServerRoutes.Action.WEATHER_SET -> {
                if (session.method != Method.POST) return methodNotAllowed()
                handleWeatherSet(session)
            }

            LocalServerRoutes.Action.CONFIG_EXPORT -> {
                if (session.method != Method.GET) return methodNotAllowed()
                val json = listener.onConfigJsonRequested()
                newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", json).apply {
                    addHeader("Cache-Control", "no-store")
                    addHeader("Content-Disposition", "attachment; filename=\"${ConfigBackupManager.BACKUP_FILENAME}\"")
                }
            }

            LocalServerRoutes.Action.CONFIG_IMPORT -> {
                if (session.method != Method.POST) return methodNotAllowed()
                handleConfigImport(session)
            }

            LocalServerRoutes.Action.SLIDESHOW_CONFIG -> {
                if (session.method != Method.POST) return methodNotAllowed()
                handleSlideshowConfig(session)
            }

            LocalServerRoutes.Action.SPOTIFY_START -> {
                if (session.method != Method.GET) return methodNotAllowed()
                handleSpotifyStart(session)
            }

            LocalServerRoutes.Action.SPOTIFY_CONFIG -> {
                if (session.method != Method.POST) return methodNotAllowed()
                handleSpotifyConfig(session)
            }

            LocalServerRoutes.Action.SPOTIFY_DISCONNECT -> {
                if (session.method != Method.POST) return methodNotAllowed()
                listener.onSpotifyDisconnectRequested()
                jsonResponse(Response.Status.OK, """{"ok":true}""")
            }

            LocalServerRoutes.Action.SPOTIFY_CALLBACK -> methodNotAllowed()
        }
    }

    private fun handlePhotoUpload(session: IHTTPSession): Response {
        val mime = (session.headers["content-type"] ?: "").substringBefore(';').trim().lowercase()
        if (!mime.startsWith("image/")) {
            return newFixedLengthResponse(
                Response.Status.UNSUPPORTED_MEDIA_TYPE,
                "text/plain; charset=utf-8",
                "Seules les images sont acceptées."
            )
        }
        val batchIndex = session.headers["x-photo-index"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val batchTotal = session.headers["x-photo-total"]?.toIntOrNull()?.coerceAtLeast(batchIndex) ?: 1
        val cropRect = LocalServerRoutes.parseCropRect(session.headers["x-crop-rect"])
        val denoiseLevel = Upscaler4K.DenoiseLevel.parseKeyOrNull(session.headers["x-denoise-level"])
        val tmpFile = File(context.cacheDir, "incoming_photo_${System.nanoTime()}.tmp")
        return streamUploadToFile(
            session = session,
            tmpFile = tmpFile,
            maxBytes = MAX_PHOTO_BYTES,
            batchIndex = batchIndex,
            batchTotal = batchTotal,
            kind = "photo"
        ) {
            mainHandler.post { listener.onUploadReceived(tmpFile, batchIndex, batchTotal, cropRect, denoiseLevel) }
        }
    }

    private fun handleAudioUpload(session: IHTTPSession): Response {
        val mime = (session.headers["content-type"] ?: "").substringBefore(';').trim().lowercase()
        val fileName = LocalServerRoutes.sanitizeUploadedFileName(
            session.headers["x-file-name"],
            "musique.mp3"
        )
        val validType = mime.startsWith("audio/") ||
            mime == "application/ogg" ||
            AmbientMusicMath.isSupportedAudioFileName(fileName)
        if (!validType) {
            return newFixedLengthResponse(
                Response.Status.UNSUPPORTED_MEDIA_TYPE,
                "text/plain; charset=utf-8",
                "Format audio non supporté (.mp3, .ogg, .m4a, .wav, .flac, .aac)."
            )
        }
        val seasonTag = AmbientMusicMath.normalizeSeasonTag(
            session.headers["x-audio-season"] ?: session.parameters["season"]?.firstOrNull()
        )
        val batchIndex = session.headers["x-file-index"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val batchTotal = session.headers["x-file-total"]?.toIntOrNull()?.coerceAtLeast(batchIndex) ?: 1
        val tmpFile = File(context.cacheDir, "incoming_audio_${System.nanoTime()}.tmp")
        return streamUploadToFile(
            session = session,
            tmpFile = tmpFile,
            maxBytes = MAX_AUDIO_BYTES,
            batchIndex = batchIndex,
            batchTotal = batchTotal,
            kind = "audio"
        ) {
            mainHandler.post {
                listener.onAudioUploadReceived(tmpFile, fileName, seasonTag, batchIndex, batchTotal)
            }
        }
    }

    private fun streamUploadToFile(
        session: IHTTPSession,
        tmpFile: File,
        maxBytes: Long,
        batchIndex: Int,
        batchTotal: Int,
        kind: String,
        onComplete: () -> Unit
    ): Response {
        val contentLength = session.headers["content-length"]?.toLongOrNull() ?: -1L
        if (contentLength > maxBytes) {
            return newFixedLengthResponse(
                Response.Status.PAYLOAD_TOO_LARGE,
                "text/plain; charset=utf-8",
                "Fichier trop volumineux."
            )
        }

        state = State.UPLOADING
        return try {
            val input = session.inputStream
            val buf = ByteArray(16 * 1024)
            var totalRead = 0L
            var lastReported = -1
            FileOutputStream(tmpFile).use { out ->
                while (true) {
                    val toRead = if (contentLength > 0) {
                        minOf(buf.size.toLong(), contentLength - totalRead).toInt()
                    } else {
                        buf.size
                    }
                    if (toRead <= 0) break
                    val n = input.read(buf, 0, toRead)
                    if (n <= 0) break
                    totalRead += n
                    if (totalRead > maxBytes) {
                        throw IllegalArgumentException("Fichier trop volumineux.")
                    }
                    out.write(buf, 0, n)
                    if (contentLength > 0) {
                        val pct = ((totalRead * 100L) / contentLength).toInt().coerceIn(0, 100)
                        if (pct != lastReported) {
                            lastReported = pct
                            mainHandler.post {
                                listener.onUploadProgress(pct / 100f, batchIndex, batchTotal, kind)
                            }
                        }
                    }
                }
            }
            if (totalRead <= 0L) throw IllegalArgumentException("Fichier vide.")
            state = State.OPENED
            touchSession()
            onComplete()
            newFixedLengthResponse(Response.Status.OK, "text/plain; charset=utf-8", "OK")
        } catch (e: Exception) {
            state = State.OPENED
            tmpFile.delete()
            val err = e.message ?: "Erreur lors de la réception"
            mainHandler.post { listener.onUploadError(err) }
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain; charset=utf-8", err)
        }
    }

    private fun handleWeatherSearch(session: IHTTPSession): Response {
        val q = session.parameters["q"]?.firstOrNull()?.trim().orEmpty()
        if (q.length < 2) {
            return jsonResponse(Response.Status.OK, """{"results":[]}""")
        }
        val matches = runCatching { WeatherGeocoder.searchCities(q, count = 6) }.getOrElse {
            return jsonResponse(Response.Status.INTERNAL_ERROR, """{"error":"Erreur réseau Open-Meteo"}""")
        }
        val items = matches.map { c ->
            mapOf(
                "name" to c.name,
                "subtitle" to c.subtitle(),
                "lat" to c.latitude,
                "lon" to c.longitude
            )
        }
        return jsonResponse(Response.Status.OK, MiniJson.encode(mapOf("results" to items), indent = 0))
    }

    private fun handleWeatherSet(session: IHTTPSession): Response {
        val body = readLimitedBody(session, MAX_JSON_BYTES)
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Corps invalide")
        val obj = MiniJson.parseObject(body)
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "JSON invalide")
        val isOff = (obj["off"] as? Boolean) == true
        if (isOff) {
            mainHandler.post { listener.onWeatherCityUpdated(null, null, null) }
            return jsonResponse(Response.Status.OK, """{"ok":true,"city":"Désactivée"}""")
        }
        val name = (obj["name"] as? String)?.trim().orEmpty()
        val lat = (obj["lat"] as? Number)?.toDouble()
        val lon = (obj["lon"] as? Number)?.toDouble()
        if (name.isEmpty() || lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Ville invalide")
        }
        mainHandler.post { listener.onWeatherCityUpdated(name, lat, lon) }
        return jsonResponse(
            Response.Status.OK,
            MiniJson.encode(mapOf("ok" to true, "city" to name), indent = 0)
        )
    }

    private fun handleConfigImport(session: IHTTPSession): Response {
        val body = readLimitedBody(session, MAX_JSON_BYTES)
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Fichier trop volumineux ou vide")
        val parsed = ConfigBackupSerializer.fromJson(body)
        if (parsed.isFailure) {
            return newFixedLengthResponse(
                Response.Status.BAD_REQUEST,
                "text/plain; charset=utf-8",
                "JSON invalide : ${parsed.exceptionOrNull()?.message ?: "format"}"
            )
        }
        val result = listener.onConfigJsonImported(body)
        return if (result.isSuccess) {
            jsonResponse(Response.Status.OK, """{"ok":true}""")
        } else {
            newFixedLengthResponse(
                Response.Status.BAD_REQUEST,
                "text/plain; charset=utf-8",
                result.exceptionOrNull()?.message ?: "Import refusé"
            )
        }
    }

    private fun handleSlideshowConfig(session: IHTTPSession): Response {
        val body = readLimitedBody(session, 4096L)
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Corps invalide")
        val obj = MiniJson.parseObject(body)
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "JSON invalide")
        val shuffle = obj["shuffle"] as? Boolean
        val denoiseRaw = obj["denoiseLevel"] as? String
        val denoiseKey = denoiseRaw?.let { Upscaler4K.DenoiseLevel.parseKeyOrNull(it)?.key }
        mainHandler.post { listener.onSlideshowConfigUpdated(shuffle, denoiseKey) }
        return jsonResponse(Response.Status.OK, """{"ok":true}""")
    }

    private fun readLimitedBody(session: IHTTPSession, maxBytes: Long): String? {
        val contentLength = session.headers["content-length"]?.toLongOrNull() ?: return null
        if (contentLength <= 0L || contentLength > maxBytes) return null
        val buf = ByteArray(contentLength.toInt())
        var offset = 0
        val input = session.inputStream
        while (offset < buf.size) {
            val n = input.read(buf, offset, buf.size - offset)
            if (n <= 0) break
            offset += n
        }
        return String(buf, 0, offset, Charsets.UTF_8)
    }

    private fun jsonResponse(status: Response.Status, body: String): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", body).apply {
            addHeader("Cache-Control", "no-store")
        }

    private fun methodNotAllowed(): Response =
        newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "Method not allowed")

    private fun resolveHostIp(session: IHTTPSession): String {
        val headerHost = session.headers["host"]?.substringBefore(':')?.trim().orEmpty()
        if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(headerHost)) {
            return headerHost
        }
        return findLocalIpAddress() ?: "127.0.0.1"
    }

    private fun handleSpotifyConfig(session: IHTTPSession): Response {
        val body = readLimitedBody(session, 4096L)
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Corps invalide")
        val obj = MiniJson.parseObject(body)
            ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "JSON invalide")
        val clientId = (obj["clientId"] as? String)?.trim().orEmpty()
        if (clientId.isNotEmpty() && !SpotifyAuthMath.isValidClientId(clientId)) {
            return newFixedLengthResponse(
                Response.Status.BAD_REQUEST,
                "text/plain; charset=utf-8",
                "Client ID Spotify invalide (attendu : 16 à 64 caractères alphanumériques)."
            )
        }
        listener.onSpotifyClientIdUpdated(clientId)
        return jsonResponse(Response.Status.OK, """{"ok":true}""")
    }

    private fun handleSpotifyStart(session: IHTTPSession): Response {
        val hostIp = resolveHostIp(session)
        val authRes = listener.onSpotifyAuthStartRequested(hostIp, listeningPort)
        return authRes.fold(
            onSuccess = { authorizeUrl ->
                newFixedLengthResponse(Response.Status.REDIRECT, MIME_PLAINTEXT, "Redirection vers Spotify…").apply {
                    addHeader("Location", authorizeUrl)
                    addHeader("Cache-Control", "no-store")
                }
            },
            onFailure = { err ->
                newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "text/html; charset=utf-8",
                    spotifyResultPageHtml(
                        success = false,
                        title = "Configuration Spotify incomplète",
                        detail = err.message ?: "Renseigne un Spotify Client ID valide dans « Options avancées ».",
                        portalUrl = "/u/$token?tab=spotify"
                    )
                ).apply { addHeader("Cache-Control", "no-store") }
            }
        )
    }

    private fun handleSpotifyCallback(session: IHTTPSession): Response {
        val errParam = session.parameters["error"]?.firstOrNull()?.trim()
        val portalUrl = if (token.isNotEmpty()) "/u/$token?tab=spotify" else "/"
        if (!errParam.isNullOrEmpty()) {
            val detail = if (errParam == "access_denied") {
                "Connexion annulée depuis Spotify."
            } else {
                "Spotify a renvoyé une erreur : $errParam"
            }
            return newFixedLengthResponse(
                Response.Status.OK,
                "text/html; charset=utf-8",
                spotifyResultPageHtml(false, "Connexion Spotify annulée", detail, portalUrl)
            ).apply { addHeader("Cache-Control", "no-store") }
        }
        val code = session.parameters["code"]?.firstOrNull()
        val stateParam = session.parameters["state"]?.firstOrNull()
        val result = listener.onSpotifyCallbackReceived(code, stateParam)
        return result.fold(
            onSuccess = {
                newFixedLengthResponse(
                    Response.Status.OK,
                    "text/html; charset=utf-8",
                    spotifyResultPageHtml(
                        success = true,
                        title = "Spotify connecté sur la TV !",
                        detail = "Le mini-contrôleur Spotify est prêt en haut de l’écran d’accueil. Tu peux fermer cette page.",
                        portalUrl = portalUrl
                    )
                ).apply { addHeader("Cache-Control", "no-store") }
            },
            onFailure = { err ->
                newFixedLengthResponse(
                    Response.Status.BAD_REQUEST,
                    "text/html; charset=utf-8",
                    spotifyResultPageHtml(
                        success = false,
                        title = "Échec de connexion Spotify",
                        detail = err.message ?: "Impossible d’échanger le code d’autorisation.",
                        portalUrl = portalUrl
                    )
                ).apply { addHeader("Cache-Control", "no-store") }
            }
        )
    }

    private fun spotifyResultPageHtml(
        success: Boolean,
        title: String,
        detail: String,
        portalUrl: String
    ): String {
        val icon = if (success) "✓" else "!"
        val accent = if (success) "#1ED760" else "#FCA5A5"
        val safeTitle = LocalServerRoutes.escapeHtml(title)
        val safeDetail = LocalServerRoutes.escapeHtml(detail)
        val safeBack = LocalServerRoutes.escapeHtml(portalUrl)
        return """<!DOCTYPE html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">""" +
            """<body style="margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#05050b;color:#f4f5f7;font:16px/1.45 -apple-system,Segoe UI,Roboto,sans-serif;text-align:center;padding:24px">""" +
            """<div style="max-width:420px;background:rgba(255,255,255,.05);border:1px solid rgba(255,255,255,.12);border-radius:20px;padding:28px 22px">""" +
            """<div style="width:54px;height:54px;margin:0 auto 14px;border-radius:50%;background:${accent}22;color:$accent;font-size:28px;font-weight:700;display:flex;align-items:center;justify-content:center">$icon</div>""" +
            """<h1 style="margin:0 0 8px;font-size:22px">$safeTitle</h1>""" +
            """<p style="margin:0 0 20px;color:rgba(244,245,247,.72);font-size:14.5px">$safeDetail</p>""" +
            """<a href="$safeBack" style="display:inline-block;padding:12px 20px;border-radius:12px;background:#f4f5f7;color:#05050b;text-decoration:none;font-weight:600;font-size:14.5px">Retour au portail TV</a>""" +
            """</div></body></html>"""
    }

    private fun expiredPageHtml(msg: String): String =
        """<!DOCTYPE html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">""" +
            """<body style="margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#05050b;color:#f4f5f7;font:17px -apple-system,Segoe UI,Roboto,sans-serif;text-align:center;padding:24px">""" +
            """<div><div style="font-size:44px;margin-bottom:12px">⌛</div><b>${LocalServerRoutes.escapeHtml(msg)}</b><p style="color:#999">Ouvre à nouveau « Importer / Configurer depuis le téléphone » sur la TV pour obtenir un nouveau QR code.</p></div></body></html>"""
}
