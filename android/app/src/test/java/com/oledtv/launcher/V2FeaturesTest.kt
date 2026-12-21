package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar

class V2FeaturesTest {

    @Test
    fun oledProtectionOffDisablesShiftAndAutoPureMode() {
        val state = OledProtectionMath.evaluate(
            elapsedSec = 123f,
            idleSec = 999f,
            allowAutoPure = true,
            manualPure = false,
            autoPureDelaySec = 120f,
            protectionEnabled = false
        )
        assertEquals(0f, state.uiShiftXDp, 0.0001f)
        assertEquals(0f, state.uiShiftYDp, 0.0001f)
        assertEquals(1f, state.bgScale, 0.0001f)
        assertEquals(1f, state.uiAlpha, 0.0001f)
        assertFalse(state.isPureMode)
    }

    @Test
    fun otaParserHandlesFlavorMapFallbackAndRejectsInsecureHttp() {
        val json = """
            {
              "versionCode": 14,
              "versionName": "2.1.0",
              "changelog": "Améliorations de fluidité",
              "apkUrl": "https://github.com/Benard57/oled-tv-launcher/releases/download/v2.1.0/app-universal-release.apk",
              "apks": {
                "universal": "https://github.com/Benard57/oled-tv-launcher/releases/download/v2.1.0/app-universal-release.apk",
                "personal": "https://github.com/Benard57/oled-tv-launcher/releases/download/v2.1.0/app-personal-release.apk",
                "noa": "https://github.com/Benard57/oled-tv-launcher/releases/download/v2.1.0/app-noa-release.apk"
              }
            }
        """.trimIndent()

        val personal = OtaUpdateParser.parseReleaseInfo(json, "personal")
        assertNotNull(personal)
        assertEquals(14, personal!!.versionCode)
        assertEquals("2.1.0", personal.versionName)
        assertTrue(personal.apkUrl.endsWith("app-personal-release.apk"))
        assertTrue(OtaUpdateParser.isUpdateAvailable(13, personal))
        assertFalse(OtaUpdateParser.isUpdateAvailable(14, personal))

        val fallback = OtaUpdateParser.parseReleaseInfo(json, "unknown_flavor")
        assertNotNull(fallback)
        assertTrue(fallback!!.apkUrl.endsWith("app-universal-release.apk"))

        val insecureJson = """
            {"versionCode": 15, "versionName": "2.2.0", "apkUrl": "http://example.com/evil.apk"}
        """.trimIndent()
        assertNull(OtaUpdateParser.parseReleaseInfo(insecureJson, "universal"))
    }

    @Test
    fun localServerRoutesParseAllPhonePortalEndpoints() {
        val tok = "0123456789abcdef0123456789abcdef"
        assertEquals(LocalServerRoutes.Action.INDEX, LocalServerRoutes.parse("/u/$tok")?.action)
        assertEquals(LocalServerRoutes.Action.STATE, LocalServerRoutes.parse("/u/$tok/state")?.action)
        assertEquals(LocalServerRoutes.Action.UPLOAD_PHOTO, LocalServerRoutes.parse("/u/$tok/upload")?.action)
        assertEquals(LocalServerRoutes.Action.UPLOAD_AUDIO, LocalServerRoutes.parse("/u/$tok/upload-audio")?.action)
        assertEquals(LocalServerRoutes.Action.WEATHER_SEARCH, LocalServerRoutes.parse("/u/$tok/weather/search")?.action)
        assertEquals(LocalServerRoutes.Action.WEATHER_SET, LocalServerRoutes.parse("/u/$tok/weather")?.action)
        assertEquals(LocalServerRoutes.Action.CONFIG_EXPORT, LocalServerRoutes.parse("/u/$tok/config/export")?.action)
        assertEquals(LocalServerRoutes.Action.CONFIG_IMPORT, LocalServerRoutes.parse("/u/$tok/config/import")?.action)
        assertNull(LocalServerRoutes.parse("/u/short/upload"))
        assertNull(LocalServerRoutes.parse("/admin"))

        assertEquals(
            "lofi chill.mp3",
            LocalServerRoutes.sanitizeUploadedFileName("folder/lofi%20chill.mp3", "fallback.mp3")
        )
    }

