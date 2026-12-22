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
        assertTrue(WelcomeOverlayView.FULL_DURATION_MS in 8500L..9000L)
    }

    // ---------- 2. SportsParser & SportsRefreshPolicy ----------

    @Test
    fun `SportsLeague catalog includes all 7 requested leagues`() {
        val ids = SportsLeague.entries.map { it.id }.toSet()
        assertTrue(ids.containsAll(listOf("nba", "ligue1", "ucl", "epl", "laliga", "seriea", "bundesliga")))
        assertTrue(SportsLeague.UCL.scoreboardUrl().contains("uefa.champions/scoreboard"))
        assertTrue(SportsLeague.NBA.scoreboardUrl().contains("basketball/nba/scoreboard"))
    }

    @Test
    fun `SportsParser parses ESPN scoreboard JSON and prioritizes LIVE match`() {
        val sampleJson = """
            {
              "events": [
                {
                  "date": "2026-12-22T20:00Z",
                  "competitions": [{
                    "status": { "type": { "state": "in", "shortDetail": "67'" } },
                    "competitors": [
                      { "homeAway": "home", "score": "2", "team": { "abbreviation": "PSG" } },
                      { "homeAway": "away", "score": "1", "team": { "abbreviation": "BAY" } }
                    ]
                  }]
                },
                {
                  "date": "2026-12-23T20:00Z",
                  "competitions": [{
                    "status": { "type": { "state": "pre", "shortDetail": "Dem. 21:00" } },
                    "competitors": [
                      { "homeAway": "home", "score": "0", "team": { "abbreviation": "RMA" } },
                      { "homeAway": "away", "score": "0", "team": { "abbreviation": "MCI" } }
                    ]
                  }]
                }
              ]
            }
        """.trimIndent()

        val parsed = SportsParser.parseEspnScoreboard(SportsLeague.UCL, sampleJson, nowMs = 1797969600000L)
        assertEquals(2, parsed.size)
        val pick = SportsRefreshPolicy.pickHighlight(parsed, nowMs = 1797969600000L)
        assertNotNull(pick)
        assertEquals(SportsMatchState.LIVE, pick!!.state)
        assertEquals("PSG 2 – 1 BAY", pick.headlineText())
        assertEquals("En direct · 67'", pick.subtitleText())

        // Cache round-trip
        val decoded = SportsParser.decodeCache(SportsParser.encodeCache(parsed))
        assertEquals(2, decoded.size)
        assertEquals("PSG", decoded[0].homeAbbr)
    }

    @Test
    fun `SportsRefreshPolicy enforces 15 min live and 30 min idle cache TTL`() {
        assertFalse(
            SportsRefreshPolicy.shouldFetch(
                force = false, hasCache = true, hasLiveMatch = true,
                cacheAgeMs = 10 * 60 * 1000L, failureAgeMs = null
            )
        )
        assertTrue(
            SportsRefreshPolicy.shouldFetch(
                force = false, hasCache = true, hasLiveMatch = true,
                cacheAgeMs = 16 * 60 * 1000L, failureAgeMs = null
            )
        )
        assertFalse(
            SportsRefreshPolicy.shouldFetch(
                force = false, hasCache = true, hasLiveMatch = false,
                cacheAgeMs = 20 * 60 * 1000L, failureAgeMs = null
            )
        )
        assertFalse(
            SportsRefreshPolicy.shouldFetch(
                force = false, hasCache = false, hasLiveMatch = false,
                cacheAgeMs = Long.MAX_VALUE, failureAgeMs = 2 * 60 * 1000L
            )
        )
    }

    // ---------- 3. DayNightScheduler ----------

    @Test
    fun `DayNightScheduler evaluates scheduled day and night windows accurately`() {
        val dayStart = 7 * 60 + 30   // 07:30
        val nightStart = 20 * 60 + 30 // 20:30
        assertFalse(DayNightScheduler.isNightTime(12 * 60, dayStart, nightStart))
        assertTrue(DayNightScheduler.isNightTime(21 * 60, dayStart, nightStart))
        assertTrue(DayNightScheduler.isNightTime(2 * 60, dayStart, nightStart))
        assertEquals("07:30", DayNightScheduler.formatMinutes(dayStart))
        assertEquals(0, DayNightScheduler.stepMinutes(23 * 60 + 30, 30))
    }

    @Test
    fun `DayNightScheduler computes realistic solar sunrise and sunset for Paris`() {
        val winter = DayNightScheduler.computeSunWindow(dayOfYear = 355, latitudeDeg = 48.8566, longitudeDeg = 2.3522, utcOffsetMinutes = 60)
        val summer = DayNightScheduler.computeSunWindow(dayOfYear = 172, latitudeDeg = 48.8566, longitudeDeg = 2.3522, utcOffsetMinutes = 120)
        assertTrue(winter.sunriseMinutes in 480..540) // ~08:00–09:00
        assertTrue(winter.sunsetMinutes in 990..1050) // ~16:30–17:30
        assertTrue(summer.sunriseMinutes < winter.sunriseMinutes)
        assertTrue(summer.sunsetMinutes > winter.sunsetMinutes)
    }

    // ---------- 4. FrameMetricsBuffer (Santé TV) ----------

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
        assertEquals(LauncherPrefs.DEFAULT_SPORTS_LEAGUES, fromV1.selectedSportsLeagues)
        assertTrue(fromV1.showWeatherWidget)
        assertFalse(fromV1.sportsWidgetEnabled)
        assertEquals(LauncherPrefs.WELCOME_TRIGGER_EVERY_LAUNCH, fromV1.welcomeAnimTrigger)

        val v2Snap = LauncherConfigSnapshot(
            bgMode = LauncherPrefs.BG_BLACK,
            sportsWidgetEnabled = true,
            selectedSportsLeagues = listOf("nba", "ucl", "epl"),
            showWeatherWidget = true,
            welcomeAnimMode = LauncherPrefs.WELCOME_MODE_FALLBACK,
            dayNightMode = LauncherPrefs.DAY_NIGHT_SCHEDULED,
            dayStartMinutes = 8 * 60,
            nightStartMinutes = 21 * 60,
            dayBgMode = LauncherPrefs.BG_STARS
        )
        val encodedJson = ConfigBackupSerializer.toJson(v2Snap, appVersion = "3.0.0", includeOledFields = true)
        val decoded = ConfigBackupSerializer.fromJson(encodedJson).getOrThrow()
        assertEquals(listOf("nba", "ucl", "epl"), decoded.selectedSportsLeagues)
        assertTrue(decoded.showWeatherWidget)
        assertEquals(LauncherPrefs.WELCOME_MODE_FALLBACK, decoded.welcomeAnimMode)
        assertEquals(LauncherPrefs.DAY_NIGHT_SCHEDULED, decoded.dayNightMode)
        assertEquals(8 * 60, decoded.dayStartMinutes)
        assertEquals(21 * 60, decoded.nightStartMinutes)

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
}
