package com.oledtv.launcher

import android.content.Context
import java.io.File

/**
 * Valeurs par défaut pures (testables hors Android) garantissant :
 * - Mode hiver activé par défaut (flocons actifs)
 * - Musiques locales activées par défaut (sans Spotify connecté)
 * - Respect strict des préférences déjà modifiées manuellement par l'utilisateur
 */
object LauncherPrefsDefaults {
    const val SEASONAL_EFFECTS_ENABLED = true
    const val SEASONAL_EFFECT_MODE = LauncherPrefs.EFFECT_MODE_WINTER
    const val AMBIENT_MUSIC_ENABLED = true
    const val AUDIO_SOURCE = LauncherPrefs.AUDIO_SOURCE_LOCAL

    fun resolveSeasonalEffectMode(savedValue: String?): String =
        if (savedValue != null && savedValue in LauncherPrefs.EFFECT_MODES) {
            savedValue
        } else {
            SEASONAL_EFFECT_MODE
        }

    fun resolveSeasonalEffectsEnabled(savedValue: Boolean?): Boolean =
        savedValue ?: SEASONAL_EFFECTS_ENABLED

    fun resolveAmbientMusicEnabled(savedValue: Boolean?): Boolean =
        savedValue ?: AMBIENT_MUSIC_ENABLED

    fun resolveAudioSource(savedValue: String?): String =
        if (savedValue.isNullOrBlank()) AUDIO_SOURCE else SpotifyAuthMath.normalizeAudioSource(savedValue)
}

/**
 * Catalogue pur (testable hors Android) des fonds d'écran intégrés et du mode diaporama.
 */
object BuiltInWallpaperCatalog {
    val VALID_BG_MODES = setOf(
        LauncherPrefs.BG_AURORA,
        LauncherPrefs.BG_BLACK,
        LauncherPrefs.BG_STARRY_NIGHT,
        LauncherPrefs.BG_STARS,
        LauncherPrefs.BG_GALAXY,
        LauncherPrefs.BG_PHOTO
    )

    val STATIC_DRAWABLE_MODES = setOf(
        LauncherPrefs.BG_STARRY_NIGHT,
        LauncherPrefs.BG_STARS,
        LauncherPrefs.BG_GALAXY
    )

    fun isStaticDrawableMode(mode: String?): Boolean = mode in STATIC_DRAWABLE_MODES

    fun normalizeBgMode(raw: String?): String =
        if (raw in VALID_BG_MODES) raw!! else LauncherPrefs.BG_AURORA

    fun buildSelectorOptions(blackTitle: String, photoCount: Int): List<Pair<String, String>> = buildList {
        add(LauncherPrefs.BG_AURORA to "Aurore boréale")
        add(LauncherPrefs.BG_BLACK to blackTitle)
        add(LauncherPrefs.BG_STARRY_NIGHT to "Nuit étoilée")
        add(LauncherPrefs.BG_STARS to "Voie lactée")
        add(LauncherPrefs.BG_GALAXY to "Galaxie & Nébuleuse")
        if (photoCount > 0) {
            add(LauncherPrefs.BG_PHOTO to if (photoCount > 1) "Diaporama ($photoCount)" else "Photo importée")
        }
    }

    fun cycleBgMode(
        currentMode: String,
        delta: Int,
        photoCount: Int,
        blackTitle: String = "Noir pur"
    ): String {
        val options = buildSelectorOptions(blackTitle, photoCount)
        val curIdx = options.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
        val nextIdx = ((curIdx + delta) % options.size + options.size) % options.size
        return options[nextIdx].first
    }
}

class LauncherPrefs(context: Context) {

