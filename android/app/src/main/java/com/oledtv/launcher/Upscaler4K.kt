package com.oledtv.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Adaptation automatique en 4K (3840x2160) :
 *   - Lecture de l'orientation EXIF + recadrage 16:9 (centré ou personnalisé)
 *   - Passe de débruitage streaming faible RAM (< 500 Ko tampon) avant upscaling :
 *       1. Lissage chrominance (Cb/Cr en YCbCr) contre le bruit coloré
 *       2. Filtre bilatéral préservant les contours sur la luminance (Y)
 *   - Si la source recadrée est < 3840x2160 : upscaling Lanczos3 séparable en streaming
 *     (< 2 Mo de RAM tampon) + unsharp mask 3x3 avec seuil anti-bruit (coring)
 */
object Upscaler4K {

    const val TARGET_W = 3840
    const val TARGET_H = 2160
    const val DEFAULT_SHARPEN = 0.35f

    enum class DenoiseLevel(
        val key: String,
        val label: String,
        val chromaRadius: Int,
        val lumaRadius: Int,
        val lumaSigmaRange: Float,
        val lumaStrength: Float,
        val coringThreshold: Float
    ) {
        OFF("off", "Désactivé", 0, 0, 1f, 0f, 0f),
        LIGHT("light", "Léger", 1, 1, 14f, 0.72f, 3.0f),
        MEDIUM("medium", "Moyen", 2, 1, 22f, 0.90f, 5.0f),
        STRONG("strong", "Fort", 2, 2, 32f, 1.0f, 7.5f);

        companion object {
            val DEFAULT: DenoiseLevel = MEDIUM
            val ALL: List<DenoiseLevel> = entries

            fun fromKey(raw: String?): DenoiseLevel {
                val clean = raw?.trim()?.lowercase().orEmpty()
                return entries.firstOrNull { it.key == clean } ?: DEFAULT
            }

            fun parseKeyOrNull(raw: String?): DenoiseLevel? {
                val clean = raw?.trim()?.lowercase().orEmpty()
                return entries.firstOrNull { it.key == clean }
            }

            fun cycle(currentKey: String?, delta: Int): DenoiseLevel {
                val cur = fromKey(currentKey)
                val idx = entries.indexOf(cur).coerceAtLeast(0)
                val next = ((idx + delta) % entries.size + entries.size) % entries.size
                return entries[next]
            }
        }
    }

    data class NormalizedCropRect(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float
    )

