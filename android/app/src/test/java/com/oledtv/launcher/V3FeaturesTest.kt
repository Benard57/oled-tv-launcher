package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V3FeaturesTest {

    // ---------- 1. DevicePerfScorer ----------

    @Test
    fun `DevicePerfScorer selects FULL for capable 2GB+ quad-core TV`() {
        val res = DevicePerfScorer.evaluate(
            DevicePerfSignals(
                isLowRamDevice = false,
                totalRamMb = 2764L,
                cpuCores = 4,
                glRenderer = "Mali-G52 MC1",
                medianFrameMs = 16.6f,
                performanceMode = false
            )
        )
        assertEquals(9, res.score)
        assertEquals(WelcomeAnimDecision.FULL, res.decision)
    }

    @Test
    fun `DevicePerfScorer selects FALLBACK for modest mid-low TV`() {
        val res = DevicePerfScorer.evaluate(
            DevicePerfSignals(
                isLowRamDevice = false,
                totalRamMb = 1536L,
                cpuCores = 4,
                glRenderer = "Mali-G31",
                medianFrameMs = 24f,
                performanceMode = false
            )
        )
        assertEquals(5, res.score)
        assertEquals(WelcomeAnimDecision.FALLBACK, res.decision)
    }

    @Test
    fun `DevicePerfScorer selects SKIP on very low-end or performance mode`() {
        val lowEnd = DevicePerfScorer.evaluate(
            DevicePerfSignals(
                isLowRamDevice = false,
                totalRamMb = 1024L,
                cpuCores = 2,
                glRenderer = "Mali-400 MP",
                medianFrameMs = 38f,
                performanceMode = false
            )
        )
        assertEquals(WelcomeAnimDecision.SKIP, lowEnd.decision)

        val perfMode = DevicePerfScorer.evaluate(
            DevicePerfSignals(
                isLowRamDevice = false,
                totalRamMb = 4096L,
                cpuCores = 8,
                glRenderer = "Adreno (TM) 650",
                medianFrameMs = 16f,
                performanceMode = true
            )
        )
        assertEquals(WelcomeAnimDecision.SKIP, perfMode.decision)
    }

    @Test
    fun `DevicePerfScorer vetoes FULL on Android Low-RAM device`() {
        val res = DevicePerfScorer.evaluate(
            DevicePerfSignals(
                isLowRamDevice = true,
                totalRamMb = 1536L,
                cpuCores = 4,
                glRenderer = "Mali-G52",
                medianFrameMs = 16.6f,
                performanceMode = false
            )
        )
        assertEquals(WelcomeAnimDecision.FALLBACK, res.decision)
    }

    @Test
    fun `DevicePerfScorer respects user mode overrides`() {
        val autoFull = DevicePerfResult(8, 9, WelcomeAnimDecision.FULL, "ok", "Mali-G52")
        assertEquals(
            WelcomeAnimDecision.FALLBACK,
            DevicePerfScorer.resolveEffectiveDecision(LauncherPrefs.WELCOME_MODE_FALLBACK, autoFull, false)
        )
        assertEquals(
            WelcomeAnimDecision.SKIP,
            DevicePerfScorer.resolveEffectiveDecision(LauncherPrefs.WELCOME_MODE_OFF, autoFull, false)
        )
        assertEquals(
            WelcomeAnimDecision.SKIP,
            DevicePerfScorer.resolveEffectiveDecision(LauncherPrefs.WELCOME_MODE_FULL, autoFull, true)
        )
    }

    @Test
    fun `DevicePerfScorer selects FULL on unprobed first boot for capable 2GB+ quad-core TV`() {
        val firstBoot = DevicePerfScorer.evaluate(
            DevicePerfSignals(
                isLowRamDevice = false,
                totalRamMb = 2764L,
                cpuCores = 4,
                glRenderer = null,
                medianFrameMs = null,
                performanceMode = false
            )
        )
        assertEquals(7, firstBoot.score)
        assertEquals(WelcomeAnimDecision.FULL, firstBoot.decision)
        assertEquals(3200L, WelcomeOverlayView.FULL_DURATION_MS)
        assertTrue(WelcomeOverlayView.FULL_DURATION_MS in 2500L..3500L)
        assertEquals(2500L, WelcomeOverlayView.FALLBACK_DURATION_MS)
        assertTrue(WelcomeOverlayView.FALLBACK_DURATION_MS in 2000L..3000L)
    }

    // ---------- 2. FrameMetricsBuffer (Santé TV) ----------

    @Test
    fun `FrameMetricsBuffer computes FPS and ignores outliers`() {
        val buf = FrameMetricsBuffer(10)
        repeat(10) { buf.recordFrameDeltaMs(16.666f) }
        buf.recordFrameDeltaMs(500f) // outlier ignoré
        buf.recordFrameDeltaMs(-2f)  // invalide ignoré
        assertEquals(60, buf.estimatedFps())
        assertTrue(buf.averageFrameTimeMs() in 16.5f..16.8f)
        buf.reset()
        assertEquals(0, buf.estimatedFps())
    }

    // ---------- 5. ConfigBackupSerializer v2 & ConfigQrCodec ----------

    @Test
    fun `ConfigBackupSerializer v2 preserves v1 compatibility and round-trips v3 fields`() {
        val v1Json = """{"schemaVersion":1,"bgMode":"stars","ambientMusicVolumePercent":40,"pinnedAppsCustomized":true,"pinnedAppPackages":["com.netflix.ninja"]}"""
        val fromV1 = ConfigBackupSerializer.fromJson(v1Json).getOrThrow()
        assertEquals(LauncherPrefs.BG_STARS, fromV1.bgMode)
        assertEquals(40, fromV1.ambientMusicVolumePercent)
        assertTrue(fromV1.showWeatherWidget)
        assertEquals(LauncherPrefs.WELCOME_TRIGGER_EVERY_LAUNCH, fromV1.welcomeAnimTrigger)

        val v2Snap = LauncherConfigSnapshot(
            bgMode = LauncherPrefs.BG_BLACK,
            showWeatherWidget = true,
            welcomeAnimMode = LauncherPrefs.WELCOME_MODE_FALLBACK
        )
        val encodedJson = ConfigBackupSerializer.toJson(v2Snap, appVersion = "3.1.0", includeOledFields = true)
        val decoded = ConfigBackupSerializer.fromJson(encodedJson).getOrThrow()
        assertTrue(decoded.showWeatherWidget)
        assertEquals(LauncherPrefs.WELCOME_MODE_FALLBACK, decoded.welcomeAnimMode)

        val qrPayload = ConfigQrCodec.encode(encodedJson).getOrThrow()
        assertTrue(qrPayload.startsWith(ConfigQrCodec.PREFIX))
        val unpackedJson = ConfigQrCodec.decode(qrPayload).getOrThrow()
        assertEquals(encodedJson, unpackedJson)
        assertTrue(ConfigQrCodec.decode("invalid://payload").isFailure)
    }

    // ---------- 6. AppSearchMath (filtrage en mémoire) ----------

    @Test
    fun `AppSearchMath prioritizes exact and prefix matches without decoding icons`() {
        val apps = listOf(
            LauncherConfig.InstalledApp("MyTube Player", "com.example.mytube", null),
            LauncherConfig.InstalledApp("YouTube", "com.google.android.youtube.tv", LauncherConfig.Apps.YOUTUBE),
            LauncherConfig.InstalledApp("YouTube Music", "com.google.android.youtube.tvmusic", null),
            LauncherConfig.InstalledApp("Netflix", "com.netflix.ninja", LauncherConfig.Apps.NETFLIX),
            LauncherConfig.InstalledApp("Kodi", "org.xbmc.kodi", null)
        )

        val ytResults = AppSearchMath.filterApps(apps, "youtube")
        assertEquals(listOf("com.google.android.youtube.tv", "com.google.android.youtube.tvmusic"), ytResults.map { it.packageName })

        val pkgResults = AppSearchMath.filterApps(apps, "xbmc")
        assertEquals(listOf("org.xbmc.kodi"), pkgResults.map { it.packageName })

        val emptyResults = AppSearchMath.filterApps(apps, "   ")
        assertEquals(5, emptyResults.size)
        // Les apps connues remontent en premier quand la requête est vide
        assertTrue(emptyResults[0].matchedSpec != null)
        assertTrue(emptyResults[1].matchedSpec != null)

        assertTrue(AppSearchMath.filterApps(apps, "inexistant").isEmpty())
    }

    // ---------- 7. HomeFocusMath & sous-titre dynamique de bienvenue ----------

    @Test
    fun `HomeFocusMath skips detached lastFocused tile and picks first attached visible focusable tile`() {
        val candidates = listOf(
            HomeFocusMath.TileFocusState(attached = false, inAppsRow = false, visible = true, focusable = true),
            HomeFocusMath.TileFocusState(attached = true, inAppsRow = true, visible = false, focusable = true),
            HomeFocusMath.TileFocusState(attached = true, inAppsRow = true, visible = true, focusable = true)
        )
        assertEquals(2, HomeFocusMath.selectBestAppTileIndex(candidates))

        val preAttach = listOf(
            HomeFocusMath.TileFocusState(attached = false, inAppsRow = true, visible = true, focusable = true),
            HomeFocusMath.TileFocusState(attached = false, inAppsRow = true, visible = true, focusable = true)
        )
        assertEquals(0, HomeFocusMath.selectBestAppTileIndex(preAttach))
        assertEquals(-1, HomeFocusMath.selectBestAppTileIndex(emptyList()))

        assertTrue(HomeFocusMath.shouldRouteHeaderDownToApps(isHomeScreen = true, focusInHeader = true, appsCount = 3))
        assertFalse(HomeFocusMath.shouldRouteHeaderDownToApps(isHomeScreen = false, focusInHeader = true, appsCount = 3))
        assertFalse(HomeFocusMath.shouldRouteHeaderDownToApps(isHomeScreen = true, focusInHeader = false, appsCount = 3))
        assertFalse(HomeFocusMath.shouldRouteHeaderDownToApps(isHomeScreen = true, focusInHeader = true, appsCount = 0))
    }

    @Test
    fun `WelcomeOverlayView subtitle dynamically reflects BuildConfig VERSION_NAME`() {
        assertEquals("OLED TV LAUNCHER  ·  V3.1.1", WelcomeOverlayView.formatSubtitle("3.1.1"))
        assertEquals("OLED TV LAUNCHER", WelcomeOverlayView.formatSubtitle("   "))
        assertTrue(WelcomeOverlayView.formatSubtitle().endsWith(BuildConfig.VERSION_NAME.uppercase()))
    }
}
