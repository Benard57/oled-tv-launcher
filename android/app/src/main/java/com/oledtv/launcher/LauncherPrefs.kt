package com.oledtv.launcher

import android.content.Context
import java.io.File

class LauncherPrefs(context: Context) {

    companion object {
        const val BG_AURORA = "aurora"
        const val BG_BLACK = "black"
        const val BG_STARS = "stars"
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

        const val DAY_NIGHT_OFF = "off"
        const val DAY_NIGHT_SCHEDULED = "scheduled"
        const val DAY_NIGHT_SUN = "sun"

        val DAY_NIGHT_MODES = listOf(
            DAY_NIGHT_OFF,
            DAY_NIGHT_SCHEDULED,
            DAY_NIGHT_SUN
        )

        const val DEFAULT_DAY_START_MINUTES = 7 * 60 + 30   // 07:30
        const val DEFAULT_NIGHT_START_MINUTES = 20 * 60 + 30 // 20:30

        val DEFAULT_SPORTS_LEAGUES = listOf("ucl", "ligue1", "nba")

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
        get() = prefs.getBoolean("seasonal_effects_enabled", true)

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
            val saved = prefs.getString("seasonal_effect_mode", EFFECT_MODE_AUTO)
            return if (saved in EFFECT_MODES) saved!! else EFFECT_MODE_AUTO
        }
        set(value) {
            val normalized = if (value in EFFECT_MODES) value else EFFECT_MODE_AUTO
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
        get() = prefs.getBoolean("ambient_music_enabled", true)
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
        get() = SpotifyAuthMath.normalizeAudioSource(prefs.getString("audio_source", AUDIO_SOURCE_LOCAL))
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

    // ---------- v3.0 : Widget Sports, Météo optionnelle, Intro GPU, Planificateur Jour/Nuit ----------

    var sportsWidgetEnabled: Boolean
        get() = prefs.getBoolean("sports_widget_enabled_v3_1", false)
        set(value) {
            prefs.edit().putBoolean("sports_widget_enabled_v3_1", value).apply()
        }

    var selectedSportsLeagues: List<String>
        get() {
            val raw = prefs.getString("sports_leagues_v3", null) ?: return DEFAULT_SPORTS_LEAGUES
            return raw.split(',')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
        }
        set(value) {
            val clean = value.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
            prefs.edit().putString("sports_leagues_v3", clean.joinToString(",")).apply()
        }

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

    var dayNightMode: String
        get() {
            val saved = prefs.getString("day_night_mode_v3", DAY_NIGHT_OFF)
            return if (saved in DAY_NIGHT_MODES) saved!! else DAY_NIGHT_OFF
        }
        set(value) {
            val norm = if (value in DAY_NIGHT_MODES) value else DAY_NIGHT_OFF
            prefs.edit().putString("day_night_mode_v3", norm).apply()
        }

    var dayStartMinutes: Int
        get() = prefs.getInt("day_start_min_v3", DEFAULT_DAY_START_MINUTES).coerceIn(0, 23 * 60 + 59)
        set(value) {
            prefs.edit().putInt("day_start_min_v3", value.coerceIn(0, 23 * 60 + 59)).apply()
        }

    var nightStartMinutes: Int
        get() = prefs.getInt("night_start_min_v3", DEFAULT_NIGHT_START_MINUTES).coerceIn(0, 23 * 60 + 59)
        set(value) {
            prefs.edit().putInt("night_start_min_v3", value.coerceIn(0, 23 * 60 + 59)).apply()
        }

    var dayBgMode: String
        get() {
            val saved = prefs.getString("day_bg_mode_v3", BG_AURORA)
            return when (saved) {
                BG_STARS, BG_PHOTO -> saved
                else -> BG_AURORA
            }
        }
        set(value) {
            val norm = when (value) {
                BG_STARS, BG_PHOTO -> value
                else -> BG_AURORA
            }
            prefs.edit().putString("day_bg_mode_v3", norm).apply()
        }
}
