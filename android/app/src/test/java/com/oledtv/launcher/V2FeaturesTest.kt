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
    fun otaParserHandlesTwoFlavorMapAndRejectsInsecureHttp() {
        val json = """
            {
              "versionCode": 16,
              "versionName": "2.3.0",
              "changelog": "Séparation en 2 éditions TV et OLED",
              "apkUrl": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-tv-release.apk",
              "apks": {
                "tv": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-tv-release.apk",
                "oled": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-oled-release.apk"
              }
            }
        """.trimIndent()

        val tv = OtaUpdateParser.parseReleaseInfo(json, "tv")
        assertNotNull(tv)
        assertEquals(16, tv!!.versionCode)
        assertEquals("2.3.0", tv.versionName)
        assertTrue(tv.apkUrl.endsWith("app-tv-release.apk"))
        assertTrue(OtaUpdateParser.isUpdateAvailable(15, tv))
        assertFalse(OtaUpdateParser.isUpdateAvailable(16, tv))

        val oled = OtaUpdateParser.parseReleaseInfo(json, "oled")
        assertNotNull(oled)
        assertTrue(oled!!.apkUrl.endsWith("app-oled-release.apk"))

        val fallback = OtaUpdateParser.parseReleaseInfo(json, "unknown_flavor")
        assertNotNull(fallback)
        assertTrue(fallback!!.apkUrl.endsWith("app-tv-release.apk"))

        val insecureJson = """
            {"versionCode": 17, "versionName": "2.4.0", "apkUrl": "http://example.com/evil.apk"}
        """.trimIndent()
        assertNull(OtaUpdateParser.parseReleaseInfo(insecureJson, "tv"))
    }

    @Test
    fun backupSerializerOmitsOledFieldsWhenDisabled() {
        val snapshot = LauncherConfigSnapshot(
            oledProtectionEnabled = true,
            oledPureDelaySec = 600
        )
        val tvJson = ConfigBackupSerializer.toJson(snapshot, includeOledFields = false)
        assertFalse(tvJson.contains("oledProtectionEnabled"))
        assertFalse(tvJson.contains("oledPureDelaySec"))

        val oledJson = ConfigBackupSerializer.toJson(snapshot, includeOledFields = true)
        assertTrue(oledJson.contains("oledProtectionEnabled"))
        assertTrue(oledJson.contains("oledPureDelaySec"))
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
        assertEquals(LocalServerRoutes.Action.SLIDESHOW_CONFIG, LocalServerRoutes.parse("/u/$tok/slideshow/config")?.action)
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
            slideshowShuffle = true,
            photoDenoiseLevel = Upscaler4K.DenoiseLevel.STRONG.key,
            ambientMusicEnabled = false,
            ambientMusicAutoSeasonal = false,
            ambientMusicVolumePercent = 40,
            ambientMusicMode = AmbientMusicMath.MODE_SHUFFLE,
            ambientMusicTrackId = "raw:silent_night",
            audioSource = LauncherPrefs.AUDIO_SOURCE_SPOTIFY,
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

        val json = ConfigBackupSerializer.toJson(original, appVersion = "2.5.0", exportedAtMs = 1700000000000L)
        assertFalse(json.contains("spotifyAccessToken"))
        assertFalse(json.contains("spotifyRefreshToken"))
        val restored = ConfigBackupSerializer.fromJson(json).getOrThrow()

        val expected = if (FlavorConfig.ENABLE_OLED_FEATURES) {
            original
        } else {
            original.copy(
                oledProtectionEnabled = false,
                oledPureDelaySec = LauncherPrefs.DEFAULT_OLED_PURE_DELAY_SEC
            )
        }
        assertEquals(expected, restored)
        assertTrue(ConfigBackupSerializer.fromJson("not json at all").isFailure)
        assertTrue(ConfigBackupSerializer.fromJson("").isFailure)
        assertTrue(ConfigBackupSerializer.fromJson("[]").isFailure)
        assertTrue(ConfigBackupSerializer.fromJson("{\"bgMode\":").isFailure)

        // Rétrocompatibilité v2.0.0 : sans les champs récents, défauts sûrs (autoSeasonal=true, audioSource=local)
        val legacyRestored = ConfigBackupSerializer.fromJson("""{"bgMode":"aurora"}""").getOrThrow()
        assertTrue(legacyRestored.ambientMusicAutoSeasonal)
        assertEquals(LauncherPrefs.AUDIO_SOURCE_LOCAL, legacyRestored.audioSource)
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

    @Test
    fun weatherRefreshPolicyUsesShortBackoffWithoutCache() {
        assertTrue(WeatherRefreshPolicy.shouldFetch(force = false, hasCache = false, cacheAgeMs = Long.MAX_VALUE, failureAgeMs = null))
        assertFalse(WeatherRefreshPolicy.shouldFetch(force = false, hasCache = false, cacheAgeMs = Long.MAX_VALUE, failureAgeMs = 5_000L))
        assertTrue(WeatherRefreshPolicy.shouldFetch(force = false, hasCache = false, cacheAgeMs = Long.MAX_VALUE, failureAgeMs = 20_000L))
        assertFalse(WeatherRefreshPolicy.shouldFetch(force = false, hasCache = true, cacheAgeMs = 10 * 60_000L, failureAgeMs = null))
        assertTrue(WeatherRefreshPolicy.shouldFetch(force = false, hasCache = true, cacheAgeMs = 50 * 60_000L, failureAgeMs = null))
        assertFalse(WeatherRefreshPolicy.shouldFetch(force = false, hasCache = true, cacheAgeMs = 50 * 60_000L, failureAgeMs = 60_000L))
        assertFalse(WeatherRefreshPolicy.shouldFetch(force = true, hasCache = true, cacheAgeMs = 1_000L, failureAgeMs = 1_000L).not())
    }

    @Test
    fun flavorIsolationConstantsMatchVariant() {
        if (FlavorConfig.FLAVOR_ID == "oled") {
            assertTrue(FlavorConfig.ENABLE_OLED_FEATURES)
        } else {
            assertEquals("tv", FlavorConfig.FLAVOR_ID)
            assertFalse(FlavorConfig.ENABLE_OLED_FEATURES)
        }
    }
}
