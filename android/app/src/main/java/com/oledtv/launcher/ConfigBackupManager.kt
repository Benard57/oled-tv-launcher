package com.oledtv.launcher

import android.content.Context
import android.os.Environment
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

data class LauncherConfigSnapshot(
    val bgMode: String = LauncherPrefs.BG_AURORA,
    val performanceMode: Boolean = false,
    val seasonalEffectsEnabled: Boolean = true,
    val seasonalEffectMode: String = LauncherPrefs.EFFECT_MODE_AUTO,
    val seasonalDecorMode: String = LauncherPrefs.DECOR_GARLAND,
    val oledProtectionEnabled: Boolean = false,
    val oledPureDelaySec: Int = LauncherPrefs.DEFAULT_OLED_PURE_DELAY_SEC,
    val slideshowIntervalSec: Int = LauncherPrefs.DEFAULT_SLIDESHOW_INTERVAL_SEC,
    val ambientMusicEnabled: Boolean = true,
    val ambientMusicAutoSeasonal: Boolean = true,
    val ambientMusicVolumePercent: Int = AmbientMusicMath.DEFAULT_VOLUME_PERCENT,
    val ambientMusicMode: String = AmbientMusicMath.MODE_SEQUENTIAL,
    val ambientMusicTrackId: String = "",
    val audioSource: String = LauncherPrefs.AUDIO_SOURCE_LOCAL,
    val weatherCityKey: String = WeatherCities.KEY_DEFAULT,
    val weatherCustomCityName: String? = null,
    val weatherCustomLat: Double? = null,
    val weatherCustomLon: Double? = null,
    val pinnedAppsCustomized: Boolean = false,
    val pinnedAppPackages: List<String> = emptyList(),
    val showSoundbarTile: Boolean = true,
    val hdmiPorts: Map<String, Int> = emptyMap(),
    val hdmiStyleOverrides: Map<String, String> = emptyMap(),
    val onboardingCompleted: Boolean = true,
    val sportsWidgetEnabled: Boolean = false,
    val selectedSportsLeagues: List<String> = LauncherPrefs.DEFAULT_SPORTS_LEAGUES,
    val showWeatherWidget: Boolean = true,
    val welcomeAnimMode: String = LauncherPrefs.WELCOME_MODE_AUTO,
    val welcomeAnimTrigger: String = LauncherPrefs.WELCOME_TRIGGER_EVERY_LAUNCH,
    val dayNightMode: String = LauncherPrefs.DAY_NIGHT_OFF,
    val dayStartMinutes: Int = LauncherPrefs.DEFAULT_DAY_START_MINUTES,
    val nightStartMinutes: Int = LauncherPrefs.DEFAULT_NIGHT_START_MINUTES,
    val dayBgMode: String = LauncherPrefs.BG_AURORA
)

/**
 * Sérialiseur/désérialiseur pur (testable hors Android) pour l'export/import `.json` de `LauncherPrefs`.
 */
object ConfigBackupSerializer {
    const val SCHEMA_VERSION = 2

    private val VALID_BG_MODES = setOf(
        LauncherPrefs.BG_AURORA,
        LauncherPrefs.BG_BLACK,
        LauncherPrefs.BG_STARS,
        LauncherPrefs.BG_PHOTO
    )