    data class PixelCropRect(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    data class UpscaleResult(
        val origW: Int,
        val origH: Int,
        val cropW: Int,
        val cropH: Int,
        val upscaled: Boolean,
        val durationMs: Long
    )

    /**
     * Calcule la zone source 16:9 en pixels à partir d'un cadrage normalisé optionnel (0..1)
     * envoyé par le portail téléphone, ou d'un recadrage centré 16:9 par défaut.
     */
    fun computeCropRect(
        origW: Int,
        origH: Int,
        customCrop: NormalizedCropRect? = null
    ): PixelCropRect {
        require(origW > 0 && origH > 0) { "Dimensions invalides" }

        if (customCrop != null &&
            customCrop.x.isFinite() && customCrop.y.isFinite() &&
            customCrop.w.isFinite() && customCrop.h.isFinite() &&
            customCrop.w > 0.01f && customCrop.h > 0.01f
        ) {
            val nx = customCrop.x.coerceIn(0f, 1f)
            val ny = customCrop.y.coerceIn(0f, 1f)
            val nw = customCrop.w.coerceIn(0.01f, 1f - nx)
            val nh = customCrop.h.coerceIn(0.01f, 1f - ny)

            var rawW = (nw * origW).roundToInt().coerceIn(1, origW)
            var rawH = (nh * origH).roundToInt().coerceIn(1, origH)
            val centerX = (nx + nw * 0.5f) * origW
            val centerY = (ny + nh * 0.5f) * origH

            // Verrouille strictement au ratio 16:9 autour du centre choisi par l'utilisateur
            var cropW = rawW
            var cropH = (cropW * 9.0 / 16.0).roundToInt().coerceAtLeast(1)
            if (cropH > rawH) {
                cropH = rawH
                cropW = (cropH * 16.0 / 9.0).roundToInt().coerceAtLeast(1)
            }
            if (cropW > origW) {
                cropW = origW
                cropH = (cropW * 9.0 / 16.0).roundToInt().coerceIn(1, origH)
            }
            if (cropH > origH) {
                cropH = origH
                cropW = (cropH * 16.0 / 9.0).roundToInt().coerceIn(1, origW)
            }

            val sx = (centerX - cropW * 0.5f).roundToInt().coerceIn(0, (origW - cropW).coerceAtLeast(0))
            val sy = (centerY - cropH * 0.5f).roundToInt().coerceIn(0, (origH - cropH).coerceAtLeast(0))
            return PixelCropRect(sx, sy, cropW, cropH)
        }

        var cropW = origW
        var cropH = (origW * 9.0 / 16.0).roundToInt()
        if (cropH > origH) {
            cropH = origH
            cropW = (origH * 16.0 / 9.0).roundToInt()
        }
        cropW = cropW.coerceAtLeast(1)
        cropH = cropH.coerceAtLeast(1)
        val sx = ((origW - cropW) / 2).coerceAtLeast(0)
        val sy = ((origH - cropH) / 2).coerceAtLeast(0)
        return PixelCropRect(sx, sy, cropW, cropH)
    }

    internal class Kernel(val taps: Int, val idx: IntArray, val weights: FloatArray)

    private fun lanczos3(x: Double): Double {
        if (x == 0.0) return 1.0
        if (x <= -3.0 || x >= 3.0) return 0.0
        val px = PI * x
        return 3.0 * sin(px) * sin(px / 3.0) / (px * px)
    }

    internal fun buildKernel(srcLen: Int, dstLen: Int): Kernel {
        val scale = srcLen.toDouble() / dstLen.toDouble()
        val fs = max(1.0, scale)
        val support = 3.0 * fs
        val taps = ceil(support * 2.0).toInt() + 1
        val idx = IntArray(dstLen * taps)
        val w = FloatArray(dstLen * taps)
        for (i in 0 until dstLen) {
            val center = (i + 0.5) * scale - 0.5
            val start = floor(center - support).toInt() + 1
            var sum = 0.0
            for (t in 0 until taps) {
                val s = start + t
                val wt = lanczos3((s - center) / fs)
                idx[i * taps + t] = s.coerceIn(0, srcLen - 1)
                w[i * taps + t] = wt.toFloat()
                sum += wt
            }
            val inv = (1.0 / sum).toFloat()
            for (t in 0 until taps) {
                w[i * taps + t] *= inv
            }
        }
        return Kernel(taps, idx, w)
    }

    internal fun applyCoring(detail: Float, threshold: Float): Float {
        if (threshold <= 0f) return detail
        val mag = abs(detail)
        if (mag <= threshold) return 0f
        return if (detail > 0f) detail - threshold else detail + threshold
    }

    private fun buildRangeLut(sigmaRange: Float): FloatArray {
        val lut = FloatArray(256)
        val denom = 2.0 * sigmaRange.toDouble() * sigmaRange.toDouble()
        for (d in 0..255) {
            lut[d] = exp(-(d * d).toDouble() / denom).toFloat()
        }
        return lut
    }

    private fun buildSpatialWeights(radius: Int): FloatArray {
        val size = 2 * radius + 1
        val sigma = max(0.85, radius * 0.85)
        val denom = 2.0 * sigma * sigma
        val weights = FloatArray(size * size)
        var idx = 0
        for (dy in -radius..radius) {
            for (dx in -radius..radius) {
                weights[idx++] = exp(-((dx * dx + dy * dy).toDouble()) / denom).toFloat()
            }
        }
        return weights
    }

    private fun smoothChromaHorizontal(src: FloatArray, dst: FloatArray, width: Int, radius: Int) {
        if (radius <= 0) {
            System.arraycopy(src, 0, dst, 0, width)
            return
        }
        val span = (2 * radius + 1).toFloat()
        var sum = 0f
        for (dx in -radius..radius) {
            sum += src[dx.coerceIn(0, width - 1)]
        }
        dst[0] = sum / span
        for (x in 1 until width) {
            val outIdx = (x - radius - 1).coerceIn(0, width - 1)
            val inIdx = (x + radius).coerceIn(0, width - 1)
            sum += src[inIdx] - src[outIdx]
            dst[x] = sum / span
        }
    }

    /**
     * Débruitage pur JVM (testable hors Android) sur tampon RGBA :
     *   1. Lissage chrominance (Cb/Cr) séparable en YCbCr
     *   2. Filtre bilatéral préservant les contours sur la luminance Y
     */
    internal fun denoiseRgba(
        src: ByteArray,
        width: Int,
        height: Int,
        level: DenoiseLevel
    ): ByteArray {
        if (level == DenoiseLevel.OFF || width <= 1 || height <= 1) {
            return src.copyOf()
        }
        val rc = level.chromaRadius
        val rl = level.lumaRadius
        val maxR = max(rc, rl)
        val ringLen = 2 * maxR + 1
        val yRing = Array(ringLen) { FloatArray(width) }
        val cbHRing = Array(ringLen) { FloatArray(width) }
        val crHRing = Array(ringLen) { FloatArray(width) }
        val cbTmp = FloatArray(width)
        val crTmp = FloatArray(width)

        val rangeLut = buildRangeLut(level.lumaSigmaRange)
        val spatialW = buildSpatialWeights(rl)
        val lumaMix = level.lumaStrength
        val invLumaMix = 1f - lumaMix
        val chromaSpan = (2 * rc + 1).toFloat()

        fun loadRow(sy: Int) {
            val clampedY = sy.coerceIn(0, height - 1)
            val slot = ((sy % ringLen) + ringLen) % ringLen
            val yDst = yRing[slot]
            val rowOff = clampedY * width * 4
            for (x in 0 until width) {
                val i = rowOff + x * 4
                val r = (src[i].toInt() and 0xFF).toFloat()
                val g = (src[i + 1].toInt() and 0xFF).toFloat()
                val b = (src[i + 2].toInt() and 0xFF).toFloat()
                yDst[x] = 0.299f * r + 0.587f * g + 0.114f * b
                cbTmp[x] = -0.168736f * r - 0.331264f * g + 0.5f * b
                crTmp[x] = 0.5f * r - 0.418688f * g - 0.081312f * b
            }
            smoothChromaHorizontal(cbTmp, cbHRing[slot], width, rc)
            smoothChromaHorizontal(crTmp, crHRing[slot], width, rc)
        }

        for (sy in -maxR..maxR) {
            loadRow(sy)
        }

        val out = ByteArray(width * height * 4)
        for (y in 0 until height) {
            val centerSlot = ((y % ringLen) + ringLen) % ringLen
            val yCenterRow = yRing[centerSlot]
            val outRowOff = y * width * 4

            for (x in 0 until width) {
                val yc = yCenterRow[x]
                var ySum = 0f
                var wSum = 0f
                var sIdx = 0
                for (dy in -rl..rl) {
                    val row = yRing[(((y + dy) % ringLen) + ringLen) % ringLen]
                    for (dx in -rl..rl) {
                        val yn = row[(x + dx).coerceIn(0, width - 1)]
                        val diff = abs(yn - yc).roundToInt().coerceIn(0, 255)
                        val w = spatialW[sIdx++] * rangeLut[diff]
                        ySum += yn * w
                        wSum += w
                    }
                }
                val yFiltered = if (wSum > 0f) ySum / wSum else yc
                val yFinal = yc * invLumaMix + yFiltered * lumaMix

                var cbSum = 0f
                var crSum = 0f
                for (dy in -rc..rc) {
                    val slot = (((y + dy) % ringLen) + ringLen) % ringLen
                    cbSum += cbHRing[slot][x]
                    crSum += crHRing[slot][x]
                }
                val cbFinal = cbSum / chromaSpan
                val crFinal = crSum / chromaSpan

                val r = (yFinal + 1.402f * crFinal).roundToInt().coerceIn(0, 255)
                val g = (yFinal - 0.344136f * cbFinal - 0.714136f * crFinal).roundToInt().coerceIn(0, 255)
                val b = (yFinal + 1.772f * cbFinal).roundToInt().coerceIn(0, 255)

                val o = outRowOff + x * 4
                out[o] = r.toByte()
                out[o + 1] = g.toByte()
                out[o + 2] = b.toByte()
                out[o + 3] = src[o + 3]
            }

            if (y + 1 < height) {
                loadRow(y + maxR + 1)
            }
        }
        return out
    }

    /**
     * Débruitage streaming sur Bitmap ARGB_8888 (tampon mémoire < 500 Ko même en 4K).
     */
    private fun denoiseBitmap(src: Bitmap, level: DenoiseLevel): Bitmap {
        if (level == DenoiseLevel.OFF || src.width <= 1 || src.height <= 1) return src
        val width = src.width
        val height = src.height
        val rc = level.chromaRadius
        val rl = level.lumaRadius
        val maxR = max(rc, rl)
        val ringLen = 2 * maxR + 1
        val yRing = Array(ringLen) { FloatArray(width) }
        val cbHRing = Array(ringLen) { FloatArray(width) }
        val crHRing = Array(ringLen) { FloatArray(width) }
        val cbTmp = FloatArray(width)
        val crTmp = FloatArray(width)
        val pxRow = IntArray(width)

        val rangeLut = buildRangeLut(level.lumaSigmaRange)
        val spatialW = buildSpatialWeights(rl)
        val lumaMix = level.lumaStrength
        val invLumaMix = 1f - lumaMix
        val chromaSpan = (2 * rc + 1).toFloat()

        val target = if (src.isMutable && src.config == Bitmap.Config.ARGB_8888) {
            src
        } else {
            val copy = src.copy(Bitmap.Config.ARGB_8888, true)
            src.recycle()
            copy
        }
        val outRingLen = maxR + 1
        val outRing = Array(outRingLen) { IntArray(width) }

        fun loadRow(sy: Int) {
            val clampedY = sy.coerceIn(0, height - 1)
            val slot = ((sy % ringLen) + ringLen) % ringLen
            val yDst = yRing[slot]
            target.getPixels(pxRow, 0, width, 0, clampedY, width, 1)
            for (x in 0 until width) {
                val px = pxRow[x]
                val r = ((px ushr 16) and 0xFF).toFloat()
                val g = ((px ushr 8) and 0xFF).toFloat()
                val b = (px and 0xFF).toFloat()
                yDst[x] = 0.299f * r + 0.587f * g + 0.114f * b
                cbTmp[x] = -0.168736f * r - 0.331264f * g + 0.5f * b
                crTmp[x] = 0.5f * r - 0.418688f * g - 0.081312f * b
            }
            smoothChromaHorizontal(cbTmp, cbHRing[slot], width, rc)
            smoothChromaHorizontal(crTmp, crHRing[slot], width, rc)
        }

        for (sy in -maxR..maxR) {
            loadRow(sy)
        }

        for (y in 0 until height) {
            val centerSlot = ((y % ringLen) + ringLen) % ringLen
            val yCenterRow = yRing[centerSlot]
            val outRow = outRing[y % outRingLen]

            for (x in 0 until width) {
                val yc = yCenterRow[x]
                var ySum = 0f
                var wSum = 0f
                var sIdx = 0
                for (dy in -rl..rl) {
                    val row = yRing[(((y + dy) % ringLen) + ringLen) % ringLen]
                    for (dx in -rl..rl) {
                        val yn = row[(x + dx).coerceIn(0, width - 1)]
                        val diff = abs(yn - yc).roundToInt().coerceIn(0, 255)
                        val w = spatialW[sIdx++] * rangeLut[diff]
                        ySum += yn * w
                        wSum += w
                    }
                }
                val yFiltered = if (wSum > 0f) ySum / wSum else yc
                val yFinal = yc * invLumaMix + yFiltered * lumaMix

                var cbSum = 0f
                var crSum = 0f
                for (dy in -rc..rc) {
                    val slot = (((y + dy) % ringLen) + ringLen) % ringLen
                    cbSum += cbHRing[slot][x]
                    crSum += crHRing[slot][x]
                }
                val cbFinal = cbSum / chromaSpan
                val crFinal = crSum / chromaSpan

                val r = (yFinal + 1.402f * crFinal).roundToInt().coerceIn(0, 255)
                val g = (yFinal - 0.344136f * cbFinal - 0.714136f * crFinal).roundToInt().coerceIn(0, 255)
                val b = (yFinal + 1.772f * cbFinal).roundToInt().coerceIn(0, 255)
                outRow[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }

            val flushY = y - maxR
            if (flushY >= 0) {
                target.setPixels(outRing[flushY % outRingLen], 0, width, 0, flushY, width, 1)
            }
            if (y + 1 < height) {
                loadRow(y + maxR + 1)
            }
        }
        val firstRemaining = (height - maxR).coerceAtLeast(0)
        for (flushY in firstRemaining until height) {
            target.setPixels(outRing[flushY % outRingLen], 0, width, 0, flushY, width, 1)
        }
        return target
    }

    /**
     * Implémentation pure JVM testable sur de petits tampons RGBA.
     */
    internal fun upscaleRgba(
        src: ByteArray,
        sw: Int,
        sh: Int,
        dw: Int,
        dh: Int,
        sharpen: Float = DEFAULT_SHARPEN,
        denoiseLevel: DenoiseLevel = DenoiseLevel.OFF
    ): ByteArray {
        val cleanSrc = if (denoiseLevel == DenoiseLevel.OFF) src else denoiseRgba(src, sw, sh, denoiseLevel)
        val coring = denoiseLevel.coringThreshold
        val kx = buildKernel(sw, dw)
        val ky = buildKernel(sh, dh)
        val tmp = FloatArray(dw * sh * 3)

        for (y in 0 until sh) {
            val rowOffset = y * sw * 4
            for (x in 0 until dw) {
                var r = 0f
                var g = 0f
                var b = 0f
                val base = x * kx.taps
                for (t in 0 until kx.taps) {
                    val si = rowOffset + kx.idx[base + t] * 4
                    val wt = kx.weights[base + t]
                    r += (cleanSrc[si].toInt() and 0xFF) * wt
                    g += (cleanSrc[si + 1].toInt() and 0xFF) * wt
                    b += (cleanSrc[si + 2].toInt() and 0xFF) * wt
                }
                val o = (y * dw + x) * 3
                tmp[o] = r
                tmp[o + 1] = g
                tmp[o + 2] = b
            }
        }

        val resized = FloatArray(dw * dh * 3)
        for (y in 0 until dh) {
            val base = y * ky.taps
            val outRow = y * dw * 3
            for (t in 0 until ky.taps) {
                val wt = ky.weights[base + t]
                if (wt == 0f) continue
                val srcRow = ky.idx[base + t] * dw * 3
                for (i in 0 until dw * 3) {
                    resized[outRow + i] += tmp[srcRow + i] * wt
                }
            }
        }

        val out = ByteArray(dw * dh * 4)
        for (y in 0 until dh) {
            val up = (if (y > 0) y - 1 else 0) * dw * 3
            val mid = y * dw * 3
            val dn = (if (y < dh - 1) y + 1 else y) * dw * 3
            for (x in 0 until dw) {
                val l = (if (x > 0) x - 1 else 0) * 3
                val c = x * 3
                val rt = (if (x < dw - 1) x + 1 else x) * 3
                val outIdx = (y * dw + x) * 4
                for (k in 0..2) {
                    val p = resized[mid + c + k]
                    val v = if (sharpen > 0f) {
                        val blur = (resized[up + l + k] + 2f * resized[up + c + k] + resized[up + rt + k] +
                            2f * resized[mid + l + k] + 4f * p + 2f * resized[mid + rt + k] +
                            resized[dn + l + k] + 2f * resized[dn + c + k] + resized[dn + rt + k]) / 16f
                        p + sharpen * applyCoring(p - blur, coring)
                    } else {
                        p
                    }
                    out[outIdx + k] = v.roundToInt().coerceIn(0, 255).toByte()
                }
                out[outIdx + 3] = 0xFF.toByte()
            }
        }
        return out
    }

    /**
     * Upscaling streaming en ARGB_8888 ligne par ligne : évite les allocations géantes sur TV.
     */
    private fun upscaleBitmapTo4K(
        src: Bitmap,
        sharpen: Float = DEFAULT_SHARPEN,
        coringThreshold: Float = 0f
    ): Bitmap {
        val sw = src.width
        val sh = src.height
        val dw = TARGET_W
        val dh = TARGET_H

        val kx = buildKernel(sw, dw)
        val ky = buildKernel(sh, dh)

        val srcRowPx = IntArray(sw)
        val horizCache = HashMap<Int, FloatArray>(16)

        fun getHorizRow(sy: Int): FloatArray {
            horizCache[sy]?.let { return it }
            src.getPixels(srcRowPx, 0, sw, 0, sy, sw, 1)
            val row = FloatArray(dw * 3)
            for (x in 0 until dw) {
                var r = 0f
                var g = 0f
                var b = 0f
                val base = x * kx.taps
                for (t in 0 until kx.taps) {
                    val px = srcRowPx[kx.idx[base + t]]
                    val wt = kx.weights[base + t]
                    r += ((px ushr 16) and 0xFF) * wt
                    g += ((px ushr 8) and 0xFF) * wt
                    b += (px and 0xFF) * wt
                }
                val o = x * 3
                row[o] = r
                row[o + 1] = g
                row[o + 2] = b
            }
            horizCache[sy] = row
            return row
        }

        fun computeVertRow(dy: Int, out: FloatArray) {
            out.fill(0f)
            val base = dy * ky.taps
            var minSy = sh
            for (t in 0 until ky.taps) {
                val sy = ky.idx[base + t]
                if (sy < minSy) minSy = sy
                val wt = ky.weights[base + t]
                if (wt == 0f) continue
                val hRow = getHorizRow(sy)
                for (i in out.indices) {
                    out[i] += hRow[i] * wt
                }
            }
            val it = horizCache.keys.iterator()
            while (it.hasNext()) {
                if (it.next() < minSy - 1) it.remove()
            }
        }

        val dest = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888)
        var rowUp = FloatArray(dw * 3)
        var rowMid = FloatArray(dw * 3)
        var rowDn = FloatArray(dw * 3)
        val outPixels = IntArray(dw)

        computeVertRow(0, rowMid)
        System.arraycopy(rowMid, 0, rowUp, 0, rowMid.size)
        if (dh > 1) computeVertRow(1, rowDn) else System.arraycopy(rowMid, 0, rowDn, 0, rowMid.size)

        for (y in 0 until dh) {
            for (x in 0 until dw) {
                val l = (if (x > 0) x - 1 else 0) * 3
                val c = x * 3
                val rt = (if (x < dw - 1) x + 1 else x) * 3

                fun sharp(ch: Int): Int {
                    val p = rowMid[c + ch]
                    val v = if (sharpen > 0f) {
                        val blur = (rowUp[l + ch] + 2f * rowUp[c + ch] + rowUp[rt + ch] +
                            2f * rowMid[l + ch] + 4f * p + 2f * rowMid[rt + ch] +
                            rowDn[l + ch] + 2f * rowDn[c + ch] + rowDn[rt + ch]) / 16f
                        p + sharpen * applyCoring(p - blur, coringThreshold)
                    } else {
                        p
                    }
                    return v.roundToInt().coerceIn(0, 255)
                }

                outPixels[x] = (0xFF shl 24) or (sharp(0) shl 16) or (sharp(1) shl 8) or sharp(2)
            }
            dest.setPixels(outPixels, 0, dw, 0, y, dw, 1)

            if (y + 1 < dh) {
                val oldUp = rowUp
                rowUp = rowMid
                rowMid = rowDn
                rowDn = oldUp
                if (y + 2 < dh) {
                    computeVertRow(y + 2, rowDn)
                } else {
                    System.arraycopy(rowMid, 0, rowDn, 0, rowMid.size)
                }
            }
        }
        return dest
    }

    fun processTo4K(
        sourceFile: File,
        destFile: File,
        customCrop: NormalizedCropRect? = null,
        denoiseLevel: DenoiseLevel = DenoiseLevel.DEFAULT
    ): UpscaleResult {
        val t0 = System.currentTimeMillis()

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Format d'image illisible" }

        var sample = 1
        while (bounds.outWidth / sample > 7680 || bounds.outHeight / sample > 4320) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var decoded = BitmapFactory.decodeFile(sourceFile.absolutePath, decodeOpts)
            ?: error("Impossible de décoder l'image")

        val oriented = applyExifOrientation(decoded, sourceFile)
        if (oriented !== decoded) {
            decoded.recycle()
            decoded = oriented
        }

        val origW = decoded.width
        val origH = decoded.height

        val rect = computeCropRect(origW, origH, customCrop)
        val sx = rect.x
        val sy = rect.y
        val cropW = rect.width
        val cropH = rect.height

        var cropped = if (sx == 0 && sy == 0 && cropW == origW && cropH == origH) {
            decoded
        } else {
            val c = Bitmap.createBitmap(decoded, sx, sy, cropW, cropH)
            decoded.recycle()
            c
        }

        // Si source recadrée > 4K, réduire d'abord en 4K avant le débruitage pour contenir RAM & CPU
        if (cropW > TARGET_W || cropH > TARGET_H) {
            val down = Bitmap.createScaledBitmap(cropped, TARGET_W, TARGET_H, true)
            if (down !== cropped) cropped.recycle()
            cropped = down
        }

        // Passe de débruitage YCbCr + bilatéral avant upscaling et sharpening
        if (denoiseLevel != DenoiseLevel.OFF) {
            cropped = denoiseBitmap(cropped, denoiseLevel)
        }

        val upscaled = cropW < TARGET_W
        val finalBmp = if (!upscaled) {
            if (cropped.width == TARGET_W && cropped.height == TARGET_H) {
                cropped
            } else {
                val down = Bitmap.createScaledBitmap(cropped, TARGET_W, TARGET_H, true)
                if (down !== cropped) cropped.recycle()
                down
            }
        } else {
            val up = upscaleBitmapTo4K(cropped, DEFAULT_SHARPEN, denoiseLevel.coringThreshold)
            cropped.recycle()
            up
        }

        val tmpOut = File(destFile.parentFile, destFile.name + ".tmp")
        FileOutputStream(tmpOut).use { out ->
            check(finalBmp.compress(Bitmap.CompressFormat.JPEG, 92, out)) { "Échec encodage JPEG" }
        }
        finalBmp.recycle()
        if (destFile.exists()) destFile.delete()
        check(tmpOut.renameTo(destFile)) { "Échec sauvegarde fond d'écran" }

        return UpscaleResult(
            origW = origW,
            origH = origH,
            cropW = cropW,
            cropH = cropH,
            upscaled = upscaled,
            durationMs = System.currentTimeMillis() - t0
        )
    }

    private fun applyExifOrientation(bmp: Bitmap, file: File): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f)
                m.postScale(-1f, 1f)
            }
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }
}
