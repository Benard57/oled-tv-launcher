package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperReadabilityTest {

    @Test
    fun luminanceAndLightSurfaceDetectionWorkForDarkAndBrightWallpapers() {
        assertEquals(0f, WallpaperReadabilityMath.relativeLuminance(0, 0, 0), 0.001f)
        assertEquals(1f, WallpaperReadabilityMath.relativeLuminance(255, 255, 255), 0.001f)

        val whitePixels = IntArray(16) { 0xFFFFFFFF.toInt() }
        val lightGrayPixels = IntArray(16) { 0xFFD8DEE9.toInt() }
        val darkNightPixels = IntArray(16) { 0xFF0E172A.toInt() }

        assertTrue(WallpaperReadabilityMath.isLightSurface(WallpaperReadabilityMath.averageLuminance(whitePixels)))
        assertTrue(WallpaperReadabilityMath.isLightSurface(WallpaperReadabilityMath.averageLuminance(lightGrayPixels)))
        assertFalse(WallpaperReadabilityMath.isLightSurface(WallpaperReadabilityMath.averageLuminance(darkNightPixels)))
    }
}
