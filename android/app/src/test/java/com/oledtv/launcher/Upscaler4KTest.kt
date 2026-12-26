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

    @Test
    fun denoiseReducesFlatAreaVarianceAndChromaNoiseWhilePreservingSharpEdges() {
        val w = 48
        val h = 48
        val rng = kotlin.random.Random(12345)

        // 1. Zone plate grise (128) avec bruit de luminance et bruit coloré (chrominance)
        val noisy = ByteArray(w * h * 4)
        for (i in 0 until w * h) {
            val lumaNoise = rng.nextInt(-14, 15)
            val chromaR = rng.nextInt(-16, 17)
            val chromaB = rng.nextInt(-16, 17)
            val r = (128 + lumaNoise + chromaR).coerceIn(0, 255)
            val g = (128 + lumaNoise - (chromaR + chromaB) / 4).coerceIn(0, 255)
            val b = (128 + lumaNoise + chromaB).coerceIn(0, 255)
            noisy[i * 4] = r.toByte()
            noisy[i * 4 + 1] = g.toByte()
            noisy[i * 4 + 2] = b.toByte()
            noisy[i * 4 + 3] = 0xFF.toByte()
        }

        fun lumaAndChromaVariance(buf: ByteArray, width: Int, height: Int): Pair<Double, Double> {
            val ys = ArrayList<Double>()
            val cbs = ArrayList<Double>()
            for (y in 4 until height - 4) {
                for (x in 4 until width - 4) {
                    val idx = (y * width + x) * 4
                    val r = (buf[idx].toInt() and 0xFF).toDouble()
                    val g = (buf[idx + 1].toInt() and 0xFF).toDouble()
                    val b = (buf[idx + 2].toInt() and 0xFF).toDouble()
                    ys.add(0.299 * r + 0.587 * g + 0.114 * b)
                    cbs.add(-0.168736 * r - 0.331264 * g + 0.5 * b)
                }
            }
            val meanY = ys.average()
            val meanCb = cbs.average()
            val varY = ys.sumOf { (it - meanY) * (it - meanY) } / ys.size
            val varCb = cbs.sumOf { (it - meanCb) * (it - meanCb) } / cbs.size
            return varY to varCb
        }

        val (rawVarY, rawVarCb) = lumaAndChromaVariance(noisy, w, h)
        val denoisedMed = Upscaler4K.denoiseRgba(noisy, w, h, Upscaler4K.DenoiseLevel.MEDIUM)
        val (medVarY, medVarCb) = lumaAndChromaVariance(denoisedMed, w, h)

        assertTrue("Expected luma variance drop: raw=$rawVarY med=$medVarY", medVarY < rawVarY * 0.45)
        assertTrue("Expected chroma variance drop: raw=$rawVarCb med=$medVarCb", medVarCb < rawVarCb * 0.25)

        // Vérifie aussi la chaîne complète upscaleRgba avec débruitage + coring vs OFF
        val upscaledOff = Upscaler4K.upscaleRgba(noisy, w, h, w * 2, h * 2, Upscaler4K.DEFAULT_SHARPEN, Upscaler4K.DenoiseLevel.OFF)
        val upscaledMed = Upscaler4K.upscaleRgba(noisy, w, h, w * 2, h * 2, Upscaler4K.DEFAULT_SHARPEN, Upscaler4K.DenoiseLevel.MEDIUM)
        val (upOffVarY, _) = lumaAndChromaVariance(upscaledOff, w * 2, h * 2)
        val (upMedVarY, _) = lumaAndChromaVariance(upscaledMed, w * 2, h * 2)
        assertTrue("Expected upscaled flat variance lower with denoise+coring: off=$upOffVarY med=$upMedVarY", upMedVarY < upOffVarY * 0.45)

        // 2. Contour net noir (0) / blanc (255) : doit rester net sans baver
        val edge = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = if (x < w / 2) 0 else 255
                val idx = (y * w + x) * 4
                edge[idx] = v.toByte()
                edge[idx + 1] = v.toByte()
                edge[idx + 2] = v.toByte()
                edge[idx + 3] = 0xFF.toByte()
            }
        }
        for (lvl in listOf(Upscaler4K.DenoiseLevel.LIGHT, Upscaler4K.DenoiseLevel.MEDIUM, Upscaler4K.DenoiseLevel.STRONG)) {
            val out = Upscaler4K.denoiseRgba(edge, w, h, lvl)
            val midY = h / 2
            val leftIdx = (midY * w + (w / 2 - 1)) * 4
            val rightIdx = (midY * w + (w / 2)) * 4
            val leftLuma = out[leftIdx].toInt() and 0xFF
            val rightLuma = out[rightIdx].toInt() and 0xFF
            assertTrue("Left of sharp edge should stay dark for $lvl (got $leftLuma)", leftLuma <= 8)
            assertTrue("Right of sharp edge should stay bright for $lvl (got $rightLuma)", rightLuma >= 247)
        }

        // 3. Coring : coupe le petit grain, laisse passer les forts contours
        assertEquals(0f, Upscaler4K.applyCoring(2.5f, 5.0f), 0.0001f)
        assertEquals(0f, Upscaler4K.applyCoring(-4.9f, 5.0f), 0.0001f)
        assertEquals(15f, Upscaler4K.applyCoring(20f, 5.0f), 0.0001f)
        assertEquals(-15f, Upscaler4K.applyCoring(-20f, 5.0f), 0.0001f)
    }

    @Test
    fun slideshowOrderMathSupportsSequentialAndCycleShuffleWithoutImmediateRepeat() {
        // Séquentiel exact
        assertEquals(listOf(0, 1, 2, 3, 4), SlideshowOrderMath.buildCycleOrder(5, shuffle = false))
        assertEquals(listOf(0), SlideshowOrderMath.buildCycleOrder(1, shuffle = true))
        assertEquals(emptyList<Int>(), SlideshowOrderMath.buildCycleOrder(0, shuffle = true))

        // Aléatoire par cycles : toutes les photos passent 1 fois par cycle, zéro répétition immédiate à la frontière
        val rng = kotlin.random.Random(20261227)
        var prevLast: Int? = null
        var sawNonSequential = false
        val seq5 = listOf(0, 1, 2, 3, 4)
        repeat(40) {
            val cycle = SlideshowOrderMath.buildCycleOrder(5, shuffle = true, previousLastIndex = prevLast, rng = rng)
            assertEquals(5, cycle.size)
            assertEquals(seq5, cycle.sorted())
            if (prevLast != null) {
                assertTrue("Immediate repeat across cycle boundary: $prevLast -> ${cycle.first()}", cycle.first() != prevLast)
            }
            if (cycle != seq5) sawNonSequential = true
            prevLast = cycle.last()
        }
        assertTrue("Expected shuffled order to differ from sequential", sawNonSequential)

        // Cas limite 2 photos : ne répète jamais immédiatement
        var prev2: Int? = 1
        repeat(20) {
            val cycle = SlideshowOrderMath.buildCycleOrder(2, shuffle = true, previousLastIndex = prev2, rng = rng)
            assertEquals(listOf(0, 1), cycle.sorted())
            assertTrue(cycle.first() != prev2)
            prev2 = cycle.last()
        }
    }
}
