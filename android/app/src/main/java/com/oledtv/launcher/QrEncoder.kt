package com.oledtv.launcher

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Encodeur QR code 100 % local (port Kotlin de preview/qr.js).
 * Mode octet UTF-8, versions 1..40, correction L/M/Q/H, sélection automatique du meilleur masque.
 */
object QrEncoder {

    enum class EccLevel(val index: Int, val formatBits: Int) {
        L(0, 1),
        M(1, 0),
        Q(2, 3),
        H(3, 2)
    }

    data class QrCode(val version: Int, val size: Int, val modules: Array<BooleanArray>)

    private val ECC_PER_BLOCK = arrayOf(
        intArrayOf(-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
        intArrayOf(-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28),
        intArrayOf(-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
        intArrayOf(-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30)
    )

    private val NUM_BLOCKS = arrayOf(
        intArrayOf(-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25),
        intArrayOf(-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49),
        intArrayOf(-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68),
        intArrayOf(-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81)
    )

    private fun gfMul(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z
    }

    private fun rsDivisor(degree: Int): IntArray {
        val r = IntArray(degree)
        r[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in r.indices) {
                r[j] = gfMul(r[j], root)
                if (j + 1 < r.size) r[j] = r[j] xor r[j + 1]
            }
            root = gfMul(root, 0x02)
        }
        return r
    }

    private fun rsRemainder(data: IntArray, div: IntArray): IntArray {
        val r = IntArray(div.size)
        for (b in data) {
            val f = b xor r[0]
            System.arraycopy(r, 1, r, 0, r.size - 1)
            r[r.size - 1] = 0
            for (i in div.indices) {
                r[i] = r[i] xor gfMul(div[i], f)
            }
        }
        return r
    }

    private fun rawModules(ver: Int): Int {
        var result = (16 * ver + 128) * ver + 64
        if (ver >= 2) {
            val n = ver / 7 + 2
            result -= (25 * n - 10) * n - 55
            if (ver >= 7) result -= 36
        }
        return result
    }

    private fun dataCodewords(ver: Int, ecl: EccLevel): Int =
        rawModules(ver) / 8 - ECC_PER_BLOCK[ecl.index][ver] * NUM_BLOCKS[ecl.index][ver]

    fun encode(text: String, level: EccLevel = EccLevel.M): QrCode {
        val bytes = text.toByteArray(Charsets.UTF_8)
        var ver = 1
        var cap = 0
        var ccBits = 8
        while (ver <= 40) {
            ccBits = if (ver < 10) 8 else 16
            cap = dataCodewords(ver, level) * 8
            if (4 + ccBits + bytes.size * 8 <= cap) break
            ver++
        }
        require(ver <= 40) { "Texte trop long pour un QR code" }

        val bits = ArrayList<Int>(cap)
        fun put(value: Int, len: Int) {
            for (i in len - 1 downTo 0) bits.add((value ushr i) and 1)
        }
        put(4, 4) // mode octet
        put(bytes.size, ccBits)
        for (b in bytes) put(b.toInt() and 0xFF, 8)
        put(0, min(4, cap - bits.size))
        put(0, (8 - bits.size % 8) % 8)
        var pad = 0xEC
        while (bits.size < cap) {
            put(pad, 8)
            pad = pad xor (0xEC xor 0x11)
        }

        val data = IntArray(bits.size / 8)
        for (i in data.indices) {
            var v = 0
            for (k in 0 until 8) v = (v shl 1) or bits[i * 8 + k]
            data[i] = v
        }
        return build(ver, level, interleave(data, ver, level))
    }

    private fun interleave(data: IntArray, ver: Int, ecl: EccLevel): IntArray {
        val numBlocks = NUM_BLOCKS[ecl.index][ver]
        val eccLen = ECC_PER_BLOCK[ecl.index][ver]
        val raw = rawModules(ver) / 8
        val numShort = numBlocks - raw % numBlocks
        val shortLen = raw / numBlocks
        val div = rsDivisor(eccLen)
        val blocks = ArrayList<IntArray>(numBlocks)
        var k = 0
        for (i in 0 until numBlocks) {
            val len = shortLen - eccLen + if (i < numShort) 0 else 1
            val dat = data.copyOfRange(k, k + len)
            k += len
            val ecc = rsRemainder(dat, div)
            val blk = IntArray(shortLen + 1)
            System.arraycopy(dat, 0, blk, 0, dat.size)
            if (i < numShort) {
                blk[dat.size] = 0
                System.arraycopy(ecc, 0, blk, dat.size + 1, ecc.size)
            } else {
                System.arraycopy(ecc, 0, blk, dat.size, ecc.size)
            }
            blocks.add(blk)
        }
        val result = ArrayList<Int>(raw)
        val blockLen = shortLen + 1
        for (i in 0 until blockLen) {
            for (j in 0 until numBlocks) {
                if (i != shortLen - eccLen || j >= numShort) {
                    result.add(blocks[j][i])
                }
            }
        }
        return result.toIntArray()
    }

    private fun build(ver: Int, ecl: EccLevel, codewords: IntArray): QrCode {
        val size = ver * 4 + 17
        val m = Array(size) { BooleanArray(size) }
        val fn = Array(size) { BooleanArray(size) }
        fun setF(x: Int, y: Int, dark: Boolean) {
            m[y][x] = dark
            fn[y][x] = true
        }

        fun finder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val d = max(abs(dx), abs(dy))
                    val x = cx + dx
                    val y = cy + dy
                    if (x in 0 until size && y in 0 until size) setF(x, y, d != 2 && d != 4)
                }
            }
        }

        fun alignment(cx: Int, cy: Int) {
            for (dy in -2..2) {
                for (dx in -2..2) {
                    setF(cx + dx, cy + dy, max(abs(dx), abs(dy)) != 1)
                }
            }
        }

        fun alignPositions(): IntArray {
            if (ver == 1) return IntArray(0)
            val n = ver / 7 + 2
            val step = ((ver * 8 + n * 3 + 5) / (n * 4 - 4)) * 2
            val list = ArrayList<Int>(n)
            list.add(6)
            var pos = size - 7
            while (list.size < n) {
                list.add(1, pos)
                pos -= step
            }
            return list.toIntArray()
        }

        fun formatBits(mask: Int) {
            val data = (ecl.formatBits shl 3) or mask
            var rem = data
            for (i in 0 until 10) rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
            val b = ((data shl 10) or rem) xor 0x5412
            fun bit(i: Int) = ((b ushr i) and 1) != 0
            for (i in 0..5) setF(8, i, bit(i))
            setF(8, 7, bit(6))
            setF(8, 8, bit(7))
            setF(7, 8, bit(8))
            for (i in 9 until 15) setF(14 - i, 8, bit(i))
            for (i in 0 until 8) setF(size - 1 - i, 8, bit(i))
            for (i in 8 until 15) setF(8, size - 15 + i, bit(i))
            setF(8, size - 8, true)
        }

        fun versionBits() {
            if (ver < 7) return
            var rem = ver
            for (i in 0 until 12) rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
            val b = (ver shl 12) or rem
            for (i in 0 until 18) {
                val dark = ((b ushr i) and 1) != 0
                val a = size - 11 + i % 3
                val c = i / 3
                setF(a, c, dark)
                setF(c, a, dark)
            }
        }

        for (i in 0 until size) {
            setF(6, i, i % 2 == 0)
            setF(i, 6, i % 2 == 0)
        }
        finder(3, 3)
        finder(size - 4, 3)
        finder(3, size - 4)
        val ap = alignPositions()
        for (i in ap.indices) {
            for (j in ap.indices) {
                if ((i == 0 && j == 0) || (i == 0 && j == ap.lastIndex) || (i == ap.lastIndex && j == 0)) continue
                alignment(ap[i], ap[j])
            }
        }
        formatBits(0)
        versionBits()

        var bitIndex = 0
        val total = codewords.size * 8
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                for (t in 0..1) {
                    val x = right - t
                    val upward = ((right + 1) and 2) == 0
                    val yy = if (upward) size - 1 - vert else vert
                    if (!fn[yy][x] && bitIndex < total) {
                        m[yy][x] = ((codewords[bitIndex ushr 3] ushr (7 - (bitIndex and 7))) and 1) != 0
                        bitIndex++
                    }
                }
            }
            right -= 2
        }

        fun applyMask(mask: Int) {
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val inv = when (mask) {
                        0 -> (x + y) % 2 == 0
                        1 -> y % 2 == 0
                        2 -> x % 3 == 0
                        3 -> (x + y) % 3 == 0
                        4 -> (x / 3 + y / 2) % 2 == 0
                        5 -> (x * y) % 2 + (x * y) % 3 == 0
                        6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                        else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                    }
                    if (!fn[y][x] && inv) m[y][x] = !m[y][x]
                }
            }
        }

        fun addHistory(run: Int, h: IntArray) {
            var r = run
            if (h[0] == 0) r += size
            for (idx in h.size - 1 downTo 1) h[idx] = h[idx - 1]
            h[0] = r
        }

        fun countPatterns(h: IntArray): Int {
            val c = h[1]
            val core = c > 0 && h[2] == c && h[3] == c * 3 && h[4] == c && h[5] == c
            val a = if (core && h[0] >= c * 4 && h[6] >= c) 1 else 0
            val b = if (core && h[6] >= c * 4 && h[0] >= c) 1 else 0
            return a + b
        }

        fun terminate(color: Boolean, run: Int, h: IntArray): Int {
            var r = run
            if (color) {
                addHistory(r, h)
                r = 0
            }
            r += size
            addHistory(r, h)
            return countPatterns(h)
        }

        fun penalty(): Int {
            var score = 0
            for (pass in 0..1) {
                for (a in 0 until size) {
                    var color = false
                    var run = 0
                    val h = IntArray(7)
                    for (b in 0 until size) {
                        val cell = if (pass == 0) m[a][b] else m[b][a]
                        if (cell == color) {
                            run++
                            if (run == 5) score += 3 else if (run > 5) score++
                        } else {
                            addHistory(run, h)
                            if (!color) score += countPatterns(h) * 40
                            color = cell
                            run = 1
                        }
                    }
                    score += terminate(color, run, h) * 40
                }
            }
            for (y in 0 until size - 1) {
                for (x in 0 until size - 1) {
                    val c = m[y][x]
                    if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) score += 3
                }
            }
            var dark = 0
            for (y in 0 until size) for (x in 0 until size) if (m[y][x]) dark++
            val totalCells = size * size
            score += (ceil(abs(dark * 20 - totalCells * 10).toDouble() / totalCells).toInt() - 1) * 10
            return score
        }

        var best = 0
        var bestScore = Int.MAX_VALUE
        for (mask in 0 until 8) {
            applyMask(mask)
            formatBits(mask)
            val s = penalty()
            if (s < bestScore) {
                best = mask
                bestScore = s
            }
            applyMask(mask)
        }
        applyMask(best)
        formatBits(best)

        return QrCode(ver, size, m)
    }

    fun toBitmap(qr: QrCode, maxPx: Int): Bitmap {
        val border = 4
        val scale = max(1, maxPx / (qr.size + border * 2))
        val px = (qr.size + border * 2) * scale
        val pixels = IntArray(px * px) { Color.WHITE }
        for (y in 0 until qr.size) {
            for (x in 0 until qr.size) {
                if (!qr.modules[y][x]) continue
                val x0 = (x + border) * scale
                val y0 = (y + border) * scale
                for (dy in 0 until scale) {
                    val row = (y0 + dy) * px + x0
                    for (dx in 0 until scale) {
                        pixels[row + dx] = Color.BLACK
                    }
                }
            }
        }
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.RGB_565)
        bmp.setPixels(pixels, 0, px, 0, 0, px, px)
        return bmp
    }
}