    companion object {
        const val BG_AURORA = "aurora"
        const val BG_BLACK = "black"
        const val BG_STARRY_NIGHT = "starry_night"
        const val BG_STARS = "stars"
        const val BG_GALAXY = "galaxy"
        const val BG_PHOTO = "photo"
        const val CUSTOM_WALLPAPER_FILE = "custom_wallpaper.jpg"
        const val CUSTOM_AUDIO_FILE = "custom_ambient_audio"
        const val SLIDESHOW_DIR = "slideshow_photos"
        const val AMBIENT_PLAYLIST_DIR = "ambient_playlist"

        const val AUDIO_SOURCE_LOCAL = "local"
        const val AUDIO_SOURCE_SPOTIFY = "spotify"

        const val DECOR_GARLAND = "garland"
        const val DECOR_OFF = "off"

        const val EFFECT_MODE_AUTO = "auto"
        const val EFFECT_MODE_WEATHER_LIVE = "weather_live"
        const val EFFECT_MODE_WINTER = "winter"
        const val EFFECT_MODE_SPRING = "spring"
        const val EFFECT_MODE_SUMMER = "summer"
        const val EFFECT_MODE_AUTUMN = "autumn"
        const val EFFECT_MODE_OFF = "off"

        val EFFECT_MODES = listOf(
            EFFECT_MODE_AUTO,
            EFFECT_MODE_WEATHER_LIVE,
            EFFECT_MODE_WINTER,
            EFFECT_MODE_SPRING,
            EFFECT_MODE_SUMMER,
            EFFECT_MODE_AUTUMN,
            EFFECT_MODE_OFF
        )

        const val WELCOME_MODE_AUTO = "auto"
        const val WELCOME_MODE_FULL = "full"
        const val WELCOME_MODE_FALLBACK = "fallback"
        const val WELCOME_MODE_OFF = "off"

        val WELCOME_MODES = listOf(
            WELCOME_MODE_AUTO,
            WELCOME_MODE_FULL,
            WELCOME_MODE_FALLBACK,
            WELCOME_MODE_OFF
        )

        const val WELCOME_TRIGGER_EVERY_LAUNCH = "every_launch"
        const val WELCOME_TRIGGER_FIRST_LAUNCH = "first_launch"
        const val WELCOME_TRIGGER_OFF = "off"

        val WELCOME_TRIGGERS = listOf(
            WELCOME_TRIGGER_EVERY_LAUNCH,
            WELCOME_TRIGGER_FIRST_LAUNCH,
            WELCOME_TRIGGER_OFF
        )

        const val SETTINGS_STYLE_AUTO = "auto"
        const val SETTINGS_STYLE_LIQUID_GLASS = "liquid_glass"
        const val SETTINGS_STYLE_MINIMALIST = "minimalist"

        val SETTINGS_STYLES = listOf(
            SETTINGS_STYLE_AUTO,
            SETTINGS_STYLE_LIQUID_GLASS,
            SETTINGS_STYLE_MINIMALIST
        )

        val SLIDESHOW_INTERVALS_SEC = intArrayOf(5, 10, 15, 30, 60, 300)
        const val DEFAULT_SLIDESHOW_INTERVAL_SEC = 30
        val OLED_PURE_DELAYS_SEC = intArrayOf(120, 300, 600, 900, 0)
        const val DEFAULT_OLED_PURE_DELAY_SEC = 300
        private const val PINNED_APPS_KEY = "pinned_app_packages_v1"
        private const val PINNED_APPS_CUSTOMIZED_KEY = "pinned_apps_customized_v1"
    }

    private val prefs = context.getSharedPreferences("oled_launcher_prefs", Context.MODE_PRIVATE)

    var bgMode: String
        get() = prefs.getString("bg_mode", BG_AURORA) ?: BG_AURORA
        set(value) {
            prefs.edit().putString("bg_mode", value).apply()
        }

    val seasonalEffectsStoredEnabled: Boolean
        get() = prefs.getBoolean("seasonal_effects_enabled", LauncherPrefsDefaults.SEASONAL_EFFECTS_ENABLED)

    var seasonalEffectsEnabled: Boolean
        get() = seasonalEffectsStoredEnabled && !performanceMode
        set(value) {
            prefs.edit().putBoolean("seasonal_effects_enabled", value).apply()
        }

