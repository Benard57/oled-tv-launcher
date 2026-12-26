package com.oledtv.launcher

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files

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
        // Lancement manuel (sans CATEGORY_HOME) même juste après boot : ne déclenche pas
        assertFalse(
            DemoVideoPolicy.shouldTriggerFirstBootDemo(
                pendingFirstBootDemo = true,
                firstLaunchDemoDone = false,
                elapsedRealtimeMs = 15_000L,
                isHomeLaunch = false
            )
        )
    }

    @Test
    fun `pendingFirstBootDemo stays armed after ADB install or update until real cold Home boot`() {
        // Installation fraîche (-1 -> 39) et mise à jour (38 -> 39) arment pendingFirstBootDemo = true
        assertTrue(DemoVideoPolicy.resolvePendingAfterVersionCheck(-1, 39, currentPending = false))
        assertTrue(DemoVideoPolicy.resolvePendingAfterVersionCheck(38, 39, currentPending = false))
        // Même version : conserve l'état existant
        assertTrue(DemoVideoPolicy.resolvePendingAfterVersionCheck(39, 39, currentPending = true))
        assertFalse(DemoVideoPolicy.resolvePendingAfterVersionCheck(39, 39, currentPending = false))

        // Après install ADB (uptime >= 2 min) : ne déclenche pas, le flag reste true
        var pending = DemoVideoPolicy.resolvePendingAfterVersionCheck(38, 39, currentPending = false)
        assertFalse(
            DemoVideoPolicy.shouldTriggerFirstBootDemo(
                pendingFirstBootDemo = pending,
                firstLaunchDemoDone = false,
                elapsedRealtimeMs = 120_000L,
                isHomeLaunch = true
            )
        )
        assertTrue(pending)

        // Premier vrai redémarrage à froid en écran d'accueil (uptime < 2 min) : déclenche puis passe à false
        assertTrue(
            DemoVideoPolicy.shouldTriggerFirstBootDemo(
                pendingFirstBootDemo = pending,
                firstLaunchDemoDone = false,
                elapsedRealtimeMs = 18_500L,
                isHomeLaunch = true
            )
        )
        pending = false
        assertFalse(
            DemoVideoPolicy.shouldTriggerFirstBootDemo(
                pendingFirstBootDemo = pending,
                firstLaunchDemoDone = true,
                elapsedRealtimeMs = 18_500L,
                isHomeLaunch = true
            )
        )
    }

    @Test
    fun `resolveKeyAction blocks remote keys on first boot and allows immediate skip on manual replay`() {
        val blockedKeys = listOf(
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_HOME
        )

        // Premier boot (isFirstBoot = true) : toutes les touches de navigation/retour/home sont bloquées
        for (key in blockedKeys) {
            assertEquals(
                "Expected key $key to be blocked on first boot DOWN",
                DemoKeyAction.CONSUME_BLOCKED,
                DemoVideoPolicy.resolveKeyAction(demoPlaying = true, isFirstBoot = true, keyCode = key, isActionDown = true)
            )
            assertEquals(
                "Expected key $key to be blocked on first boot UP",
                DemoKeyAction.CONSUME_BLOCKED,
                DemoVideoPolicy.resolveKeyAction(demoPlaying = true, isFirstBoot = true, keyCode = key, isActionDown = false)
            )
        }

        // Volume TV reste autorisé même pendant le premier boot
        for (volKey in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)) {
            assertEquals(
                DemoKeyAction.PASS_THROUGH,
                DemoVideoPolicy.resolveKeyAction(demoPlaying = true, isFirstBoot = true, keyCode = volKey, isActionDown = true)
            )
            assertEquals(
                DemoKeyAction.PASS_THROUGH,
                DemoVideoPolicy.resolveKeyAction(demoPlaying = true, isFirstBoot = false, keyCode = volKey, isActionDown = true)
            )
        }

        // Replay manuel (isFirstBoot = false) : quitte immédiatement sur ACTION_DOWN
        for (key in blockedKeys) {
            assertEquals(
                "Expected key $key to skip on manual replay DOWN",
                DemoKeyAction.SKIP_DEMO,
                DemoVideoPolicy.resolveKeyAction(demoPlaying = true, isFirstBoot = false, keyCode = key, isActionDown = true)
            )
            assertEquals(
                DemoKeyAction.CONSUME_BLOCKED,
                DemoVideoPolicy.resolveKeyAction(demoPlaying = true, isFirstBoot = false, keyCode = key, isActionDown = false)
            )
        }

        // Hors lecture démo : tout passe
        assertEquals(
            DemoKeyAction.PASS_THROUGH,
            DemoVideoPolicy.resolveKeyAction(demoPlaying = false, isFirstBoot = true, keyCode = KeyEvent.KEYCODE_BACK, isActionDown = true)
        )

        // Timings de fondu au noir en fin de vidéo
        assertEquals(250L, DemoVideoPolicy.END_BLACK_HOLD_MS)
        assertEquals(700L, DemoVideoPolicy.END_FADE_OUT_MS)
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
            "SSL: handshake failed",
            DemoVideoUrlResolver.formatShortError(javax.net.ssl.SSLHandshakeException("handshake failed"))
        )
        assertEquals(
            "RuntimeException: setVideoScalingMode failed",
            DemoVideoUrlResolver.formatShortError(RuntimeException("setVideoScalingMode failed"))
        )
        assertEquals(
            "RuntimeException",
            DemoVideoUrlResolver.formatShortError(RuntimeException())
        )
        assertEquals(
            "IllegalStateException: 1234567890123456789012345678901234567890",
            DemoVideoUrlResolver.formatShortError(IllegalStateException("1234567890123456789012345678901234567890EXTRA"))
        )
        assertEquals(
            "MP 1 / -1004",
            DemoVideoUrlResolver.formatMediaPlayerError(1, -1004)
        )
    }

    @Test
    fun `downloadToFile follows 302 and 301 redirects, checks headers, writes file and cleans tmp`() {
        val payload = ByteArray(4096) { (it % 251).toByte() }
        var capturedUserAgent: String? = null
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                    val requestLine = reader.readLine().orEmpty()
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        if (idx > 0) {
                            headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                        }
                    }
                    val out = s.getOutputStream()
                    when {
                        requestLine.startsWith("GET /latest ") -> {
                            out.write(
                                (
                                    "HTTP/1.1 302 Found\r\n" +
                                        "Location: /tag/demo.mp4\r\n" +
                                        "Content-Length: 0\r\n" +
                                        "Connection: close\r\n\r\n"
                                    ).toByteArray()
                            )
                        }
                        requestLine.startsWith("GET /tag/demo.mp4 ") -> {
                            out.write(
                                (
                                    "HTTP/1.1 301 Moved Permanently\r\n" +
                                        "Location: /cdn/demo.mp4\r\n" +
                                        "Content-Length: 0\r\n" +
                                        "Connection: close\r\n\r\n"
                                    ).toByteArray()
                            )
                        }
                        requestLine.startsWith("GET /cdn/demo.mp4 ") -> {
                            capturedUserAgent = headers["user-agent"]
                            out.write(
                                (
                                    "HTTP/1.1 200 OK\r\n" +
                                        "Content-Type: video/mp4\r\n" +
                                        "Content-Length: ${payload.size}\r\n" +
                                        "Connection: close\r\n\r\n"
                                    ).toByteArray()
                            )
                            out.write(payload)
                        }
                    }
                    out.flush()
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val tempDir = Files.createTempDirectory("demo_dl_test").toFile()
        val destFile = File(tempDir, DemoVideoUrlResolver.CACHE_FILE_NAME)
        val tmpFile = File(tempDir, "${DemoVideoUrlResolver.CACHE_FILE_NAME}.tmp")
        val logs = mutableListOf<String>()
        try {
            val baseUrl = "http://127.0.0.1:${server.localPort}/latest"
            val result = DemoVideoUrlResolver.downloadToFile(
                initialUrl = baseUrl,
                destFile = destFile,
                onLog = { logs.add(it) },
                urlValidator = { it.startsWith("http://127.0.0.1:") }
            )
            assertEquals(200, result.httpCode)
            assertEquals(2, result.redirectCount)
            assertEquals("video/mp4", result.contentType)
            assertEquals(payload.size.toLong(), result.contentLength)
            assertEquals(payload.size.toLong(), result.bytesDownloaded)
            assertTrue(destFile.exists())
            assertEquals(payload.size.toLong(), destFile.length())
            assertFalse(tmpFile.exists())
            assertTrue(capturedUserAgent?.startsWith("OLED-TV-Launcher/") == true)
            assertEquals(3, logs.size)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000L)
            destFile.delete()
            tmpFile.delete()
            tempDir.delete()
        }
    }

    @Test
    fun `downloadToFile throws DemoHttpException on 403 and leaves no cache files`() {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            val sock = runCatching { server.accept() }.getOrNull() ?: return@Thread
            sock.use { s ->
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val out = s.getOutputStream()
                out.write(
                    (
                        "HTTP/1.1 403 Forbidden\r\n" +
                            "Content-Length: 0\r\n" +
                            "Connection: close\r\n\r\n"
                        ).toByteArray()
                )
                out.flush()
            }
        }.apply {
            isDaemon = true
            start()
        }

        val tempDir = Files.createTempDirectory("demo_dl_403").toFile()
        val destFile = File(tempDir, DemoVideoUrlResolver.CACHE_FILE_NAME)
        val tmpFile = File(tempDir, "${DemoVideoUrlResolver.CACHE_FILE_NAME}.tmp")
        try {
            DemoVideoUrlResolver.downloadToFile(
                initialUrl = "http://127.0.0.1:${server.localPort}/forbidden",
                destFile = destFile,
                urlValidator = { it.startsWith("http://127.0.0.1:") }
            )
            fail("Expected DemoHttpException")
        } catch (e: DemoHttpException) {
            assertEquals("HTTP 403", DemoVideoUrlResolver.formatShortError(e))
            assertFalse(destFile.exists())
            assertFalse(tmpFile.exists())
        } finally {
            runCatching { server.close() }
            serverThread.join(1000L)
            destFile.delete()
            tmpFile.delete()
            tempDir.delete()
        }
    }

    @Test
    fun `DemoPlayerSequencer enforces setDataSource before setDisplay and guards release`() {
        val calls = mutableListOf<String>()
        var surfaceValid = true
        val fakePlayer = object : DemoPlayerHandle {
            override fun setAudioAttributes() { calls.add("setAudioAttributes") }
            override fun setDataSourceFromFile(file: File) { calls.add("setDataSource") }
            override fun setDisplayIfValid(): Boolean {
                calls.add("setDisplay:$surfaceValid")
                return surfaceValid
            }
            override fun prepareAsync() { calls.add("prepareAsync") }
            override fun setVideoScalingModeSafe() { calls.add("setVideoScalingMode") }
            override fun start() { calls.add("start") }
            override fun release() { calls.add("release") }
        }

        val dummyFile = File("demo_tv.mp4")
        var active = true
        assertTrue(DemoPlayerSequencer.prepare(fakePlayer, dummyFile) { active })
        assertTrue(DemoPlayerSequencer.handlePrepared(fakePlayer) { active })
        assertEquals(
            listOf(
                "setAudioAttributes",
                "setDataSource",
                "setDisplay:true",
                "prepareAsync",
                "setVideoScalingMode",
                "start"
            ),
            calls
        )

        // Si release() survient avant onPrepared, start() ne doit jamais être appelé
        calls.clear()
        active = false
        assertFalse(DemoPlayerSequencer.handlePrepared(fakePlayer) { active })
        assertEquals(listOf("release"), calls)

        // Si la surface devient invalide, release() est appelé et prepareAsync() est sauté
        calls.clear()
        active = true
        surfaceValid = false
        assertFalse(DemoPlayerSequencer.prepare(fakePlayer, dummyFile) { active })
        assertEquals(
            listOf("setAudioAttributes", "setDataSource", "setDisplay:false", "release"),
            calls
        )
    }
}
