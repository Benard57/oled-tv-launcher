package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoVideoPolicyTest {

    @Test
    fun `isRealTvBoot returns true only under 120 seconds uptime`() {
        assertTrue(DemoVideoPolicy.isRealTvBoot(0L))
        assertTrue(DemoVideoPolicy.isRealTvBoot(45_000L))
        assertTrue(DemoVideoPolicy.isRealTvBoot(119_999L))
        assertFalse(DemoVideoPolicy.isRealTvBoot(120_000L))
        assertFalse(DemoVideoPolicy.isRealTvBoot(600_000L))
        assertFalse(DemoVideoPolicy.isRealTvBoot(-1L))
    }

    @Test
    fun `shouldTriggerFirstBootDemo requires pending flag, not done, and real TV boot`() {
        assertTrue(
            DemoVideoPolicy.shouldTriggerFirstBootDemo(
                pendingFirstBootDemo = true,
                firstLaunchDemoDone = false,
                elapsedRealtimeMs = 25_000L
            )
        )
        // Ouverture manuelle juste après installation (TV allumée depuis > 2 min) : ne déclenche pas
        assertFalse(
            DemoVideoPolicy.shouldTriggerFirstBootDemo(
                pendingFirstBootDemo = true,
                firstLaunchDemoDone = false,
                elapsedRealtimeMs = 180_000L
            )
        )
        // Déjà jouée / consommée
        assertFalse(
            DemoVideoPolicy.shouldTriggerFirstBootDemo(
                pendingFirstBootDemo = false,
                firstLaunchDemoDone = false,
                elapsedRealtimeMs = 15_000L
            )
        )
        assertFalse(
            DemoVideoPolicy.shouldTriggerFirstBootDemo(
                pendingFirstBootDemo = true,
                firstLaunchDemoDone = true,
                elapsedRealtimeMs = 15_000L
            )
        )
    }

    @Test
    fun `evaluateEligibility plays stream on capable online TV during real boot`() {
        val res = DemoVideoPolicy.evaluateEligibility(
            pendingFirstBootDemo = true,
            firstLaunchDemoDone = false,
            elapsedRealtimeMs = 30_000L,
            perfScore = 7,
            isLowRamDevice = false,
            performanceMode = false,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.PLAY_STREAM, res.decision)
        assertEquals("eligible", res.reason)
        assertEquals(2_500L, DemoVideoPolicy.PREPARE_TIMEOUT_MS)
        assertEquals(10_000L, DemoVideoPolicy.MANUAL_REPLAY_TIMEOUT_MS)
        assertEquals(10_000, DemoVideoPolicy.DOWNLOAD_TIMEOUT_MS)
        assertEquals(120_000L, DemoVideoPolicy.REAL_BOOT_MAX_UPTIME_MS)
        assertEquals(6, DemoVideoPolicy.MIN_GPU_SCORE)
    }

    @Test
    fun `evaluateEligibility falls back on manual launch, offline, low GPU, low RAM, perf mode, or already done`() {
        val manualLaunch = DemoVideoPolicy.evaluateEligibility(
            pendingFirstBootDemo = true,
            firstLaunchDemoDone = false,
            elapsedRealtimeMs = 240_000L,
            perfScore = 9,
            isLowRamDevice = false,
            performanceMode = false,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, manualLaunch.decision)
        assertEquals("not_real_tv_boot", manualLaunch.reason)

        val offline = DemoVideoPolicy.evaluateEligibility(
            pendingFirstBootDemo = true,
            firstLaunchDemoDone = false,
            elapsedRealtimeMs = 20_000L,
            perfScore = 8,
            isLowRamDevice = false,
            performanceMode = false,
            hasActiveNetwork = false,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, offline.decision)
        assertEquals("offline", offline.reason)

        val weakGpu = DemoVideoPolicy.evaluateEligibility(
            pendingFirstBootDemo = true,
            firstLaunchDemoDone = false,
            elapsedRealtimeMs = 20_000L,
            perfScore = 5,
            isLowRamDevice = false,
            performanceMode = false,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, weakGpu.decision)
        assertEquals("gpu_score_below_min", weakGpu.reason)

        val lowRam = DemoVideoPolicy.evaluateEligibility(
            pendingFirstBootDemo = true,
            firstLaunchDemoDone = false,
            elapsedRealtimeMs = 20_000L,
            perfScore = 8,
            isLowRamDevice = true,
            performanceMode = false,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, lowRam.decision)
        assertEquals("low_ram_device", lowRam.reason)

        val perfMode = DemoVideoPolicy.evaluateEligibility(
            pendingFirstBootDemo = true,
            firstLaunchDemoDone = false,
            elapsedRealtimeMs = 20_000L,
            perfScore = 9,
            isLowRamDevice = false,
            performanceMode = true,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, perfMode.decision)
        assertEquals("performance_mode", perfMode.reason)

        val alreadyDone = DemoVideoPolicy.evaluateEligibility(
            pendingFirstBootDemo = false,
            firstLaunchDemoDone = true,
            elapsedRealtimeMs = 20_000L,
            perfScore = 9,
            isLowRamDevice = false,
            performanceMode = false,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, alreadyDone.decision)
        assertEquals("already_done", alreadyDone.reason)

        val unsafeUrl = DemoVideoPolicy.evaluateEligibility(
            pendingFirstBootDemo = true,
            firstLaunchDemoDone = false,
            elapsedRealtimeMs = 20_000L,
            perfScore = 9,
            isLowRamDevice = false,
            performanceMode = false,
            hasActiveNetwork = true,
            videoUrl = "http://insecure.example/demo.mp4"
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, unsafeUrl.decision)
        assertEquals("invalid_url", unsafeUrl.reason)
    }

    @Test
    fun `OtaUpdateParser parses custom demoVideoUrl and falls back to default when absent`() {
        val withDemo = """
            {
              "versionCode": 34,
              "versionName": "3.2.0",
              "changelog": "Demo",
              "apkUrl": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-tv-release.apk",
              "demoVideoUrl": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/demo-tv-30fps.mp4"
            }
        """.trimIndent()
        val parsed = OtaUpdateParser.parseReleaseInfo(withDemo, "tv")
        assertNotNull(parsed)
        assertEquals(OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL, parsed!!.demoVideoUrl)

        val withoutDemo = """
            {
              "versionCode": 33,
              "versionName": "3.1.1",
              "changelog": "Legacy",
              "apkUrl": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-tv-release.apk"
            }
        """.trimIndent()
        val parsedLegacy = OtaUpdateParser.parseReleaseInfo(withoutDemo, "tv")
        assertNotNull(parsedLegacy)
        assertEquals(OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL, parsedLegacy!!.demoVideoUrl)
    }

    @Test
    fun `DemoVideoUrlResolver detects redirect status codes and validates targets`() {
        listOf(301, 302, 303, 307, 308).forEach { code ->
            assertTrue("Expected $code to be redirect", DemoVideoUrlResolver.isRedirectStatus(code))
        }
        listOf(200, 206, 403, 404, 500).forEach { code ->
            assertFalse("Expected $code not to be redirect", DemoVideoUrlResolver.isRedirectStatus(code))
        }

        val absTarget = DemoVideoUrlResolver.resolveRedirectTarget(
            "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/demo-tv-30fps.mp4",
            "https://release-assets.githubusercontent.com/github-production-release-asset/demo.mp4"
        )
        assertEquals("https://release-assets.githubusercontent.com/github-production-release-asset/demo.mp4", absTarget)

        val relTarget = DemoVideoUrlResolver.resolveRedirectTarget(
            "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/demo-tv-30fps.mp4",
            "/Benard57/oled-tv-launcher/releases/download/v3.2.1/demo-tv-30fps.mp4"
        )
        assertEquals("https://github.com/Benard57/oled-tv-launcher/releases/download/v3.2.1/demo-tv-30fps.mp4", relTarget)

        assertNull(
            DemoVideoUrlResolver.resolveRedirectTarget(
                "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/demo-tv-30fps.mp4",
                "http://insecure.example/demo.mp4"
            )
        )
        assertNull(
            DemoVideoUrlResolver.resolveRedirectTarget(
                "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/demo-tv-30fps.mp4",
                "   "
            )
        )
        assertNull(
            DemoVideoUrlResolver.resolveRedirectTarget(
                "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/demo-tv-30fps.mp4",
                null
            )
        )
    }

    @Test
    fun `DemoVideoUrlResolver formats short error reasons for Toast`() {
        assertEquals(
            "HTTP 403",
            DemoVideoUrlResolver.formatShortError(DemoHttpException(403, "https://example.com"))
        )
        assertEquals(
            "timeout réseau",
            DemoVideoUrlResolver.formatShortError(java.net.SocketTimeoutException("read timed out"))
        )
        assertEquals(
            "hors-ligne / DNS",
            DemoVideoUrlResolver.formatShortError(java.net.UnknownHostException("github.com"))
        )
        assertEquals(
            "SSL",
            DemoVideoUrlResolver.formatShortError(javax.net.ssl.SSLHandshakeException("handshake failed"))
        )
        assertEquals(
            "MP 1 / -1004",
            DemoVideoUrlResolver.formatMediaPlayerError(1, -1004)
        )
    }
}