    var performanceMode: Boolean
        get() = prefs.getBoolean("performance_mode", false)
        set(value) {
            prefs.edit().putBoolean("performance_mode", value).apply()
        }

    var seasonalEffectMode: String
        get() {
            val saved = prefs.getString("seasonal_effect_mode", null)
            return LauncherPrefsDefaults.resolveSeasonalEffectMode(saved)
        }
        set(value) {
            val normalized = if (value in EFFECT_MODES) value else LauncherPrefsDefaults.SEASONAL_EFFECT_MODE
            prefs.edit()
                .putString("seasonal_effect_mode", normalized)
                .putBoolean("seasonal_effects_enabled", normalized != EFFECT_MODE_OFF)
                .apply()
        }

    var oledProtectionEnabled: Boolean
        get() = prefs.getBoolean("oled_protection_enabled", LauncherConfig.OLED_PROTECTION_DEFAULT)
        set(value) {
            prefs.edit().putBoolean("oled_protection_enabled", value).apply()
        }

    var onboardingCompleted: Boolean
        get() = prefs.getBoolean("onboarding_completed_v2", false)
        set(value) {
            prefs.edit().putBoolean("onboarding_completed_v2", value).apply()
        }

    var seasonalDecorMode: String
        get() = when (prefs.getString("seasonal_decor_mode", DECOR_GARLAND)) {
            DECOR_OFF -> DECOR_OFF
            else -> DECOR_GARLAND
        }
        set(value) {
            val normalized = if (value == DECOR_OFF) DECOR_OFF else DECOR_GARLAND
            prefs.edit().putString("seasonal_decor_mode", normalized).apply()
        }

    val isGarlandEnabled: Boolean
        get() = seasonalDecorMode == DECOR_GARLAND

    var pinnedAppsCustomized: Boolean
        get() = prefs.getBoolean(PINNED_APPS_CUSTOMIZED_KEY, false)
        set(value) {
            prefs.edit().putBoolean(PINNED_APPS_CUSTOMIZED_KEY, value).apply()
        }

    var pinnedAppPackages: List<String>
        get() {
            val raw = prefs.getString(PINNED_APPS_KEY, "") ?: ""
            return PinnedAppsMath.deserialize(raw)
        }
        set(value) {
            prefs.edit()
                .putString(PINNED_APPS_KEY, PinnedAppsMath.serialize(value))
                .putBoolean(PINNED_APPS_CUSTOMIZED_KEY, true)
                .apply()
        }

    fun resetPinnedApps() {
        prefs.edit()
            .remove(PINNED_APPS_KEY)
            .putBoolean(PINNED_APPS_CUSTOMIZED_KEY, false)
            .apply()
    }

    var ambientMusicEnabled: Boolean
        get() = prefs.getBoolean("ambient_music_enabled", LauncherPrefsDefaults.AMBIENT_MUSIC_ENABLED)
        set(value) {
            prefs.edit().putBoolean("ambient_music_enabled", value).apply()
        }

    var ambientMusicAutoSeasonal: Boolean
        get() = prefs.getBoolean("ambient_music_auto_seasonal", true)
        set(value) {
            prefs.edit().putBoolean("ambient_music_auto_seasonal", value).apply()
        }

    var ambientMusicVolumePercent: Int
        get() = AmbientMusicMath.nearestStep(
            prefs.getInt("ambient_music_volume_percent", AmbientMusicMath.DEFAULT_VOLUME_PERCENT)
        )
        set(value) {
            prefs.edit().putInt(
                "ambient_music_volume_percent",
                AmbientMusicMath.nearestStep(value)
            ).apply()
        }

    var ambientMusicTrackId: String
        get() = prefs.getString("ambient_music_track_id", "") ?: ""
        set(value) {
            prefs.edit().putString("ambient_music_track_id", value).apply()
        }

    var ambientMusicMode: String
        get() = AmbientMusicMath.normalizeMode(prefs.getString("ambient_music_mode", null))
        set(value) {
            prefs.edit().putString("ambient_music_mode", AmbientMusicMath.normalizeMode(value)).apply()
        }

