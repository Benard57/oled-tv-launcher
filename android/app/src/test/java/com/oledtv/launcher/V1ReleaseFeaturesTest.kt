package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar
import kotlin.random.Random

class V1ReleaseFeaturesTest {

    @Test
    fun `versionCode 52 with versionName 1_2_4 is treated as an OTA upgrade over 1_2_3`() {
        assertEquals(52, BuildConfig.VERSION_CODE)
        assertEquals("1.2.4", BuildConfig.VERSION_NAME)
        assertEquals("OLED TV LAUNCHER  ·  V1.2.4", WelcomeOverlayView.formatSubtitle())

        val json = """
            {
              "versionCode": 52,
              "versionName": "1.2.4",
              "changelog": "Version v1.2.4 : Réintégration et enrichissement des fonds d'écran Espace & OLED en WebP (Nuit étoilée, Voie lactée, Galaxie & Nébuleuse) avec décodage RGB_565 borné 1080p et libération RAM immédiate.",
              "apkUrl": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-tv-release.apk",
              "apks": {
                "tv": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-tv-release.apk",
                "oled": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-oled-release.apk"
              }
            }
        """.trimIndent()
        val release = OtaUpdateParser.parseReleaseInfo(json, "tv")
        assertNotNull(release)
        assertEquals(52, release!!.versionCode)
        assertEquals("1.2.4", release.versionName)
        assertTrue(OtaUpdateParser.isUpdateAvailable(currentVersionCode = 51, remote = release))
        assertFalse(OtaUpdateParser.isUpdateAvailable(currentVersionCode = 52, remote = release))
    }

    @Test
    fun `BuiltInWallpaperCatalog exposes space OLED wallpapers and round-trips through JSON backup`() {
        val optionsWithoutPhotos = BuiltInWallpaperCatalog.buildSelectorOptions("Noir OLED pur", photoCount = 0)
        assertEquals(
            listOf(
                LauncherPrefs.BG_AURORA to "Aurore boréale",
                LauncherPrefs.BG_BLACK to "Noir OLED pur",
                LauncherPrefs.BG_STARRY_NIGHT to "Nuit étoilée",
                LauncherPrefs.BG_STARS to "Voie lactée",
                LauncherPrefs.BG_GALAXY to "Galaxie & Nébuleuse"
            ),
            optionsWithoutPhotos
        )

        val optionsWithPhotos = BuiltInWallpaperCatalog.buildSelectorOptions("Noir OLED pur", photoCount = 3)
        assertEquals(6, optionsWithPhotos.size)
        assertEquals(LauncherPrefs.BG_PHOTO to "Diaporama (3)", optionsWithPhotos.last())

        val optionsSinglePhoto = BuiltInWallpaperCatalog.buildSelectorOptions("Noir OLED pur", photoCount = 1)
        assertEquals(LauncherPrefs.BG_PHOTO to "Photo importée", optionsSinglePhoto.last())

        // Classification des fonds statiques décodés en RGB_565
        assertTrue(BuiltInWallpaperCatalog.isStaticDrawableMode(LauncherPrefs.BG_STARRY_NIGHT))
        assertTrue(BuiltInWallpaperCatalog.isStaticDrawableMode(LauncherPrefs.BG_STARS))
        assertTrue(BuiltInWallpaperCatalog.isStaticDrawableMode(LauncherPrefs.BG_GALAXY))
        assertFalse(BuiltInWallpaperCatalog.isStaticDrawableMode(LauncherPrefs.BG_AURORA))
        assertFalse(BuiltInWallpaperCatalog.isStaticDrawableMode(LauncherPrefs.BG_BLACK))
        assertFalse(BuiltInWallpaperCatalog.isStaticDrawableMode(LauncherPrefs.BG_PHOTO))

        // Cycle avant / arrière avec wrap-around
        var mode = LauncherPrefs.BG_AURORA
        mode = BuiltInWallpaperCatalog.cycleBgMode(mode, delta = 1, photoCount = 0)
        assertEquals(LauncherPrefs.BG_BLACK, mode)
        mode = BuiltInWallpaperCatalog.cycleBgMode(mode, delta = 1, photoCount = 0)
        assertEquals(LauncherPrefs.BG_STARRY_NIGHT, mode)
        mode = BuiltInWallpaperCatalog.cycleBgMode(mode, delta = 1, photoCount = 0)
        assertEquals(LauncherPrefs.BG_STARS, mode)
        mode = BuiltInWallpaperCatalog.cycleBgMode(mode, delta = 1, photoCount = 0)
        assertEquals(LauncherPrefs.BG_GALAXY, mode)
        mode = BuiltInWallpaperCatalog.cycleBgMode(mode, delta = 1, photoCount = 0)
        assertEquals(LauncherPrefs.BG_AURORA, mode)
        mode = BuiltInWallpaperCatalog.cycleBgMode(mode, delta = -1, photoCount = 0)
        assertEquals(LauncherPrefs.BG_GALAXY, mode)

        // Round-trip JSON pour chaque nouveau fond spatial
        for (spaceMode in listOf(
            LauncherPrefs.BG_STARRY_NIGHT,
            LauncherPrefs.BG_STARS,
            LauncherPrefs.BG_GALAXY
        )) {
            val json = ConfigBackupSerializer.toJson(
                LauncherConfigSnapshot(bgMode = spaceMode),
                appVersion = "1.2.4",
                exportedAtMs = 1798420000000L
            )
            val parsed = ConfigBackupSerializer.fromJson(json).getOrThrow()
            assertEquals(spaceMode, parsed.bgMode)
        }

        // Valeur inconnue -> fallback sûr sur BG_AURORA
        assertEquals(LauncherPrefs.BG_AURORA, BuiltInWallpaperCatalog.normalizeBgMode("unknown_bg"))
        val fallbackParsed = ConfigBackupSerializer.fromJson("""{"bgMode":"unknown_bg"}""").getOrThrow()
        assertEquals(LauncherPrefs.BG_AURORA, fallbackParsed.bgMode)
    }