    @Test
    fun seasonalAndLiveWeatherEffectResolutionRespectsPerformanceMode() {
        val autumnDate = GregorianCalendar(2026, Calendar.OCTOBER, 15)

        assertEquals(
            "season:autumn",
            SeasonalCatalog.resolveActiveEffectKey(
                effectMode = LauncherPrefs.EFFECT_MODE_AUTO,
                performanceMode = false,
                calendar = autumnDate,
                liveWeatherCode = 61
            )
        )
        assertEquals(
            "none",
            SeasonalCatalog.resolveActiveEffectKey(
                effectMode = LauncherPrefs.EFFECT_MODE_AUTO,
                performanceMode = true,
                calendar = autumnDate,
                liveWeatherCode = 61
            )
        )
        assertEquals(
            "weather:rain",
            SeasonalCatalog.resolveActiveEffectKey(
                effectMode = LauncherPrefs.EFFECT_MODE_WEATHER_LIVE,
                performanceMode = false,
                calendar = autumnDate,
                liveWeatherCode = 63
            )
        )
        assertEquals(
            "weather:mist",
            SeasonalCatalog.resolveActiveEffectKey(
                effectMode = LauncherPrefs.EFFECT_MODE_WEATHER_LIVE,
                performanceMode = false,
                calendar = autumnDate,
                liveWeatherCode = 45
            )
        )
        assertEquals(
            "weather:snow",
            SeasonalCatalog.resolveActiveEffectKey(
                effectMode = LauncherPrefs.EFFECT_MODE_WEATHER_LIVE,
                performanceMode = false,
                calendar = autumnDate,
                liveWeatherCode = 73
            )
        )
        assertEquals(
            "none",
            SeasonalCatalog.resolveActiveEffectKey(
                effectMode = LauncherPrefs.EFFECT_MODE_WEATHER_LIVE,
                performanceMode = false,
                calendar = autumnDate,
                liveWeatherCode = 0
            )
        )
    }

    @Test
    fun configBackupJsonRoundTripPreservesAllPreferences() {
        val original = LauncherConfigSnapshot(
            bgMode = LauncherPrefs.BG_BLACK,
            performanceMode = true,
            seasonalEffectsEnabled = false,
            seasonalEffectMode = LauncherPrefs.EFFECT_MODE_WEATHER_LIVE,
            seasonalDecorMode = LauncherPrefs.DECOR_OFF,
            oledProtectionEnabled = true,
            oledPureDelaySec = 600,
            slideshowIntervalSec = 60,
            ambientMusicEnabled = false,
            ambientMusicAutoSeasonal = false,
            ambientMusicVolumePercent = 35,
            ambientMusicMode = AmbientMusicMath.MODE_SHUFFLE,
            ambientMusicTrackId = "raw:silent_night",
            weatherCityKey = WeatherCities.KEY_CUSTOM,
            weatherCustomCityName = "Strasbourg",
            weatherCustomLat = 48.5734,
            weatherCustomLon = 7.7521,
            pinnedAppsCustomized = true,
            pinnedAppPackages = listOf("com.netflix.ninja", "com.google.android.youtube.tv"),
            showSoundbarTile = false,
            hdmiPorts = mapOf("hdmi1" to 1, "hdmi2" to 2, "hdmi3" to 0),
            hdmiStyleOverrides = mapOf("hdmi1" to "playstation", "hdmi2" to "orange"),
            onboardingCompleted = true
        )

        val json = ConfigBackupSerializer.toJson(original, appVersion = "2.0.0", exportedAtMs = 1700000000000L)
        val restored = ConfigBackupSerializer.fromJson(json).getOrThrow()

        assertEquals(original, restored)
        assertTrue(ConfigBackupSerializer.fromJson("not json at all").isFailure)

        // Rétrocompatibilité v2.0.0 : sans le champ ambientMusicAutoSeasonal, défaut à true
        val legacyRestored = ConfigBackupSerializer.fromJson("""{"bgMode":"aurora"}""").getOrThrow()
        assertTrue(legacyRestored.ambientMusicAutoSeasonal)
    }

    @Test
    fun weatherCitiesUniversalDefaultWithoutFlavorCoordsIsOff() {
        val resolved = WeatherCities.resolve(
            key = WeatherCities.KEY_DEFAULT,
            flavorLat = null,
            flavorLon = null,
            flavorCity = null
        )
        assertEquals(WeatherCities.KEY_OFF, resolved.key)
        assertNull(resolved.lat)
        assertNull(resolved.lon)
    }
}