    var audioSource: String
        get() = LauncherPrefsDefaults.resolveAudioSource(prefs.getString("audio_source", null))
        set(value) {
            prefs.edit().putString("audio_source", SpotifyAuthMath.normalizeAudioSource(value)).apply()
        }

    var spotifyCloudOAuthEnabled: Boolean
        get() = prefs.getBoolean("spotify_cloud_oauth_enabled", false)
        set(value) {
            prefs.edit().putBoolean("spotify_cloud_oauth_enabled", value).apply()
        }

    var spotifyClientId: String
        get() = prefs.getString("spotify_client_id", "")?.trim().orEmpty()
        set(value) {
            val clean = value.trim()
            if (clean.isEmpty()) {
                prefs.edit().remove("spotify_client_id").apply()
            } else {
                prefs.edit().putString("spotify_client_id", clean).apply()
            }
        }

    var spotifyAccessToken: String
        get() = prefs.getString("spotify_access_token", "") ?: ""
        set(value) {
            if (value.isBlank()) prefs.edit().remove("spotify_access_token").apply()
            else prefs.edit().putString("spotify_access_token", value).apply()
        }

    var spotifyRefreshToken: String
        get() = prefs.getString("spotify_refresh_token", "") ?: ""
        set(value) {
            if (value.isBlank()) prefs.edit().remove("spotify_refresh_token").apply()
            else prefs.edit().putString("spotify_refresh_token", value).apply()
        }

    var spotifyTokenExpiresAtMs: Long
        get() = prefs.getLong("spotify_token_expires_at", 0L)
        set(value) {
            prefs.edit().putLong("spotify_token_expires_at", value).apply()
        }

    fun saveSpotifyTokens(accessToken: String, refreshToken: String?, expiresAtMs: Long) {
        val ed = prefs.edit()
            .putString("spotify_access_token", accessToken)
            .putLong("spotify_token_expires_at", expiresAtMs)
        if (!refreshToken.isNullOrBlank()) {
            ed.putString("spotify_refresh_token", refreshToken)
        }
        ed.apply()
    }

    fun clearSpotifyTokens() {
        prefs.edit()
            .remove("spotify_access_token")
            .remove("spotify_refresh_token")
            .remove("spotify_token_expires_at")
            .apply()
    }

    var customAudioDisplayName: String?
        get() = prefs.getString("custom_ambient_audio_name", null)?.takeIf { it.isNotBlank() }
        set(value) {
            if (value.isNullOrBlank()) {
                prefs.edit().remove("custom_ambient_audio_name").apply()
            } else {
                prefs.edit().putString("custom_ambient_audio_name", value).apply()
            }
        }

    var weatherCityKey: String
        get() = prefs.getString("weather_city_key", WeatherCities.KEY_DEFAULT) ?: WeatherCities.KEY_DEFAULT
        set(value) {
            prefs.edit().putString("weather_city_key", value).apply()
        }

    var weatherCustomCityName: String?
        get() = prefs.getString("weather_custom_city_name", null)?.takeIf { it.isNotBlank() }
        set(value) {
            if (value.isNullOrBlank()) prefs.edit().remove("weather_custom_city_name").apply()
            else prefs.edit().putString("weather_custom_city_name", value.trim()).apply()
        }

    var weatherCustomLat: Double?
        get() = prefs.getString("weather_custom_lat", null)?.toDoubleOrNull()
        set(value) {
            if (value == null) prefs.edit().remove("weather_custom_lat").apply()
            else prefs.edit().putString("weather_custom_lat", value.toString()).apply()
        }

    var weatherCustomLon: Double?
        get() = prefs.getString("weather_custom_lon", null)?.toDoubleOrNull()
        set(value) {
            if (value == null) prefs.edit().remove("weather_custom_lon").apply()
            else prefs.edit().putString("weather_custom_lon", value.toString()).apply()
        }