    @Test
    fun `defaults enable winter snow mode and local ambient music without overwriting manual user prefs`() {
        // Nouvelles valeurs par défaut (aucune clé enregistrée)
        assertEquals(LauncherPrefs.EFFECT_MODE_WINTER, LauncherPrefsDefaults.SEASONAL_EFFECT_MODE)
        assertTrue(LauncherPrefsDefaults.SEASONAL_EFFECTS_ENABLED)
        assertTrue(LauncherPrefsDefaults.AMBIENT_MUSIC_ENABLED)
        assertEquals(LauncherPrefs.AUDIO_SOURCE_LOCAL, LauncherPrefsDefaults.AUDIO_SOURCE)

        assertEquals(LauncherPrefs.EFFECT_MODE_WINTER, LauncherPrefsDefaults.resolveSeasonalEffectMode(null))
        assertTrue(LauncherPrefsDefaults.resolveSeasonalEffectsEnabled(null))
        assertTrue(LauncherPrefsDefaults.resolveAmbientMusicEnabled(null))
        assertEquals(LauncherPrefs.AUDIO_SOURCE_LOCAL, LauncherPrefsDefaults.resolveAudioSource(null))

        // En mode hiver par défaut, les flocons et les pistes locales sont actifs même en plein été sans Spotify
        val julyDate = GregorianCalendar(2026, Calendar.JULY, 15)
        assertEquals(
            "season:winter",
            SeasonalCatalog.resolveActiveEffectKey(
                effectMode = LauncherPrefsDefaults.SEASONAL_EFFECT_MODE,
                performanceMode = false,
                calendar = julyDate
            )
        )
        assertEquals(
            Season.WINTER,
            AmbientMusicMath.resolveActiveMusicSeason(LauncherPrefsDefaults.SEASONAL_EFFECT_MODE, Season.SUMMER)
        )
        assertFalse(
            SpotifyAuthMath.shouldSuppressLocalMusic(
                audioSource = LauncherPrefsDefaults.AUDIO_SOURCE,
                spotifyIsPlaying = false
            )
        )
        assertTrue(AmbientMusicController.builtInTracksForSeason(Season.WINTER).isNotEmpty())

        // Préférences existantes modifiées manuellement : jamais écrasées
        assertEquals(LauncherPrefs.EFFECT_MODE_OFF, LauncherPrefsDefaults.resolveSeasonalEffectMode(LauncherPrefs.EFFECT_MODE_OFF))
        assertEquals(LauncherPrefs.EFFECT_MODE_AUTO, LauncherPrefsDefaults.resolveSeasonalEffectMode(LauncherPrefs.EFFECT_MODE_AUTO))
        assertEquals(LauncherPrefs.EFFECT_MODE_SUMMER, LauncherPrefsDefaults.resolveSeasonalEffectMode(LauncherPrefs.EFFECT_MODE_SUMMER))
        assertFalse(LauncherPrefsDefaults.resolveSeasonalEffectsEnabled(false))
        assertFalse(LauncherPrefsDefaults.resolveAmbientMusicEnabled(false))
        assertEquals(LauncherPrefs.AUDIO_SOURCE_SPOTIFY, LauncherPrefsDefaults.resolveAudioSource(LauncherPrefs.AUDIO_SOURCE_SPOTIFY))

        // Snapshot de sauvegarde par défaut aligné
        val snap = LauncherConfigSnapshot()
        assertEquals(LauncherPrefs.EFFECT_MODE_WINTER, snap.seasonalEffectMode)
        assertTrue(snap.seasonalEffectsEnabled)
        assertTrue(snap.ambientMusicEnabled)
        assertEquals(LauncherPrefs.AUDIO_SOURCE_LOCAL, snap.audioSource)
    }

