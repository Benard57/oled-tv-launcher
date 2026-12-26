package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoVideoPolicyTest {

    @Test
    fun `shouldTriggerFirstLaunchDemo returns true only before first launch`() {
        assertTrue(DemoVideoPolicy.shouldTriggerFirstLaunchDemo(false))
        assertFalse(DemoVideoPolicy.shouldTriggerFirstLaunchDemo(true))
    }

    @Test
    fun `evaluateEligibility plays stream on capable online TV on fresh install`() {
        val res = DemoVideoPolicy.evaluateEligibility(
            firstLaunchDemoDone = false,
            perfScore = 7,
            isLowRamDevice = false,
            performanceMode = false,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.PLAY_STREAM, res.decision)
        assertEquals("eligible", res.reason)
        assertEquals(2_000L, DemoVideoPolicy.PREPARE_TIMEOUT_MS)
        assertEquals(6, DemoVideoPolicy.MIN_GPU_SCORE)
    }

    @Test
    fun `evaluateEligibility falls back when offline or low GPU score or low RAM or performance mode`() {
        val offline = DemoVideoPolicy.evaluateEligibility(
            firstLaunchDemoDone = false,
            perfScore = 8,
            isLowRamDevice = false,
            performanceMode = false,
            hasActiveNetwork = false,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, offline.decision)
        assertEquals("offline", offline.reason)

        val weakGpu = DemoVideoPolicy.evaluateEligibility(
            firstLaunchDemoDone = false,
            perfScore = 5,
            isLowRamDevice = false,
            performanceMode = false,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, weakGpu.decision)
        assertEquals("gpu_score_below_min", weakGpu.reason)

        val lowRam = DemoVideoPolicy.evaluateEligibility(
            firstLaunchDemoDone = false,
            perfScore = 8,
            isLowRamDevice = true,
            performanceMode = false,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, lowRam.decision)
        assertEquals("low_ram_device", lowRam.reason)

        val perfMode = DemoVideoPolicy.evaluateEligibility(
            firstLaunchDemoDone = false,
            perfScore = 9,
            isLowRamDevice = false,
            performanceMode = true,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, perfMode.decision)
        assertEquals("performance_mode", perfMode.reason)

        val alreadyDone = DemoVideoPolicy.evaluateEligibility(
            firstLaunchDemoDone = true,
            perfScore = 9,
            isLowRamDevice = false,
            performanceMode = false,
            hasActiveNetwork = true,
            videoUrl = OtaUpdateParser.DEFAULT_DEMO_VIDEO_URL
        )
        assertEquals(DemoVideoDecision.FALLBACK_WELCOME, alreadyDone.decision)
        assertEquals("already_done", alreadyDone.reason)

        val unsafeUrl = DemoVideoPolicy.evaluateEligibility(
            firstLaunchDemoDone = false,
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
}
