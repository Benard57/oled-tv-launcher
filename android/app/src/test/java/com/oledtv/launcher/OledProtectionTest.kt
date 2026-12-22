package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OledProtectionTest {

    @Test
    fun pixelShiftStaysWithinSafeBounds() {
        for (sec in 0..1200 step 13) {
            val state = OledProtectionMath.evaluate(sec.toFloat(), idleSec = 0f, allowAutoPure = true)
            assertTrue(abs(state.uiShiftXDp) <= OledProtectionMath.UI_SHIFT_AMP_X_DP + 0.01f)
            assertTrue(abs(state.uiShiftYDp) <= OledProtectionMath.UI_SHIFT_AMP_Y_DP + 0.01f)
            assertTrue(state.bgScale >= 1.014f && state.bgScale <= 1.042f)
            assertEquals(1f, state.uiAlpha, 0.001f)
            assertFalse(state.isPureMode)
        }
    }

    @Test
    fun inactivityEntersPureModeAtFiveMinutes() {
        val beforeFiveMin = OledProtectionMath.evaluate(100f, idleSec = 295f, allowAutoPure = true)
        val midFade = OledProtectionMath.evaluate(100f, idleSec = 302f, allowAutoPure = true)
        val afterFade = OledProtectionMath.evaluate(100f, idleSec = 310f, allowAutoPure = true)

        assertEquals(1f, beforeFiveMin.uiAlpha, 0.001f)
        assertFalse(beforeFiveMin.isPureMode)

        assertTrue(midFade.isPureMode)
        assertTrue("Expected smooth fade around 302s, got ${midFade.uiAlpha}", midFade.uiAlpha in 0.1f..0.9f)

        assertTrue(afterFade.isPureMode)
        assertEquals(0f, afterFade.uiAlpha, 0.001f)
    }

    @Test
    fun manualPureModeImmediatelyHidesUiEvenWhenActive() {
        val state = OledProtectionMath.evaluate(50f, idleSec = 0f, allowAutoPure = true, manualPure = true)
        assertTrue(state.isPureMode)
        assertEquals(0f, state.uiAlpha, 0.001f)
    }

    @Test
    fun autoPureModeDisabledWhenOffHomeScreen() {
        val state = OledProtectionMath.evaluate(200f, idleSec = 900f, allowAutoPure = false)
        assertEquals(1f, state.uiAlpha, 0.001f)
        assertFalse(state.isPureMode)
    }

    @Test
    fun slideshowIntervalFormattingAndStepping() {
        assertEquals("5 s", SlideshowMath.formatInterval(5))
        assertEquals("10 s", SlideshowMath.formatInterval(10))
        assertEquals("15 s", SlideshowMath.formatInterval(15))
        assertEquals("30 s", SlideshowMath.formatInterval(30))
        assertEquals("1 min", SlideshowMath.formatInterval(60))
        assertEquals("5 min", SlideshowMath.formatInterval(300))

        assertEquals(5, SlideshowMath.stepInterval(5, -1, wrap = false))
        assertEquals(10, SlideshowMath.stepInterval(5, 1, wrap = false))
        assertEquals(15, SlideshowMath.stepInterval(10, 1, wrap = false))
        assertEquals(60, SlideshowMath.stepInterval(30, 1, wrap = false))
        assertEquals(300, SlideshowMath.stepInterval(300, 1, wrap = false))
        assertEquals(5, SlideshowMath.stepInterval(300, 1, wrap = true))
        assertEquals(300, SlideshowMath.stepInterval(5, -1, wrap = true))

        assertFalse(SlideshowMath.canDecrement(5))
        assertTrue(SlideshowMath.canIncrement(5))
        assertTrue(SlideshowMath.canDecrement(30))
        assertTrue(SlideshowMath.canIncrement(30))
        assertTrue(SlideshowMath.canDecrement(300))
        assertFalse(SlideshowMath.canIncrement(300))

        assertEquals(false to true, SlideshowMath.arrowBounds(AmbientMusicMath.VOLUME_STEPS, 0))
        assertEquals(true to true, SlideshowMath.arrowBounds(AmbientMusicMath.VOLUME_STEPS, 50))
        assertEquals(true to false, SlideshowMath.arrowBounds(AmbientMusicMath.VOLUME_STEPS, 100))
        assertEquals(false to true, SlideshowMath.arrowBounds(LauncherPrefs.OLED_PURE_DELAYS_SEC, 120))
        assertEquals(true to false, SlideshowMath.arrowBounds(LauncherPrefs.OLED_PURE_DELAYS_SEC, 0))
    }

    @Test
    fun dynamicInSampleSizeNeverDownscalesBelowScreen() {
        assertEquals(1, SlideshowMath.calculateInSampleSize(3840, 2160, 3840, 2160))
        assertEquals(2, SlideshowMath.calculateInSampleSize(3840, 2160, 1920, 1080))
        assertEquals(1, SlideshowMath.calculateInSampleSize(1920, 1080, 1920, 1080))
        assertEquals(1, SlideshowMath.calculateInSampleSize(1920, 1080, 3840, 2160))
        assertEquals(1, SlideshowMath.calculateInSampleSize(2560, 1440, 1920, 1080))
        assertEquals(2, SlideshowMath.calculateInSampleSize(7680, 4320, 3840, 2160))
        assertEquals(4, SlideshowMath.calculateInSampleSize(7680, 4320, 1920, 1080))
        assertEquals(1, SlideshowMath.calculateInSampleSize(0, 0, 1920, 1080))

        // Plafonnement 1080p + RGB_565 sur toutes les éditions (optimisation Native Heap)
        assertEquals(1920 to 1080, SlideshowMath.capTargetDimensions(3840, 2160))
        assertEquals(1280 to 720, SlideshowMath.capTargetDimensions(1280, 720))
        assertEquals(1920 to 1080, SlideshowMath.computeCappedDimensions(3840, 2160))
        assertEquals(1920 to 1080, SlideshowMath.computeCappedDimensions(2560, 1440))
        assertEquals(1280 to 720, SlideshowMath.computeCappedDimensions(1280, 720))
        assertEquals(1440 to 1080, SlideshowMath.computeCappedDimensions(4000, 3000))
        assertFalse(SlideshowMath.shouldUseHighBitDepth(true))
        assertFalse(SlideshowMath.shouldUseHighBitDepth(false))
    }

    @Test
    fun photoModeDisablesBackgroundTransformForPureModeStability() {
        assertTrue(OledProtectionMath.shouldApplyBackgroundTransform(bgAnimated = true, isPhotoMode = false))
        assertFalse(OledProtectionMath.shouldApplyBackgroundTransform(bgAnimated = true, isPhotoMode = true))
        assertFalse(OledProtectionMath.shouldApplyBackgroundTransform(bgAnimated = false, isPhotoMode = false))
        assertFalse(OledProtectionMath.shouldApplyBackgroundTransform(bgAnimated = false, isPhotoMode = true))
    }

    @Test
    fun pureModeToggleCooldownPreventsRapidFlicker() {
        assertTrue(OledProtectionMath.canTogglePureMode(nowMs = 1000L, lastTransitionMs = 0L))
        assertFalse(OledProtectionMath.canTogglePureMode(nowMs = 1100L, lastTransitionMs = 1000L))
        assertFalse(OledProtectionMath.canTogglePureMode(nowMs = 1449L, lastTransitionMs = 1000L))
        assertTrue(OledProtectionMath.canTogglePureMode(nowMs = 1450L, lastTransitionMs = 1000L))
        assertTrue(OledProtectionMath.canTogglePureMode(nowMs = 2000L, lastTransitionMs = 1000L))
    }

    @Test
    fun manualPureModeIsBlockedWhenOledFeaturesDisabled() {
        assertFalse(
            OledProtectionMath.canEnterManualPureMode(
                oledFeaturesEnabled = false,
                homeVisible = true,
                alreadyPure = false,
                isAnimating = false,
                nowMs = 2000L,
                lastTransitionMs = 0L
            )
        )
        assertTrue(
            OledProtectionMath.canEnterManualPureMode(
                oledFeaturesEnabled = true,
                homeVisible = true,
                alreadyPure = false,
                isAnimating = false,
                nowMs = 2000L,
                lastTransitionMs = 0L
            )
        )
        assertFalse(
            OledProtectionMath.canEnterManualPureMode(
                oledFeaturesEnabled = true,
                homeVisible = false,
                alreadyPure = false,
                isAnimating = false,
                nowMs = 2000L,
                lastTransitionMs = 0L
            )
        )
        assertFalse(
            OledProtectionMath.canEnterManualPureMode(
                oledFeaturesEnabled = true,
                homeVisible = true,
                alreadyPure = true,
                isAnimating = false,
                nowMs = 2000L,
                lastTransitionMs = 0L
            )
        )
        assertFalse(
            OledProtectionMath.canEnterManualPureMode(
                oledFeaturesEnabled = true,
                homeVisible = true,
                alreadyPure = false,
                isAnimating = false,
                nowMs = 1200L,
                lastTransitionMs = 1000L
            )
        )
    }
}