    fun setCustomWeatherCity(name: String, lat: Double, lon: Double) {
        prefs.edit()
            .putString("weather_city_key", WeatherCities.KEY_CUSTOM)
            .putString("weather_custom_city_name", name.trim())
            .putString("weather_custom_lat", lat.toString())
            .putString("weather_custom_lon", lon.toString())
            .apply()
    }

    var showSoundbarTile: Boolean
        get() = prefs.getBoolean("show_soundbar_tile", true)
        set(value) {
            prefs.edit().putBoolean("show_soundbar_tile", value).apply()
        }

    var slideshowIntervalSec: Int
        get() {
            val saved = prefs.getInt("slideshow_interval_sec", DEFAULT_SLIDESHOW_INTERVAL_SEC)
            return SLIDESHOW_INTERVALS_SEC.minByOrNull { kotlin.math.abs(it - saved) }
                ?: DEFAULT_SLIDESHOW_INTERVAL_SEC
        }
        set(value) {
            val nearest = SLIDESHOW_INTERVALS_SEC.minByOrNull { kotlin.math.abs(it - value) }
                ?: DEFAULT_SLIDESHOW_INTERVAL_SEC
            prefs.edit().putInt("slideshow_interval_sec", nearest).apply()
        }

    var slideshowShuffle: Boolean
        get() = prefs.getBoolean("slideshow_shuffle", false)
        set(value) {
            prefs.edit().putBoolean("slideshow_shuffle", value).apply()
        }

    var photoDenoiseLevel: String
        get() = Upscaler4K.DenoiseLevel.fromKey(prefs.getString("photo_denoise_level", null)).key
        set(value) {
            prefs.edit().putString("photo_denoise_level", Upscaler4K.DenoiseLevel.fromKey(value).key).apply()
        }

    var oledPureDelaySec: Int
        get() {
            val saved = prefs.getInt("oled_pure_delay_sec", DEFAULT_OLED_PURE_DELAY_SEC)
            return OLED_PURE_DELAYS_SEC.firstOrNull { it == saved } ?: DEFAULT_OLED_PURE_DELAY_SEC
        }
        set(value) {
            val valid = if (value in OLED_PURE_DELAYS_SEC) value else DEFAULT_OLED_PURE_DELAY_SEC
            prefs.edit().putInt("oled_pure_delay_sec", valid).apply()
        }

    fun customPhotoFile(context: Context): File = File(context.filesDir, CUSTOM_WALLPAPER_FILE)

    fun slideshowDir(context: Context): File = File(context.filesDir, SLIDESHOW_DIR).apply {
        if (!exists()) runCatching { mkdirs() }
    }

