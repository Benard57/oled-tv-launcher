package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrEncoderTest {

    @Test
    fun encodesImportUrlAcrossEccLevels() {
        val url = "http://192.168.1.42:8765/u/0123456789abcdef0123456789abcdef"
        for (level in QrEncoder.EccLevel.entries) {
            val qr = QrEncoder.encode(url, level)
            assertEquals(qr.version * 4 + 17, qr.size)
            assertEquals(qr.size, qr.modules.size)
            // Finder patterns (7x7 corners: outer ring and 3x3 center are dark)
            assertTrue(qr.modules[0][0])
            assertTrue(qr.modules[3][3])
            assertTrue(qr.modules[0][qr.size - 1])
            assertTrue(qr.modules[3][qr.size - 4])
            assertTrue(qr.modules[qr.size - 1][0])
            assertTrue(qr.modules[qr.size - 4][3])
        }
    }

    @Test
    fun encodesUtf8StringsCleanly() {
        val qr = QrEncoder.encode("Fond d’écran — été 2026 ✓", QrEncoder.EccLevel.M)
        assertTrue(qr.version >= 2)
        assertEquals(qr.version * 4 + 17, qr.size)
    }
}