    fun toJson(
        snapshot: LauncherConfigSnapshot,
        appVersion: String = "2.0.0",
        exportedAtMs: Long = System.currentTimeMillis(),
        includeOledFields: Boolean = FlavorConfig.ENABLE_OLED_FEATURES
    ): String {
        val root = LinkedHashMap<String, Any?>()
        root["schemaVersion"] = SCHEMA_VERSION
        root["appVersion"] = appVersion
        root["exportedAt"] = exportedAtMs
        root["bgMode"] = snapshot.bgMode
        root["performanceMode"] = snapshot.performanceMode
        root["seasonalEffectsEnabled"] = snapshot.seasonalEffectsEnabled
        root["seasonalEffectMode"] = snapshot.seasonalEffectMode
        root["seasonalDecorMode"] = snapshot.seasonalDecorMode
        if (includeOledFields) {
            root["oledProtectionEnabled"] = snapshot.oledProtectionEnabled
            root["oledPureDelaySec"] = snapshot.oledPureDelaySec
        }
        root["slideshowIntervalSec"] = snapshot.slideshowIntervalSec
        root["ambientMusicEnabled"] = snapshot.ambientMusicEnabled
        root["ambientMusicAutoSeasonal"] = snapshot.ambientMusicAutoSeasonal
        root["ambientMusicVolumePercent"] = snapshot.ambientMusicVolumePercent
        root["ambientMusicMode"] = snapshot.ambientMusicMode
        root["ambientMusicTrackId"] = snapshot.ambientMusicTrackId
        root["audioSource"] = SpotifyAuthMath.normalizeAudioSource(snapshot.audioSource)
        root["weatherCityKey"] = snapshot.weatherCityKey
        root["weatherCustomCityName"] = snapshot.weatherCustomCityName
        root["weatherCustomLat"] = snapshot.weatherCustomLat
        root["weatherCustomLon"] = snapshot.weatherCustomLon
        root["pinnedAppsCustomized"] = snapshot.pinnedAppsCustomized
        root["pinnedAppPackages"] = snapshot.pinnedAppPackages
        root["showSoundbarTile"] = snapshot.showSoundbarTile
        root["hdmiPorts"] = snapshot.hdmiPorts
        root["hdmiStyleOverrides"] = snapshot.hdmiStyleOverrides
        root["onboardingCompleted"] = snapshot.onboardingCompleted
        root["sportsWidgetEnabled"] = snapshot.sportsWidgetEnabled
        root["selectedSportsLeagues"] = snapshot.selectedSportsLeagues
        root["showWeatherWidget"] = snapshot.showWeatherWidget
        root["welcomeAnimMode"] = snapshot.welcomeAnimMode
        root["welcomeAnimTrigger"] = snapshot.welcomeAnimTrigger
        root["dayNightMode"] = snapshot.dayNightMode
        root["dayStartMinutes"] = snapshot.dayStartMinutes
        root["nightStartMinutes"] = snapshot.nightStartMinutes
        root["dayBgMode"] = snapshot.dayBgMode
        return MiniJson.encode(root, indent = 2)
    }

