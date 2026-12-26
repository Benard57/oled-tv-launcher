package com.oledtv.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Adaptation automatique en 4K (3840x2160) :
 *   - Lecture de l'orientation EXIF + recadrage centré 16:9
 *   - Si la source recadrée est < 3840x2160 : upscaling Lanczos3 séparable en streaming
 *     (< 2 Mo de RAM tampon) + unsharp mask 3x3 (force 0.35)
 */
object Upscaler4K {

    const val TARGET_W = 3840
    const val TARGET_H = 2160
    const val DEFAULT_SHARPEN = 0.35f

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

    /**
     * Implémentation pure JVM testable sur de petits tampons RGBA.
     */
    internal fun upscaleRgba(
        src: ByteArray,
        sw: Int,
        sh: Int,
        dw: Int,
        dh: Int,
        sharpen: Float = DEFAULT_SHARPEN
    ): ByteArray {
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
                    r += (src[si].toInt() and 0xFF) * wt
                    g += (src[si + 1].toInt() and 0xFF) * wt
                    b += (src[si + 2].toInt() and 0xFF) * wt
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
                        p + sharpen * (p - blur)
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
    private fun upscaleBitmapTo4K(src: Bitmap, sharpen: Float = DEFAULT_SHARPEN): Bitmap {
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
                        p + sharpen * (p - blur)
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
        customCrop: NormalizedCropRect? = null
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

        val cropped = if (sx == 0 && sy == 0 && cropW == origW && cropH == origH) {
            decoded
        } else {
            val c = Bitmap.createBitmap(decoded, sx, sy, cropW, cropH)
            decoded.recycle()
            c
        }

        val upscaled = cropW < TARGET_W
        val finalBmp = if (!upscaled) {
            if (cropW == TARGET_W && cropH == TARGET_H) {
                cropped
            } else {
                val down = Bitmap.createScaledBitmap(cropped, TARGET_W, TARGET_H, true)
                if (down !== cropped) cropped.recycle()
                down
            }
        } else {
            val up = upscaleBitmapTo4K(cropped, DEFAULT_SHARPEN)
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