    @Test
    fun `WelcomePhraseRotator contains exact 20 phrases and rotates without immediate repetition`() {
        val expected = listOf(
            "Votre Smart TV, repensée pour la fluidité.",
            "Allumé. Prêt. Fluide.",
            "Le luxe d'une interface légère.",
            "Votre télé, enfin réactive.",
            "Simple, rapide, sans effort.",
            "Tout est à sa place.",
            "Une navigation pensée pour aller droit au but.",
            "Votre salon, en plus fluide.",
            "L'interface qu'il manquait à votre télé.",
            "Zéro latence. Zéro distraction.",
            "Conçu pour démarrer au quart de tour.",
            "Clair, net, instantané.",
            "Vos applis préférées, en un instant.",
            "Moins de menus, plus d'action.",
            "Une expérience TV enfin moderne.",
            "Fluide dès la première seconde.",
            "L'essentiel de votre télé, bien rangé.",
            "Pensé pour être rapide, fait pour durer.",
            "Bon visionnage.",
            "Prêt quand vous l'êtes."
        )

        assertEquals(20, WelcomePhraseRotator.PHRASES.size)
        assertEquals(expected, WelcomePhraseRotator.PHRASES.map { it.fullText })

        // Aucune répétition immédiate quel que soit l'index précédent
        val rng = Random(20261226)
        for (startIdx in 0 until 20) {
            repeat(25) {
                val next = WelcomePhraseRotator.nextIndex(startIdx, rng)
                assertTrue("Index $next hors bornes", next in 0 until 20)
                assertNotEquals("Répétition immédiate sur $startIdx", startIdx, next)
            }
        }

        // Sur une longue séquence simulée : aucune répétition consécutive et les 20 phrases sont toutes atteintes
        var last = -1
        val seen = HashSet<Int>()
        repeat(400) {
            val (idx, phrase) = WelcomePhraseRotator.nextPhrase(last, rng)
            assertTrue(idx in 0 until 20)
            if (last != -1) {
                assertNotEquals(last, idx)
            }
            assertEquals(expected[idx], phrase.fullText)
            seen.add(idx)
            last = idx
        }
        assertEquals(20, seen.size)
    }
}
