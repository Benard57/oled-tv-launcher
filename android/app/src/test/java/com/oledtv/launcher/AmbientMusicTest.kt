package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AmbientMusicTest {

    @Test
    fun volumeStepsSnapAndNavigateCleanly() {
        assertEquals(
            listOf(0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100),
            AmbientMusicMath.VOLUME_STEPS.toList()
        )
        assertEquals(0, AmbientMusicMath.nearestStep(-10))
        assertEquals(0, AmbientMusicMath.nearestStep(0))
        assertEquals(10, AmbientMusicMath.nearestStep(14))
        assertEquals(20, AmbientMusicMath.nearestStep(18))
        assertEquals(30, AmbientMusicMath.nearestStep(30))
        assertEquals(80, AmbientMusicMath.nearestStep(80))
        assertEquals(100, AmbientMusicMath.nearestStep(120))

        assertEquals(0, AmbientMusicMath.stepVolume(0, -1, wrap = false))
        assertEquals(10, AmbientMusicMath.stepVolume(0, 1, wrap = false))
        assertEquals(20, AmbientMusicMath.stepVolume(10, 1, wrap = false))
        assertEquals(30, AmbientMusicMath.stepVolume(20, 1, wrap = false))
        assertEquals(100, AmbientMusicMath.stepVolume(90, 1, wrap = false))
        assertEquals(100, AmbientMusicMath.stepVolume(100, 1, wrap = false))
        assertEquals(90, AmbientMusicMath.stepVolume(100, -1, wrap = false))

        assertEquals(0, AmbientMusicMath.stepVolume(100, 1, wrap = true))
        assertEquals(100, AmbientMusicMath.stepVolume(0, -1, wrap = true))
    }

    @Test
    fun perceptualGainCurveIsMonotonicAndSoft() {
        val g0 = AmbientMusicMath.gainForPercent(0)
        val g10 = AmbientMusicMath.gainForPercent(10)
        val g20 = AmbientMusicMath.gainForPercent(20)
        val g50 = AmbientMusicMath.gainForPercent(50)
        val g100 = AmbientMusicMath.gainForPercent(100)

        assertEquals(0f, g0, 0.0001f)
        assertTrue(g10 in 0.02f..0.05f)
        assertTrue(g20 in 0.06f..0.12f)
        assertTrue(g50 in 0.30f..0.42f)
        assertEquals(1f, g100, 0.0001f)
        assertTrue(g100 > g50 && g50 > g20 && g20 > g10 && g10 > g0)
    }

    @Test
    fun playlistAdvancementHandlesSequentialShuffleAndSingle() {
        // Sequential wraps
        assertEquals(1, AmbientMusicMath.nextTrackIndex(0, 3, AmbientMusicMath.MODE_SEQUENTIAL))
        assertEquals(2, AmbientMusicMath.nextTrackIndex(1, 3, AmbientMusicMath.MODE_SEQUENTIAL))
        assertEquals(0, AmbientMusicMath.nextTrackIndex(2, 3, AmbientMusicMath.MODE_SEQUENTIAL))

        // Single repeats same index
        assertEquals(1, AmbientMusicMath.nextTrackIndex(1, 3, AmbientMusicMath.MODE_SINGLE))

        // Shuffle never picks same index immediately when >= 2 tracks
        val rng = Random(42)
        for (cur in 0..2) {
            repeat(20) {
                val next = AmbientMusicMath.nextTrackIndex(cur, 3, AmbientMusicMath.MODE_SHUFFLE, rng)
                assertTrue(next in 0..2)
                assertNotEquals(cur, next)
            }
        }
    }

    @Test
    fun playbackPolicyAndBuiltInTracksAreConsistent() {
        assertTrue(AmbientMusicMath.shouldPlay(enabled = true, hostActive = true, hasCustomAudio = false, season = Season.WINTER))
        assertFalse(AmbientMusicMath.shouldPlay(enabled = false, hostActive = true, hasCustomAudio = false, season = Season.WINTER))
        assertFalse(AmbientMusicMath.shouldPlay(enabled = true, hostActive = false, hasCustomAudio = true, season = Season.WINTER))
        assertFalse(AmbientMusicMath.shouldPlay(enabled = true, hostActive = true, hasCustomAudio = false, season = Season.NONE))
        assertTrue(AmbientMusicMath.shouldPlay(enabled = true, hostActive = true, hasCustomAudio = true, season = Season.NONE))

        val winterTracks = AmbientMusicController.builtInTracksForSeason(Season.WINTER)
        assertEquals(3, winterTracks.size)
        assertTrue(AmbientMusicController.builtInTracksForSeason(Season.NONE).isEmpty())
    }

    @Test
    fun supportedAudioExtensionsAndTitleFormatting() {
        assertTrue(AmbientMusicMath.isSupportedAudioFileName("ambient_last_christmas.ogg"))
        assertTrue(AmbientMusicMath.isSupportedAudioFileName("ambient_petit_papa_noel.mp3"))
        assertFalse(AmbientMusicMath.isSupportedAudioFileName("wallpaper.jpg"))

        assertEquals("Last Christmas", AmbientMusicMath.formatTrackTitleFromFileName("ambient_last_christmas.ogg"))
        assertEquals("Petit Papa Noel", AmbientMusicMath.formatTrackTitleFromFileName("ambient_petit_papa_noel.mp3"))

        assertNotNull(SeasonalCatalog.ambientAudioRes(Season.WINTER))
        assertNull(SeasonalCatalog.ambientAudioRes(Season.NONE))
    }

    @Test
    fun crossfadeMathComputesEqualPowerCurveAndTriggerDelay() {
        val (outStart, inStart) = AmbientMusicMath.equalPowerFade(0f)
        assertEquals(1f, outStart, 0.001f)
        assertEquals(0f, inStart, 0.001f)

        val (outMid, inMid) = AmbientMusicMath.equalPowerFade(0.5f)
        assertEquals(0.7071f, outMid, 0.01f)
        assertEquals(0.7071f, inMid, 0.01f)
        assertEquals(1f, outMid * outMid + inMid * inMid, 0.001f)

        val (outEnd, inEnd) = AmbientMusicMath.equalPowerFade(1f)
        assertEquals(0f, outEnd, 0.001f)
        assertEquals(1f, inEnd, 0.001f)

        // Short tracks skip crossfade scheduling
        assertNull(AmbientMusicMath.crossfadeTriggerDelayMs(durationMs = 4000, positionMs = 0))
        // Normal track triggers crossfadeMs before end
        assertEquals(
            80100L,
            AmbientMusicMath.crossfadeTriggerDelayMs(durationMs = 82500, positionMs = 0, crossfadeMs = 2400L)
        )
        assertEquals(
            0L,
            AmbientMusicMath.crossfadeTriggerDelayMs(durationMs = 82500, positionMs = 81000, crossfadeMs = 2400L)
        )
    }

    @Test
    fun seasonalTagsAndPlaylistFilteringWorkCorrectly() {
        assertEquals(AmbientMusicMath.SEASON_WINTER, AmbientMusicMath.normalizeSeasonTag(" WINTER "))
        assertEquals(AmbientMusicMath.SEASON_ALL, AmbientMusicMath.normalizeSeasonTag("unknown"))
        assertEquals("spring", AmbientMusicMath.seasonTagFor(Season.SPRING))
        assertEquals("Automne", AmbientMusicMath.seasonTagLabel(AmbientMusicMath.SEASON_AUTUMN))

        assertEquals(
            Season.SUMMER,
            AmbientMusicMath.resolveActiveMusicSeason(LauncherPrefs.EFFECT_MODE_SUMMER, Season.WINTER)
        )
        assertEquals(
            Season.WINTER,
            AmbientMusicMath.resolveActiveMusicSeason(LauncherPrefs.EFFECT_MODE_AUTO, Season.WINTER)
        )

        assertTrue(AmbientMusicMath.trackMatchesSeason(AmbientMusicMath.SEASON_WINTER, Season.WINTER, autoSeasonalPlaylist = true))
        assertFalse(AmbientMusicMath.trackMatchesSeason(AmbientMusicMath.SEASON_WINTER, Season.SUMMER, autoSeasonalPlaylist = true))
        assertTrue(AmbientMusicMath.trackMatchesSeason(AmbientMusicMath.SEASON_ALL, Season.SUMMER, autoSeasonalPlaylist = true))
        assertTrue(AmbientMusicMath.trackMatchesSeason(AmbientMusicMath.SEASON_WINTER, Season.SUMMER, autoSeasonalPlaylist = false))

        assertTrue(AmbientMusicController.builtInTracksForSeason(Season.SPRING).isEmpty())
        assertTrue(AmbientMusicController.builtInTracksForSeason(Season.SUMMER).isEmpty())
        assertTrue(AmbientMusicController.builtInTracksForSeason(Season.AUTUMN).isEmpty())
        assertEquals(3, AmbientMusicController.allBuiltInTracks().size)
    }

    @Test
    fun winterSlotsMatchCanonicalTitlesAndDetectMissingOnes() {
        assertEquals(2, AmbientMusicMath.recommendedSlotsForSeason(Season.WINTER).size)
        assertTrue(AmbientMusicMath.recommendedSlotsForSeason(Season.SPRING).isEmpty())

        assertEquals(
            "Last Christmas",
            AmbientMusicMath.matchSlotTitle("Wham - Last_Christmas (Remastered).mp3", AmbientMusicMath.SEASON_WINTER)
        )
        assertEquals(
            "Petit Papa Noël",
            AmbientMusicMath.matchSlotTitle("Tino_Rossi_-_petit-papa-noel.ogg", AmbientMusicMath.SEASON_WINTER)
        )
        assertNull(AmbientMusicMath.matchSlotTitle("Last Christmas.mp3", AmbientMusicMath.SEASON_SUMMER))

        val missingAll = AmbientMusicMath.missingSlotsForSeason(
            Season.WINTER,
            listOf("Jingle Bells", "Douce Nuit")
        )
        assertEquals(listOf("Last Christmas", "Petit Papa Noël"), missingAll.map { it.title })

        val missingOne = AmbientMusicMath.missingSlotsForSeason(
            Season.WINTER,
            listOf("Jingle Bells", "last_christmas.mp3")
        )
        assertEquals(listOf("Petit Papa Noël"), missingOne.map { it.title })
    }

    @Test
    fun autoStartDecisionHandlesExternalAudioRetriesAndFadeInCurve() {
        assertEquals(
            AmbientMusicMath.AutoStartDecision.SKIP,
            AmbientMusicMath.evaluateAutoStart(
                enabled = false,
                hostActive = true,
                availableTrackCount = 3,
                userInitiated = false,
                externalAudioPlaying = false,
                retryAttempt = 0
            )
        )
        assertEquals(
            AmbientMusicMath.AutoStartDecision.SKIP,
            AmbientMusicMath.evaluateAutoStart(
                enabled = true,
                hostActive = false,
                availableTrackCount = 3,
                userInitiated = false,
                externalAudioPlaying = false,
                retryAttempt = 0
            )
        )
        assertEquals(
            AmbientMusicMath.AutoStartDecision.SKIP,
            AmbientMusicMath.evaluateAutoStart(
                enabled = true,
                hostActive = true,
                availableTrackCount = 0,
                userInitiated = false,
                externalAudioPlaying = false,
                retryAttempt = 0
            )
        )
        assertEquals(
            AmbientMusicMath.AutoStartDecision.RETRY_LATER,
            AmbientMusicMath.evaluateAutoStart(
                enabled = true,
                hostActive = true,
                availableTrackCount = 3,
                userInitiated = false,
                externalAudioPlaying = true,
                retryAttempt = 0
            )
        )
        assertEquals(
            AmbientMusicMath.AutoStartDecision.RETRY_LATER,
            AmbientMusicMath.evaluateAutoStart(
                enabled = true,
                hostActive = true,
                availableTrackCount = 3,
                userInitiated = false,
                externalAudioPlaying = true,
                retryAttempt = 2
            )
        )
        assertEquals(
            AmbientMusicMath.AutoStartDecision.SKIP,
            AmbientMusicMath.evaluateAutoStart(
                enabled = true,
                hostActive = true,
                availableTrackCount = 3,
                userInitiated = false,
                externalAudioPlaying = true,
                retryAttempt = 3
            )
        )
        assertEquals(
            AmbientMusicMath.AutoStartDecision.START_NOW,
            AmbientMusicMath.evaluateAutoStart(
                enabled = true,
                hostActive = true,
                availableTrackCount = 3,
                userInitiated = true,
                externalAudioPlaying = true,
                retryAttempt = 0
            )
        )
        assertEquals(
            AmbientMusicMath.AutoStartDecision.START_NOW,
            AmbientMusicMath.evaluateAutoStart(
                enabled = true,
                hostActive = true,
                availableTrackCount = 3,
                userInitiated = false,
                externalAudioPlaying = false,
                retryAttempt = 0
            )
        )

        assertEquals(600L, AmbientMusicMath.nextAutoStartRetryDelayMs(0))
        assertEquals(1500L, AmbientMusicMath.nextAutoStartRetryDelayMs(1))
        assertEquals(3000L, AmbientMusicMath.nextAutoStartRetryDelayMs(2))
        assertNull(AmbientMusicMath.nextAutoStartRetryDelayMs(3))

        val target = 0.25f
        val s0 = AmbientMusicMath.fadeInGain(target, step = 0)
        val s4 = AmbientMusicMath.fadeInGain(target, step = 4)
        val s8 = AmbientMusicMath.fadeInGain(target, step = 8)
        val sEnd = AmbientMusicMath.fadeInGain(target, step = AmbientMusicMath.FADE_IN_STEPS)
        assertEquals(0f, s0, 0.0001f)
        assertTrue(s4 > s0 && s8 > s4 && sEnd > s8)
        assertEquals(target, sEnd, 0.0001f)
    }

    @Test
    fun systemVolumeMathMapsStreamMusicStepsMuteAndBounds() {
        assertEquals(1, SystemVolumeMath.stepSizeForMax(15))
        assertEquals(1, SystemVolumeMath.stepSizeForMax(25))
        assertEquals(3, SystemVolumeMath.stepSizeForMax(60))
        assertEquals(5, SystemVolumeMath.stepSizeForMax(100))

        assertEquals(0, SystemVolumeMath.percentFromStream(0, 15))
        assertEquals(53, SystemVolumeMath.percentFromStream(8, 15))
        assertEquals(100, SystemVolumeMath.percentFromStream(15, 15))
        assertEquals(0, SystemVolumeMath.percentFromStream(8, 15, isMuted = true))

        assertEquals("0 % (Muet)", SystemVolumeMath.formatVolumeLabel(0, 15))
        assertEquals("0 % (Muet)", SystemVolumeMath.formatVolumeLabel(10, 15, isMuted = true))
        assertEquals("50 %", SystemVolumeMath.formatVolumeLabel(30, 60))

        assertEquals(0, SystemVolumeMath.stepStreamVolume(0, 15, -1, wrap = false))
        assertEquals(15, SystemVolumeMath.stepStreamVolume(15, 15, 1, wrap = false))
        assertEquals(0, SystemVolumeMath.stepStreamVolume(15, 15, 1, wrap = true))
        assertEquals(15, SystemVolumeMath.stepStreamVolume(0, 15, -1, wrap = true))
        assertEquals(33, SystemVolumeMath.stepStreamVolume(30, 60, 1, wrap = false))
        assertEquals(27, SystemVolumeMath.stepStreamVolume(30, 60, -1, wrap = false))

        assertEquals(false to true, SystemVolumeMath.arrowBounds(0, 15))
        assertEquals(true to true, SystemVolumeMath.arrowBounds(7, 15))
        assertEquals(true to false, SystemVolumeMath.arrowBounds(15, 15))
        assertEquals(false to true, SystemVolumeMath.arrowBounds(10, 15, isMuted = true))
    }

    @Test
    fun settingsDpadLeftNeverTogglesSwitchRows() {
        val toggleRows = listOf(
            "oled_protection_toggle",
            "performance_mode_toggle",
            "seasonal_decor",
            "seasonal_pure_bg_only",
            "weather_widget_toggle",
            "show_soundbar_toggle",
            "ambient_music_toggle",
            "ambient_music_auto_seasonal",
            "sys_spotify_cloud_oauth",
            null
        )
        for (tag in toggleRows) {
            assertFalse("DPAD_LEFT must go back on toggle '$tag'", SettingsKeyMath.consumesDpadLeft(tag))
        }

        val valueRows = listOf(
            "media_music_volume",
            "ambient_music_volume",
            "bg_mode_cycle",
            "slideshow_interval",
            "seasonal_effect_mode",
            "ambient_audio_source",
            "ambient_music_track",
            "ambient_music_mode",
            "oled_pure_delay",
            "welcome_anim_trigger",
            "welcome_anim_mode",
            "console_hdmi1",
            "hdmi_style_hdmi1"
        )
        for (tag in valueRows) {
            assertTrue("DPAD_LEFT should adjust value on '$tag'", SettingsKeyMath.consumesDpadLeft(tag))
        }
    }
}
