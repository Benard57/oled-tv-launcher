package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class SpotifyTest {

    @Test
    fun pkceChallengeMatchesRfc7636VectorAndVerifierConstraints() {
        // RFC 7636 Appendix B official test vector
        val rfcVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, SpotifyAuthMath.computeCodeChallenge(rfcVerifier))

        val generated = SpotifyAuthMath.generateCodeVerifier(SecureRandom(), 64)
        assertEquals(64, generated.length)
        assertTrue(generated.matches(Regex("^[A-Za-z0-9\\-._~]{43,128}$")))

        val challenge = SpotifyAuthMath.computeCodeChallenge(generated)
        assertFalse(challenge.contains('='))
        assertFalse(challenge.contains('+'))
        assertFalse(challenge.contains('/'))
        assertEquals(43, challenge.length)
    }

    @Test
    fun authorizeUrlAndCallbackUriAreWellFormed() {
        val cb = SpotifyAuthMath.buildCallbackUri("192.168.1.42", 8765)
        assertEquals("http://192.168.1.42:8765/spotify/callback", cb)

        val url = SpotifyAuthMath.buildAuthorizeUrl(
            clientId = "0123456789abcdef0123456789abcdef",
            redirectUri = cb,
            codeChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            state = "aabbccdd11223344aabbccdd11223344"
        )
        assertTrue(url.startsWith("https://accounts.spotify.com/authorize?"))
        assertTrue(url.contains("client_id=0123456789abcdef0123456789abcdef"))
        assertTrue(url.contains("response_type=code"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"))
        assertTrue(url.contains("state=aabbccdd11223344aabbccdd11223344"))
        assertTrue(url.contains("redirect_uri=http%3A%2F%2F192.168.1.42%3A8765%2Fspotify%2Fcallback"))
    }

    @Test
    fun clientIdValidationAndConstantTimeComparison() {
        assertTrue(SpotifyAuthMath.isValidClientId("0123456789abcdef0123456789abcdef"))
        assertFalse(SpotifyAuthMath.isValidClientId(""))
        assertFalse(SpotifyAuthMath.isValidClientId("short"))
        assertFalse(SpotifyAuthMath.isValidClientId("invalid_chars_!@#$%^&*()_12345"))

        val s1 = SpotifyAuthMath.generateState()
        val s2 = SpotifyAuthMath.generateState()
        assertEquals(32, s1.length)
        assertNotEquals(s1, s2)
        assertTrue(SpotifyAuthMath.constantTimeEquals(s1, s1))
        assertFalse(SpotifyAuthMath.constantTimeEquals(s1, s2))
        assertFalse(SpotifyAuthMath.constantTimeEquals(s1, null))
    }

    @Test
    fun effectiveClientIdPrefersCustomOverrideAndFallsBackToDefault() {
        val defaultId = "11111111111111111111111111111111"
        val customId = "22222222222222222222222222222222"

        assertEquals(defaultId, SpotifyAuthMath.resolveEffectiveClientId("", defaultId))
        assertEquals(defaultId, SpotifyAuthMath.resolveEffectiveClientId("   ", " $defaultId "))
        assertEquals(customId, SpotifyAuthMath.resolveEffectiveClientId(" $customId ", defaultId))
        assertEquals("", SpotifyAuthMath.resolveEffectiveClientId(null, null))
    }

    @Test
    fun audioSourceNormalizationAndConflictSuppression() {
        assertEquals(LauncherPrefs.AUDIO_SOURCE_LOCAL, SpotifyAuthMath.normalizeAudioSource(null))
        assertEquals(LauncherPrefs.AUDIO_SOURCE_LOCAL, SpotifyAuthMath.normalizeAudioSource(""))
        assertEquals(LauncherPrefs.AUDIO_SOURCE_LOCAL, SpotifyAuthMath.normalizeAudioSource("unknown"))
        assertEquals(LauncherPrefs.AUDIO_SOURCE_SPOTIFY, SpotifyAuthMath.normalizeAudioSource("SPOTIFY"))

        // Par défaut (LOCAL) et Spotify inactif : musiques locales autorisées
        assertFalse(SpotifyAuthMath.shouldSuppressLocalMusic(LauncherPrefs.AUDIO_SOURCE_LOCAL, spotifyIsPlaying = false))
        // Source Spotify sélectionnée : coupe les musiques locales même si Spotify ne joue pas encore
        assertTrue(SpotifyAuthMath.shouldSuppressLocalMusic(LauncherPrefs.AUDIO_SOURCE_SPOTIFY, spotifyIsPlaying = false))
        assertTrue(SpotifyAuthMath.shouldSuppressLocalMusic(LauncherPrefs.AUDIO_SOURCE_SPOTIFY, spotifyIsPlaying = true))
        // Source LOCAL mais lecture Spotify active détectée : coupe immédiatement les musiques locales
        assertTrue(SpotifyAuthMath.shouldSuppressLocalMusic(LauncherPrefs.AUDIO_SOURCE_LOCAL, spotifyIsPlaying = true))

        // Visibilité de la pilule Spotify : uniquement quand la source Spotify est active
        assertFalse(SpotifyAuthMath.shouldShowSpotifyMiniBar(LauncherPrefs.AUDIO_SOURCE_LOCAL))
        assertFalse(SpotifyAuthMath.shouldShowSpotifyMiniBar(""))
        assertTrue(SpotifyAuthMath.shouldShowSpotifyMiniBar(LauncherPrefs.AUDIO_SOURCE_SPOTIFY))
        assertTrue(SpotifyAuthMath.shouldShowSpotifyMiniBar("SPOTIFY"))
    }

    @Test
    fun tokenParsingAndRefreshMarginWorkProperly() {
        val now = 1_700_000_000_000L
        val initialJson = """
            {
              "access_token": "BQA_access_123",
              "token_type": "Bearer",
              "expires_in": 3600,
              "refresh_token": "AQA_refresh_456"
            }
        """.trimIndent()
        val parsed = SpotifyApiParser.parseTokenResponse(initialJson, nowMs = now)
        assertNotNull(parsed)
        assertEquals("BQA_access_123", parsed!!.accessToken)
        assertEquals("AQA_refresh_456", parsed.refreshToken)
        assertEquals(now + 3_600_000L, parsed.expiresAtMs)

        // Refresh response often omits refresh_token
        val refreshJson = """{"access_token": "BQA_new", "expires_in": 3600}"""
        val refreshed = SpotifyApiParser.parseTokenResponse(refreshJson, nowMs = now)
        assertNotNull(refreshed)
        assertEquals("BQA_new", refreshed!!.accessToken)
        assertNull(refreshed.refreshToken)

        // Expiry check with 120s margin
        assertFalse(SpotifyAuthMath.shouldRefreshToken(parsed.expiresAtMs, now + 3_000_000L))
        assertTrue(SpotifyAuthMath.shouldRefreshToken(parsed.expiresAtMs, now + 3_500_000L))
        assertTrue(SpotifyAuthMath.shouldRefreshToken(0L, now))
    }

    @Test
    fun playbackStateParsingHandlesTracksPodcastsAndIdle() {
        val playingJson = """
            {
              "is_playing": true,
              "device": { "id": "tv1", "name": "Salon OLED TV" },
              "item": {
                "name": "Instant Crush",
                "artists": [
                  { "name": "Daft Punk" },
                  { "name": "Julian Casablancas" }
                ],
                "album": { "name": "Random Access Memories" }
              }
            }
        """.trimIndent()
        val state = SpotifyApiParser.parsePlaybackState(playingJson)
        assertTrue(state.isPlaying)
        assertTrue(state.hasTrack)
        assertTrue(state.hasActiveDevice)
        assertEquals("Instant Crush", state.trackTitle)
        assertEquals("Daft Punk, Julian Casablancas", state.artistName)
        assertEquals("Random Access Memories", state.albumName)
        assertEquals("Salon OLED TV", state.deviceName)
        assertEquals("Daft Punk, Julian Casablancas", SpotifyApiParser.formatCompactSubtitle(state))

        val idle = SpotifyApiParser.parsePlaybackState("")
        assertFalse(idle.isPlaying)
        assertFalse(idle.hasTrack)
        assertEquals("Ouvrir Spotify", SpotifyApiParser.formatCompactSubtitle(idle))

        assertEquals(
            "Player command failed: No active device found",
            SpotifyApiParser.parseErrorMessage("""{"error":{"status":404,"message":"Player command failed: No active device found"}}""")
        )
    }

    @Test
    fun localServerRoutesParseSpotifyEndpointsAndEscapeHtml() {
        val tok = "0123456789abcdef0123456789abcdef"
        assertEquals(LocalServerRoutes.Action.SPOTIFY_START, LocalServerRoutes.parse("/u/$tok/spotify/start")?.action)
        assertEquals(LocalServerRoutes.Action.SPOTIFY_CONFIG, LocalServerRoutes.parse("/u/$tok/spotify/config")?.action)
        assertEquals(LocalServerRoutes.Action.SPOTIFY_DISCONNECT, LocalServerRoutes.parse("/u/$tok/spotify/disconnect")?.action)

        val callback = LocalServerRoutes.parse("/spotify/callback")
        assertNotNull(callback)
        assertEquals(LocalServerRoutes.Action.SPOTIFY_CALLBACK, callback!!.action)
        assertEquals("", callback.token)

        assertEquals("&lt;script&gt;&quot;&#39;&amp;", LocalServerRoutes.escapeHtml("<script>\"'&"))
    }

    @Test
    fun relayStateEncodingDecodingAndCsrfValidationWorkProperly() {
        val tvIp = "192.168.1.42"
        val tvPort = 8765
        val localCallback = SpotifyAuthMath.buildCallbackUri(tvIp, tvPort)
        val relayUrl = "https://spotify-relay.example.com/callback"
        val nonce = SpotifyAuthMath.generateState()

        // Sans relais configuré (ou URL non HTTPS) -> fallback sur l'IP locale + nonce brut
        assertEquals("", SpotifyAuthMath.resolveRelayCallbackUrl(""))
        assertEquals("", SpotifyAuthMath.resolveRelayCallbackUrl("http://insecure.example.com/callback"))
        assertEquals(localCallback, SpotifyAuthMath.resolveEffectiveRedirectUri(tvIp, tvPort, ""))
        assertEquals(nonce, SpotifyAuthMath.buildAuthorizeState(tvIp, tvPort, nonce, ""))

        // Avec relais HTTPS actif -> redirect_uri = relais, state = Base64URL({"tv":..., "nonce":...})
        assertEquals(relayUrl, SpotifyAuthMath.resolveRelayCallbackUrl("  $relayUrl  "))
        assertEquals(relayUrl, SpotifyAuthMath.resolveEffectiveRedirectUri(tvIp, tvPort, relayUrl))

        val encodedState = SpotifyAuthMath.buildAuthorizeState(tvIp, tvPort, nonce, relayUrl)
        assertNotEquals(nonce, encodedState)
        assertFalse(encodedState.contains('='))
        assertFalse(encodedState.contains('+'))
        assertFalse(encodedState.contains('/'))

        val decoded = SpotifyAuthMath.decodeRelayState(encodedState)
        assertNotNull(decoded)
        assertEquals(localCallback, decoded!!.tvCallbackUrl)
        assertEquals(nonce, decoded.nonce)

        // Décodage rejette les entrées malformées ou incomplètes
        assertNull(SpotifyAuthMath.decodeRelayState(null))
        assertNull(SpotifyAuthMath.decodeRelayState(""))
        assertNull(SpotifyAuthMath.decodeRelayState("%%%not-base64%%%"))
        assertNull(SpotifyAuthMath.decodeRelayState(SpotifyAuthMath.encodeRelayState("", nonce)))

        // Vérification anti-CSRF au retour sur /spotify/callback (le relais renvoie state=<nonce>)
        assertTrue(SpotifyAuthMath.verifyCallbackState(nonce, decoded.nonce))
        assertFalse(SpotifyAuthMath.verifyCallbackState(nonce, encodedState))
        assertFalse(SpotifyAuthMath.verifyCallbackState(nonce, "00000000000000000000000000000000"))
        assertFalse(SpotifyAuthMath.verifyCallbackState(nonce, null))
    }

    @Test
    fun mediaSessionSpotifyPicksTvPackageFirstAndParsesListenerSettings() {
        assertTrue(MediaSessionSpotifyMath.isSpotifyPackage("com.spotify.tv.android"))
        assertTrue(MediaSessionSpotifyMath.isSpotifyPackage("com.spotify.music"))
        assertFalse(MediaSessionSpotifyMath.isSpotifyPackage("com.google.android.youtube.tv"))
        assertFalse(MediaSessionSpotifyMath.isSpotifyPackage(null))

        // Préfère com.spotify.tv.android en lecture sur tout le reste
        val idx1 = MediaSessionSpotifyMath.pickBestSpotifySessionIndex(
            packages = listOf("com.spotify.music", "com.spotify.tv.android"),
            playingFlags = listOf(true, true)
        )
        assertEquals(1, idx1)

        // Préfère com.spotify.tv.android même en pause face à com.spotify.music
        val idx2 = MediaSessionSpotifyMath.pickBestSpotifySessionIndex(
            packages = listOf("com.youtube.tv", "com.spotify.music", "com.spotify.tv.android"),
            playingFlags = listOf(true, true, false)
        )
        assertEquals(2, idx2)

        // Aucune session Spotify -> -1
        assertEquals(
            -1,
            MediaSessionSpotifyMath.pickBestSpotifySessionIndex(
                packages = listOf("com.netflix.ninja", "com.google.android.youtube.tv"),
                playingFlags = listOf(true, false)
            )
        )

        // Détection enabled_notification_listeners (édition oled + édition tv + forme courte)
        val flatOled = "com.other.app/.Svc:com.oledtv.launcher/com.oledtv.launcher.MediaSessionListenerService"
        assertTrue(MediaSessionSpotifyMath.isListenerEnabledInFlatSetting(flatOled, "com.oledtv.launcher"))
        assertFalse(MediaSessionSpotifyMath.isListenerEnabledInFlatSetting(flatOled, "com.oledtv.launcher.tv"))

        val flatShort = "com.oledtv.launcher/.MediaSessionListenerService"
        assertTrue(MediaSessionSpotifyMath.isListenerEnabledInFlatSetting(flatShort, "com.oledtv.launcher"))

        val flatTv = "com.oledtv.launcher.tv/com.oledtv.launcher.MediaSessionListenerService"
        assertTrue(MediaSessionSpotifyMath.isListenerEnabledInFlatSetting(flatTv, "com.oledtv.launcher.tv"))
        assertFalse(MediaSessionSpotifyMath.isListenerEnabledInFlatSetting("", "com.oledtv.launcher"))
        assertFalse(MediaSessionSpotifyMath.isListenerEnabledInFlatSetting(null, "com.oledtv.launcher"))

        assertEquals(
            "adb shell cmd notification allow_listener com.oledtv.launcher/com.oledtv.launcher.MediaSessionListenerService",
            MediaSessionSpotifyMath.buildAdbEnableCommand("com.oledtv.launcher")
        )
    }

    @Test
    fun mediaSessionPlaybackStateAndMiniBarSubtitleWorkAcrossModes() {
        val active = MediaSessionSpotifyMath.buildPlaybackState(
            isPlaying = true,
            title = "Veridis Quo",
            artist = "Daft Punk",
            album = "Discovery",
            hasSession = true
        )
        assertTrue(active.isPlaying)
        assertTrue(active.hasActiveDevice)
        assertEquals("Veridis Quo", active.trackTitle)
        assertEquals("Daft Punk", active.artistName)

        assertEquals(
            SpotifyPlaybackState.IDLE,
            MediaSessionSpotifyMath.buildPlaybackState(true, "X", "Y", "Z", hasSession = false)
        )

        // Mode local MediaSession (par défaut)
        assertEquals(
            "Installer Spotify TV",
            MediaSessionSpotifyMath.resolveMiniBarSubtitle(
                state = SpotifyPlaybackState.IDLE,
                spotifyInstalled = false,
                listenerGranted = false,
                cloudOAuthMode = false,
                cloudConnected = false
            )
        )
        assertEquals(
            "Autoriser l’accès",
            MediaSessionSpotifyMath.resolveMiniBarSubtitle(
                state = SpotifyPlaybackState.IDLE,
                spotifyInstalled = true,
                listenerGranted = false,
                cloudOAuthMode = false,
                cloudConnected = false
            )
        )
        assertEquals(
            "Daft Punk",
            MediaSessionSpotifyMath.resolveMiniBarSubtitle(
                state = active,
                spotifyInstalled = true,
                listenerGranted = true,
                cloudOAuthMode = false,
                cloudConnected = false
            )
        )

        // Mode Cloud OAuth avancé
        assertEquals(
            "Connecter (QR)",
            MediaSessionSpotifyMath.resolveMiniBarSubtitle(
                state = SpotifyPlaybackState.IDLE,
                spotifyInstalled = false,
                listenerGranted = false,
                cloudOAuthMode = true,
                cloudConnected = false
            )
        )
    }
}
