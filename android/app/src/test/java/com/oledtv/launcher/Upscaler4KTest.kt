package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Upscaler4KTest {

    @Test
    fun flatColorRemainsExactAfterLanczosAndSharpen() {
        val sw = 32
        val sh = 18
        val dw = 192
        val dh = 108
        val src = ByteArray(sw * sh * 4) { idx ->
            if (idx % 4 == 3) 0xFF.toByte() else 128.toByte()
        }

        val out = Upscaler4K.upscaleRgba(src, sw, sh, dw, dh, Upscaler4K.DEFAULT_SHARPEN)
        assertEquals(dw * dh * 4, out.size)

        var maxErr = 0
        for (i in out.indices step 4) {
            val r = out[i].toInt() and 0xFF
            val g = out[i + 1].toInt() and 0xFF
            val b = out[i + 2].toInt() and 0xFF
            val a = out[i + 3].toInt() and 0xFF
            maxErr = maxOf(maxErr, abs(r - 128), abs(g - 128), abs(b - 128))
            assertEquals(255, a)
        }
        assertTrue("Expected flat color error <= 1, got $maxErr", maxErr <= 1)
    }

    @Test
    fun gradientIsPreservedAcrossUpscale() {
        val sw = 64
        val sh = 36
        val dw = 320
        val dh = 180
        val src = ByteArray(sw * sh * 4)
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                val i = (y * sw + x) * 4
                src[i] = ((x * 255) / (sw - 1)).toByte()
                src[i + 1] = ((y * 255) / (sh - 1)).toByte()
                src[i + 2] = 64.toByte()
                src[i + 3] = 0xFF.toByte()
            }
        }

        val out = Upscaler4K.upscaleRgba(src, sw, sh, dw, dh, Upscaler4K.DEFAULT_SHARPEN)
        val midIdx = ((dh / 2) * dw + (dw / 2)) * 4
        val rMid = out[midIdx].toInt() and 0xFF
        val gMid = out[midIdx + 1].toInt() and 0xFF
        val bMid = out[midIdx + 2].toInt() and 0xFF
        assertTrue("Center red expected ~127, got $rMid", rMid in 115..140)
        assertTrue("Center green expected ~127, got $gMid", gMid in 115..140)
        assertEquals(64, bMid)
    }

    @Test
    fun computeCropRectCentersByDefaultAndRespectsCustom16x9Selection() {
        // Photo portrait 3000x4000 sans cropRect -> recadrage centré 16:9 (3000x1688)
        val defaultPortrait = Upscaler4K.computeCropRect(3000, 4000, null)
        assertEquals(0, defaultPortrait.x)
        assertEquals(3000, defaultPortrait.width)
        assertEquals(1688, defaultPortrait.height)
        assertEquals(1156, defaultPortrait.y)

        // Photo portrait 3000x4000 avec zone choisie tout en haut (y = 0.0, h = 0.422)
        val topCrop = Upscaler4K.computeCropRect(
            origW = 3000,
            origH = 4000,
            customCrop = Upscaler4K.NormalizedCropRect(x = 0f, y = 0f, w = 1f, h = 1688f / 4000f)
        )
        assertEquals(0, topCrop.x)
        assertEquals(0, topCrop.y)
        assertEquals(3000, topCrop.width)
        assertEquals(1688, topCrop.height)

        // Photo portrait 3000x4000 avec zone choisie en bas et zoom 2x (w = 0.5)
        val zoomedBottom = Upscaler4K.computeCropRect(
            origW = 3000,
            origH = 4000,
            customCrop = Upscaler4K.NormalizedCropRect(x = 0.25f, y = 0.70f, w = 0.5f, h = 0.211f)
        )
        assertEquals(1500, zoomedBottom.width)
        assertEquals(844, zoomedBottom.height)
        assertTrue(zoomedBottom.y > 2500)
        assertTrue(zoomedBottom.x + zoomedBottom.width <= 3000)
        assertTrue(zoomedBottom.y + zoomedBottom.height <= 4000)

        // Parsing de l'en-tête HTTP X-Crop-Rect
        val parsed = LocalServerRoutes.parseCropRect("0.10,0.20,0.80,0.45")
        assertTrue(parsed != null)
        assertEquals(0.10f, parsed!!.x, 0.0001f)
        assertEquals(0.20f, parsed.y, 0.0001f)
        assertEquals(0.80f, parsed.w, 0.0001f)
        assertEquals(0.45f, parsed.h, 0.0001f)
        assertEquals(null, LocalServerRoutes.parseCropRect("invalid"))
        assertEquals(null, LocalServerRoutes.parseCropRect("-0.1,0,1,1"))
        assertEquals(null, LocalServerRoutes.parseCropRect("0,0,0,0"))
    }
}