    /**
     * Retourne toutes les photos importées (diaporama + photo unique historique si présente), triées.
     */
    fun slideshowPhotoFiles(context: Context): List<File> {
        val files = ArrayList<File>()
        val dir = File(context.filesDir, SLIDESHOW_DIR)
        if (dir.isDirectory) {
            dir.listFiles()
                ?.filter { it.isFile && it.length() > 0L && it.name.endsWith(".jpg", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?.let { files.addAll(it) }
        }
        val legacy = customPhotoFile(context)
        if (legacy.isFile && legacy.length() > 0L && files.isEmpty()) {
            files.add(legacy)
        }
        return files
    }

    fun hasCustomPhoto(context: Context): Boolean = slideshowPhotoFiles(context).isNotEmpty()

    fun clearSlideshowPhotos(context: Context) {
        runCatching { customPhotoFile(context).delete() }
        val dir = File(context.filesDir, SLIDESHOW_DIR)
        runCatching { dir.listFiles()?.forEach { it.delete() } }
    }

    fun customAudioFile(context: Context): File = File(context.filesDir, CUSTOM_AUDIO_FILE)

    fun ambientPlaylistDir(
        context: Context,
        seasonTag: String = AmbientMusicMath.SEASON_ALL
    ): File {
        val root = File(context.filesDir, AMBIENT_PLAYLIST_DIR).apply {
            if (!exists()) runCatching { mkdirs() }
        }
        val normalized = AmbientMusicMath.normalizeSeasonTag(seasonTag)
        if (normalized == AmbientMusicMath.SEASON_ALL) return root
        return File(root, normalized).apply {
            if (!exists()) runCatching { mkdirs() }
        }
    }

    fun hasCustomAudio(context: Context): Boolean {
        val f = customAudioFile(context)
        if (f.exists() && f.length() > 0L) return true
        val dir = File(context.filesDir, AMBIENT_PLAYLIST_DIR)
        if (!dir.isDirectory) return false
        if (dir.listFiles()?.any { it.isFile && it.length() > 0L } == true) return true
        for (season in AmbientMusicMath.SEASON_SUBDIRS) {
            val sub = File(dir, season)
            if (sub.isDirectory && sub.listFiles()?.any { it.isFile && it.length() > 0L } == true) {
                return true
            }
        }
        return false
    }

    fun clearCustomAudio(context: Context) {
        runCatching { customAudioFile(context).delete() }
        val dir = File(context.filesDir, AMBIENT_PLAYLIST_DIR)
        runCatching { dir.deleteRecursively() }
        customAudioDisplayName = null
    }

    fun getHdmiPort(consoleId: String, defaultPort: Int): Int =
        prefs.getInt("hdmi_$consoleId", defaultPort).coerceIn(0, LauncherConfig.MAX_HDMI_PORTS)

    fun setHdmiPort(consoleId: String, port: Int) {
        prefs.edit().putInt("hdmi_$consoleId", port.coerceIn(0, LauncherConfig.MAX_HDMI_PORTS)).apply()
    }

    fun getHdmiStyleOverride(consoleId: String): String =
        prefs.getString("hdmi_style_$consoleId", HdmiCecStyleResolver.OVERRIDE_AUTO)
            ?: HdmiCecStyleResolver.OVERRIDE_AUTO

    fun setHdmiStyleOverride(consoleId: String, styleKey: String) {
        prefs.edit().putString("hdmi_style_$consoleId", styleKey).apply()
    }

    // ---------- v3.0 : Météo optionnelle & Intro GPU ----------

    var showWeatherWidget: Boolean
        get() = prefs.getBoolean("show_weather_widget_v3_1", true)
        set(value) {
            prefs.edit().putBoolean("show_weather_widget_v3_1", value).apply()
        }

    var welcomeAnimTrigger: String
        get() {
            val saved = prefs.getString("welcome_anim_trigger_v3", WELCOME_TRIGGER_EVERY_LAUNCH)
            return if (saved in WELCOME_TRIGGERS) saved!! else WELCOME_TRIGGER_EVERY_LAUNCH
        }
        set(value) {
            val norm = if (value in WELCOME_TRIGGERS) value else WELCOME_TRIGGER_EVERY_LAUNCH
            prefs.edit().putString("welcome_anim_trigger_v3", norm).apply()
        }

    var welcomePlayedOnce: Boolean
        get() = prefs.getBoolean("welcome_played_once_v3", false)
        set(value) {
            prefs.edit().putBoolean("welcome_played_once_v3", value).apply()
        }

    var firstLaunchDemoDone: Boolean
        get() = prefs.getBoolean("first_launch_demo_done", false)
        set(value) {
            prefs.edit().putBoolean("first_launch_demo_done", value).apply()
        }

    var pendingFirstBootDemo: Boolean
        get() = prefs.getBoolean("pending_first_boot_demo", true)
        set(value) {
            prefs.edit().putBoolean("pending_first_boot_demo", value).apply()
        }

    var lastSeenVersionCode: Int
        get() = prefs.getInt("last_seen_version_code", -1)
        set(value) {
            prefs.edit().putInt("last_seen_version_code", value).apply()
        }

    var lastWelcomePhraseIndex: Int
        get() = prefs.getInt("last_welcome_phrase_index", -1)
        set(value) {
            prefs.edit().putInt("last_welcome_phrase_index", value).apply()
        }

    /**
     * Après installation fraîche ou mise à jour de versionCode, garde/arme
     * `pendingFirstBootDemo = true` jusqu'au premier vrai redémarrage à froid de la TV.
     */
    fun syncPendingFirstBootDemoForVersion(currentVersionCode: Int) {
        val prev = lastSeenVersionCode
        if (prev != currentVersionCode) {
            val nextPending = DemoVideoPolicy.resolvePendingAfterVersionCheck(
                lastSeenVersionCode = prev,
                currentVersionCode = currentVersionCode,
                currentPending = pendingFirstBootDemo
            )
            prefs.edit()
                .putInt("last_seen_version_code", currentVersionCode)
                .putBoolean("pending_first_boot_demo", nextPending)
                .putBoolean("first_launch_demo_done", false)
                .apply()
        }
    }

    var welcomeAnimMode: String
        get() {
            val saved = prefs.getString("welcome_anim_mode_v3", WELCOME_MODE_AUTO)
            return if (saved in WELCOME_MODES) saved!! else WELCOME_MODE_AUTO
        }
        set(value) {
            val norm = if (value in WELCOME_MODES) value else WELCOME_MODE_AUTO
            prefs.edit().putString("welcome_anim_mode_v3", norm).apply()
        }

    var cachedPerfFingerprint: String
        get() = prefs.getString("perf_fingerprint_v3_1", "") ?: ""
        set(value) {
            prefs.edit().putString("perf_fingerprint_v3_1", value).apply()
        }

    var cachedPerfScore: Int
        get() = prefs.getInt("perf_score_v3_1", -1)
        set(value) {
            prefs.edit().putInt("perf_score_v3_1", value).apply()
        }

    var cachedGlRenderer: String
        get() = prefs.getString("perf_gl_renderer_v3_1", "") ?: ""
        set(value) {
            prefs.edit().putString("perf_gl_renderer_v3_1", value).apply()
        }

    var cachedMedianFrameMs: Float
        get() = prefs.getFloat("perf_median_frame_ms_v3_1", -1f)
        set(value) {
            prefs.edit().putFloat("perf_median_frame_ms_v3_1", value).apply()
        }

    var cachedPerfScorerVersion: Int
        get() = prefs.getInt("perf_scorer_version_v3_1", 0)
        set(value) {
            prefs.edit().putInt("perf_scorer_version_v3_1", value).apply()
        }

    /**
     * Mode « Flocons sur fond pur uniquement » :
     * -1 = Auto (activé si score GPU <= 4/9, désactivé si >= 5/9),
     *  1 = Activé (flocons masqués quand les tuiles sont visibles),
     *  0 = Désactivé (flocons affichés même par-dessus les tuiles).
     */
    var snowOnlyOnPureBgPref: Int
        get() = prefs.getInt("snow_only_on_pure_bg_v1_1_3", -1)
        set(value) {
            prefs.edit().putInt("snow_only_on_pure_bg_v1_1_3", value.coerceIn(-1, 1)).apply()
        }

    fun resolveSnowOnlyOnPureBg(gpuScore: Int): Boolean = when (snowOnlyOnPureBgPref) {
        1 -> true
        0 -> false
        else -> SeasonalPerfProfile.isLowGpuScore(gpuScore)
    }

    var settingsUiStyle: String
        get() = SettingsStyleResolver.normalizeOverride(prefs.getString("settings_ui_style_v1_2", null))
        set(value) {
            prefs.edit().putString("settings_ui_style_v1_2", SettingsStyleResolver.normalizeOverride(value)).apply()
        }

    var readabilityVeilMode: String
        get() = ReadabilityVeilPolicy.normalize(prefs.getString("readability_veil_mode_v1_2", null))
        set(value) {
            prefs.edit().putString("readability_veil_mode_v1_2", ReadabilityVeilPolicy.normalize(value)).apply()
        }
}
