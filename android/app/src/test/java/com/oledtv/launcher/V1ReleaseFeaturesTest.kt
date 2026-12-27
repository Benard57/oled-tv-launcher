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
    fun `versionCode 51 with versionName 1_2_3 is treated as an OTA upgrade over 1_2_2`() {
        assertEquals(51, BuildConfig.VERSION_CODE)
        assertEquals("1.2.3", BuildConfig.VERSION_NAME)
        assertEquals("OLED TV LAUNCHER  ·  V1.2.3", WelcomeOverlayView.formatSubtitle())

        val json = """
            {
              "versionCode": 51,
              "versionName": "1.2.3",
              "changelog": "Version v1.2.3 : Animation fluide en place des interrupteurs Paramètres (glissement du pouce + fondu couleur en Liquid Glass, rafraîchissement instantané sans recréation en Minimaliste OLED) avec conservation du focus D-pad.",
              "apkUrl": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-tv-release.apk",
              "apks": {
                "tv": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-tv-release.apk",
                "oled": "https://github.com/Benard57/oled-tv-launcher/releases/latest/download/app-oled-release.apk"
              }
            }
        """.trimIndent()
        val release = OtaUpdateParser.parseReleaseInfo(json, "tv")
        assertNotNull(release)
        assertEquals(51, release!!.versionCode)
        assertEquals("1.2.3", release.versionName)
        assertTrue(OtaUpdateParser.isUpdateAvailable(currentVersionCode = 50, remote = release))
        assertFalse(OtaUpdateParser.isUpdateAvailable(currentVersionCode = 51, remote = release))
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