    fun fromJson(raw: String): Result<LauncherConfigSnapshot> = runCatching {
        val root = MiniJson.parseObject(raw)
            ?: throw IllegalArgumentException("Fichier JSON invalide")

        val bgMode = (root["bgMode"] as? String)?.takeIf { it in VALID_BG_MODES }
            ?: LauncherPrefs.BG_AURORA
        val perf = (root["performanceMode"] as? Boolean) ?: false
        val seasonalEnabled = (root["seasonalEffectsEnabled"] as? Boolean) ?: true
        val effectModeRaw = (root["seasonalEffectMode"] as? String)
        val effectMode = if (effectModeRaw in LauncherPrefs.EFFECT_MODES) {
            effectModeRaw!!
        } else {
            if (seasonalEnabled) LauncherPrefs.EFFECT_MODE_AUTO else LauncherPrefs.EFFECT_MODE_OFF
        }
        val decorMode = if (root["seasonalDecorMode"] == LauncherPrefs.DECOR_OFF) {
            LauncherPrefs.DECOR_OFF
        } else {
            LauncherPrefs.DECOR_GARLAND
        }
        val oledEnabled = (root["oledProtectionEnabled"] as? Boolean) ?: false
        val oledDelayRaw = (root["oledPureDelaySec"] as? Number)?.toInt()
            ?: LauncherPrefs.DEFAULT_OLED_PURE_DELAY_SEC
        val oledDelay = LauncherPrefs.OLED_PURE_DELAYS_SEC.firstOrNull { it == oledDelayRaw }
            ?: LauncherPrefs.DEFAULT_OLED_PURE_DELAY_SEC
        val slideshowRaw = (root["slideshowIntervalSec"] as? Number)?.toInt()
            ?: LauncherPrefs.DEFAULT_SLIDESHOW_INTERVAL_SEC
        val slideshowInterval = LauncherPrefs.SLIDESHOW_INTERVALS_SEC.minByOrNull { kotlin.math.abs(it - slideshowRaw) }
            ?: LauncherPrefs.DEFAULT_SLIDESHOW_INTERVAL_SEC

        val musicEnabled = (root["ambientMusicEnabled"] as? Boolean) ?: true
        val musicAutoSeasonal = (root["ambientMusicAutoSeasonal"] as? Boolean) ?: true
        val musicVolRaw = (root["ambientMusicVolumePercent"] as? Number)?.toInt()
            ?: AmbientMusicMath.DEFAULT_VOLUME_PERCENT
        val musicVol = AmbientMusicMath.nearestStep(musicVolRaw)
        val musicMode = AmbientMusicMath.normalizeMode(root["ambientMusicMode"] as? String)
        val musicTrackId = (root["ambientMusicTrackId"] as? String)?.trim().orEmpty()
        val audioSource = SpotifyAuthMath.normalizeAudioSource(root["audioSource"] as? String)

        val weatherKey = (root["weatherCityKey"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: WeatherCities.KEY_DEFAULT
        val weatherName = (root["weatherCustomCityName"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val weatherLat = (root["weatherCustomLat"] as? Number)?.toDouble()?.takeIf { it in -90.0..90.0 }
        val weatherLon = (root["weatherCustomLon"] as? Number)?.toDouble()?.takeIf { it in -180.0..180.0 }

        val pinnedCustomized = (root["pinnedAppsCustomized"] as? Boolean) ?: false
        val pinnedList = (root["pinnedAppPackages"] as? List<*>)
            ?.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?.distinct()
            ?: emptyList()

        val showSoundbar = (root["showSoundbarTile"] as? Boolean) ?: true

        val hdmiPorts = LinkedHashMap<String, Int>()
        (root["hdmiPorts"] as? Map<*, *>)?.forEach { (k, v) ->
            val key = k?.toString()?.trim().orEmpty()
            val port = (v as? Number)?.toInt()
            if (key.isNotEmpty() && port != null) {
                hdmiPorts[key] = port.coerceIn(0, 8)
            }
        }

        val hdmiStyles = LinkedHashMap<String, String>()
        (root["hdmiStyleOverrides"] as? Map<*, *>)?.forEach { (k, v) ->
            val key = k?.toString()?.trim().orEmpty()
            val style = (v as? String)?.trim().orEmpty()
            if (key.isNotEmpty() && style.isNotEmpty()) {
                hdmiStyles[key] = style
            }
        }

        val onboardingDone = (root["onboardingCompleted"] as? Boolean) ?: true
        val sportsEnabled = (root["sportsWidgetEnabled"] as? Boolean) ?: false
        val sportsLeagues = if (root.containsKey("selectedSportsLeagues")) {
            (root["selectedSportsLeagues"] as? List<*>)
                ?.mapNotNull { (it as? String)?.trim()?.lowercase()?.takeIf { s -> s.isNotEmpty() } }
                ?.distinct()
                ?: emptyList()
        } else {
            LauncherPrefs.DEFAULT_SPORTS_LEAGUES
        }
        val showWeather = (root["showWeatherWidget"] as? Boolean) ?: true
        val welcomeMode = (root["welcomeAnimMode"] as? String)
            ?.takeIf { it in LauncherPrefs.WELCOME_MODES }
            ?: LauncherPrefs.WELCOME_MODE_AUTO
        val welcomeTrigger = (root["welcomeAnimTrigger"] as? String)
            ?.takeIf { it in LauncherPrefs.WELCOME_TRIGGERS }
            ?: LauncherPrefs.WELCOME_TRIGGER_EVERY_LAUNCH
        val dayNightMode = (root["dayNightMode"] as? String)
            ?.takeIf { it in LauncherPrefs.DAY_NIGHT_MODES }
            ?: LauncherPrefs.DAY_NIGHT_OFF
        val dayStart = ((root["dayStartMinutes"] as? Number)?.toInt()
            ?: LauncherPrefs.DEFAULT_DAY_START_MINUTES).coerceIn(0, 23 * 60 + 59)
        val nightStart = ((root["nightStartMinutes"] as? Number)?.toInt()
            ?: LauncherPrefs.DEFAULT_NIGHT_START_MINUTES).coerceIn(0, 23 * 60 + 59)
        val dayBgMode = when (root["dayBgMode"] as? String) {
            LauncherPrefs.BG_STARS -> LauncherPrefs.BG_STARS
            LauncherPrefs.BG_PHOTO -> LauncherPrefs.BG_PHOTO
            else -> LauncherPrefs.BG_AURORA
        }

        LauncherConfigSnapshot(
            bgMode = bgMode,
            performanceMode = perf,
            seasonalEffectsEnabled = seasonalEnabled,
            seasonalEffectMode = effectMode,
            seasonalDecorMode = decorMode,
            oledProtectionEnabled = oledEnabled,
            oledPureDelaySec = oledDelay,
            slideshowIntervalSec = slideshowInterval,
            ambientMusicEnabled = musicEnabled,
            ambientMusicAutoSeasonal = musicAutoSeasonal,
            ambientMusicVolumePercent = musicVol,
            ambientMusicMode = musicMode,
            ambientMusicTrackId = musicTrackId,
            audioSource = audioSource,
            weatherCityKey = weatherKey,
            weatherCustomCityName = weatherName,
            weatherCustomLat = weatherLat,
            weatherCustomLon = weatherLon,
            pinnedAppsCustomized = pinnedCustomized,
            pinnedAppPackages = pinnedList,
            showSoundbarTile = showSoundbar,
            hdmiPorts = hdmiPorts,
            hdmiStyleOverrides = hdmiStyles,
            onboardingCompleted = onboardingDone,
            sportsWidgetEnabled = sportsEnabled,
            selectedSportsLeagues = sportsLeagues,
            showWeatherWidget = showWeather,
            welcomeAnimMode = welcomeMode,
            welcomeAnimTrigger = welcomeTrigger,
            dayNightMode = dayNightMode,
            dayStartMinutes = dayStart,
            nightStartMinutes = nightStart,
            dayBgMode = dayBgMode
        )
    }
}

/**
 * Gère la lecture/écriture du fichier local `launcher-config.json` pour dupliquer ou restaurer
 * l'ensemble des préférences en un clic.
 */
object ConfigBackupManager {

    const val BACKUP_FILENAME = "launcher-config.json"

    fun backupFile(context: Context): File {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        if (!dir.exists()) runCatching { dir.mkdirs() }
        return File(dir, BACKUP_FILENAME)
    }

    fun capture(prefs: LauncherPrefs): LauncherConfigSnapshot {
        val ports = LinkedHashMap<String, Int>()
        val styles = LinkedHashMap<String, String>()
        for (console in LauncherConfig.DEFAULT_CONSOLES) {
            ports[console.id] = prefs.getHdmiPort(console.id, console.defaultHdmi)
            styles[console.id] = prefs.getHdmiStyleOverride(console.id)
        }
        return LauncherConfigSnapshot(
            bgMode = prefs.bgMode,
            performanceMode = prefs.performanceMode,
            seasonalEffectsEnabled = prefs.seasonalEffectsStoredEnabled,
            seasonalEffectMode = prefs.seasonalEffectMode,
            seasonalDecorMode = prefs.seasonalDecorMode,
            oledProtectionEnabled = if (FlavorConfig.ENABLE_OLED_FEATURES) prefs.oledProtectionEnabled else false,
            oledPureDelaySec = prefs.oledPureDelaySec,
            slideshowIntervalSec = prefs.slideshowIntervalSec,
            ambientMusicEnabled = prefs.ambientMusicEnabled,
            ambientMusicAutoSeasonal = prefs.ambientMusicAutoSeasonal,
            ambientMusicVolumePercent = prefs.ambientMusicVolumePercent,
            ambientMusicMode = prefs.ambientMusicMode,
            ambientMusicTrackId = prefs.ambientMusicTrackId,
            audioSource = prefs.audioSource,
            weatherCityKey = prefs.weatherCityKey,
            weatherCustomCityName = prefs.weatherCustomCityName,
            weatherCustomLat = prefs.weatherCustomLat,
            weatherCustomLon = prefs.weatherCustomLon,
            pinnedAppsCustomized = prefs.pinnedAppsCustomized,
            pinnedAppPackages = prefs.pinnedAppPackages,
            showSoundbarTile = prefs.showSoundbarTile,
            hdmiPorts = ports,
            hdmiStyleOverrides = styles,
            onboardingCompleted = prefs.onboardingCompleted,
            sportsWidgetEnabled = prefs.sportsWidgetEnabled,
            selectedSportsLeagues = prefs.selectedSportsLeagues,
            showWeatherWidget = prefs.showWeatherWidget,
            welcomeAnimMode = prefs.welcomeAnimMode,
            welcomeAnimTrigger = prefs.welcomeAnimTrigger,
            dayNightMode = prefs.dayNightMode,
            dayStartMinutes = prefs.dayStartMinutes,
            nightStartMinutes = prefs.nightStartMinutes,
            dayBgMode = prefs.dayBgMode
        )
    }

    fun apply(prefs: LauncherPrefs, snapshot: LauncherConfigSnapshot) {
        prefs.bgMode = snapshot.bgMode
        prefs.performanceMode = snapshot.performanceMode
        prefs.seasonalEffectMode = snapshot.seasonalEffectMode
        prefs.seasonalEffectsEnabled = snapshot.seasonalEffectsEnabled
        prefs.seasonalDecorMode = snapshot.seasonalDecorMode
        if (FlavorConfig.ENABLE_OLED_FEATURES) {
            prefs.oledProtectionEnabled = snapshot.oledProtectionEnabled
            prefs.oledPureDelaySec = snapshot.oledPureDelaySec
        }
        prefs.slideshowIntervalSec = snapshot.slideshowIntervalSec
        prefs.ambientMusicEnabled = snapshot.ambientMusicEnabled
        prefs.ambientMusicAutoSeasonal = snapshot.ambientMusicAutoSeasonal
        prefs.ambientMusicVolumePercent = snapshot.ambientMusicVolumePercent
        prefs.ambientMusicMode = snapshot.ambientMusicMode
        prefs.ambientMusicTrackId = snapshot.ambientMusicTrackId
        prefs.audioSource = snapshot.audioSource
        if (snapshot.weatherCityKey == WeatherCities.KEY_CUSTOM &&
            !snapshot.weatherCustomCityName.isNullOrBlank() &&
            snapshot.weatherCustomLat != null &&
            snapshot.weatherCustomLon != null
        ) {
            prefs.setCustomWeatherCity(
                snapshot.weatherCustomCityName,
                snapshot.weatherCustomLat,
                snapshot.weatherCustomLon
            )
        } else {
            prefs.weatherCityKey = snapshot.weatherCityKey
        }
        if (snapshot.pinnedAppsCustomized) {
            prefs.pinnedAppPackages = snapshot.pinnedAppPackages
        } else {
            prefs.resetPinnedApps()
        }
        prefs.showSoundbarTile = snapshot.showSoundbarTile
        for ((consoleId, port) in snapshot.hdmiPorts) {
            prefs.setHdmiPort(consoleId, port)
        }
        for ((consoleId, styleKey) in snapshot.hdmiStyleOverrides) {
            prefs.setHdmiStyleOverride(consoleId, styleKey)
        }
        prefs.onboardingCompleted = snapshot.onboardingCompleted
        prefs.sportsWidgetEnabled = snapshot.sportsWidgetEnabled
        prefs.selectedSportsLeagues = snapshot.selectedSportsLeagues
        prefs.showWeatherWidget = snapshot.showWeatherWidget
        prefs.welcomeAnimMode = snapshot.welcomeAnimMode
        prefs.welcomeAnimTrigger = snapshot.welcomeAnimTrigger
        prefs.dayNightMode = snapshot.dayNightMode
        prefs.dayStartMinutes = snapshot.dayStartMinutes
        prefs.nightStartMinutes = snapshot.nightStartMinutes
        prefs.dayBgMode = snapshot.dayBgMode
    }

    fun exportToJsonString(prefs: LauncherPrefs): String =
        ConfigBackupSerializer.toJson(capture(prefs), appVersion = BuildConfig.VERSION_NAME)

    fun exportToLocalFile(context: Context, prefs: LauncherPrefs): Result<File> = runCatching {
        val json = exportToJsonString(prefs)
        val file = backupFile(context)
        file.writeText(json, Charsets.UTF_8)
        file
    }

    fun importFromJsonString(prefs: LauncherPrefs, rawJson: String): Result<LauncherConfigSnapshot> =
        ConfigBackupSerializer.fromJson(rawJson).onSuccess { snapshot ->
            apply(prefs, snapshot)
        }

    fun findImportableBackupFile(context: Context): File? {
        val primary = backupFile(context)
        if (primary.isFile && primary.length() > 0L) return primary
        val downloadCandidate = runCatching {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), BACKUP_FILENAME)
        }.getOrNull()
        if (downloadCandidate != null && downloadCandidate.isFile && downloadCandidate.canRead() && downloadCandidate.length() > 0L) {
            return downloadCandidate
        }
        return null
    }

    fun importFromLocalFile(context: Context, prefs: LauncherPrefs): Result<File> = runCatching {
        val file = findImportableBackupFile(context)
            ?: throw IllegalStateException("Aucun fichier $BACKUP_FILENAME trouvé")
        val raw = file.readText(Charsets.UTF_8)
        importFromJsonString(prefs, raw).getOrThrow()
        file
    }
}

/**
 * Codec pur (testable hors Android) pour compresser/décompresser un JSON de configuration
 * en payload QR compact (`oledtv://cfg/v2/<deflate-base64url>`).
 */
object ConfigQrCodec {
    const val PREFIX = "oledtv://cfg/v2/"
    const val MAX_QR_PAYLOAD_CHARS = 1200

    fun encode(rawJson: String): Result<String> = runCatching {
        val input = rawJson.toByteArray(Charsets.UTF_8)
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        val out = ByteArrayOutputStream(input.size)
        try {
            deflater.setInput(input)
            deflater.finish()
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count <= 0) break
                out.write(buf, 0, count)
            }
        } finally {
            deflater.end()
        }
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
        val payload = PREFIX + b64
        require(payload.length <= MAX_QR_PAYLOAD_CHARS) {
            "Configuration trop volumineuse pour un QR autonome (${payload.length} car.)"
        }
        payload
    }

    fun decode(payload: String): Result<String> = runCatching {
        val trimmed = payload.trim()
        require(trimmed.startsWith(PREFIX)) { "Format QR non reconnu" }
        val encoded = trimmed.removePrefix(PREFIX)
        val compressed = Base64.getUrlDecoder().decode(encoded)
        val inflater = Inflater(true)
        val out = ByteArrayOutputStream(compressed.size * 2)
        try {
            inflater.setInput(compressed)
            val buf = ByteArray(1024)
            var total = 0
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count <= 0) break
                total += count
                require(total <= 256 * 1024) { "Configuration compressée trop volumineuse" }
                out.write(buf, 0, count)
            }
        } finally {
            inflater.end()
        }
        out.toString(Charsets.UTF_8.name())
    }
}
