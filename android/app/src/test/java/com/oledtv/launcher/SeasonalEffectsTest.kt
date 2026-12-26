package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar

class SeasonalEffectsTest {

    @Test
    fun allFourMeteorologicalSeasonsAreMappedAcrossTheYear() {
        // Hiver : déc, janv, fév
        assertEquals(Season.WINTER, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.DECEMBER, 1)))
        assertEquals(Season.WINTER, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.DECEMBER, 20)))
        assertEquals(Season.WINTER, SeasonalCatalog.currentSeason(GregorianCalendar(2027, Calendar.JANUARY, 15)))
        assertEquals(Season.WINTER, SeasonalCatalog.currentSeason(GregorianCalendar(2027, Calendar.FEBRUARY, 10)))

        // Printemps : mars, avril, mai
        assertEquals(Season.SPRING, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.MARCH, 20)))
        assertEquals(Season.SPRING, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.APRIL, 12)))
        assertEquals(Season.SPRING, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.MAY, 31)))

        // Été : juin, juillet, août
        assertEquals(Season.SUMMER, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.JUNE, 21)))
        assertEquals(Season.SUMMER, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.JULY, 15)))
        assertEquals(Season.SUMMER, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.AUGUST, 30)))

        // Automne : sept, oct, nov
        assertEquals(Season.AUTUMN, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.SEPTEMBER, 22)))
        assertEquals(Season.AUTUMN, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.OCTOBER, 18)))
        assertEquals(Season.AUTUMN, SeasonalCatalog.currentSeason(GregorianCalendar(2026, Calendar.NOVEMBER, 30)))

        assertTrue(SeasonalCatalog.createEffect(Season.WINTER) is WinterSnowEffect)
        assertTrue(SeasonalCatalog.createEffect(Season.SPRING) is SpringBlossomEffect)
        assertTrue(SeasonalCatalog.createEffect(Season.SUMMER) is SummerFirefliesEffect)
        assertTrue(SeasonalCatalog.createEffect(Season.AUTUMN) is AutumnLeavesEffect)
        assertNull(SeasonalCatalog.createEffect(Season.NONE))
        assertNotNull(SeasonalCatalog.createEffectForKey("weather:rain"))
        assertNotNull(SeasonalCatalog.createEffectForKey("weather:mist"))
        assertNotNull(SeasonalCatalog.createEffectForKey("weather:snow"))
    }

    @Test
    fun snowAccumulationProgressIsMonotonicAndCapped() {
        val h0 = SnowAccumulationMath.peakHeightDp(0f)
        val h60 = SnowAccumulationMath.peakHeightDp(60f)
        val h120 = SnowAccumulationMath.peakHeightDp(120f)
        val h300 = SnowAccumulationMath.peakHeightDp(300f)
        val hExtreme = SnowAccumulationMath.peakHeightDp(99999f, landingBonus = 1f)

        assertEquals(0f, h0, 0.0001f)
        assertTrue("Expected ~2.5dp at 1 min, got $h60", h60 in 2.0f..3.0f)
        assertTrue("Expected ~4.1dp at 2 min, got $h120", h120 in 3.5f..4.8f)
        assertTrue("Expected ~6.5dp at 5 min, got $h300", h300 in 5.8f..7.0f)
        assertTrue(h300 > h120 && h120 > h60 && h60 > h0)
        assertEquals(SnowAccumulationMath.MAX_PEAK_DP, hExtreme, 0.001f)
    }

    @Test
    fun snowDriftProfileTapersToZeroAtCorners() {
        assertEquals(0f, SnowAccumulationMath.driftProfile(0f, seed = 42), 0.001f)
        assertEquals(0f, SnowAccumulationMath.driftProfile(1f, seed = 42), 0.001f)
        val mid = SnowAccumulationMath.driftProfile(0.5f, seed = 42)
        assertTrue("Expected positive mid snowdrift, got $mid", mid > 0.3f && mid <= 1f)
    }

    @Test
    fun winterPerfProfileSwitchesToLightModeAtOrBelowScore4AndKeepsFullAt5Plus() {
        for (score in 0..4) {
            assertTrue("Score $score should be low GPU", SeasonalPerfProfile.isLowGpuScore(score))
            val profile = SeasonalPerfProfile.resolveWinterProfile(score)
            assertTrue(profile.lightMode)
            assertEquals(SeasonalPerfProfile.LIGHT_WINTER_FLAKE_COUNT, profile.winterFlakeCount)
            assertEquals(SeasonalPerfProfile.LIGHT_WEATHER_SNOW_FLAKE_COUNT, profile.weatherSnowFlakeCount)
            assertFalse(profile.drawTileSnowCaps)
            val fps = 1000f / profile.frameIntervalMs.toFloat()
            assertTrue("Expected ~24-30 FPS throttle, got $fps fps", fps in 24f..30f)
        }

        // Flocons divisés par ~3 en mode léger (58 -> 20, 34 -> 12)
        val ratio = SeasonalPerfProfile.FULL_WINTER_FLAKE_COUNT.toFloat() /
            SeasonalPerfProfile.LIGHT_WINTER_FLAKE_COUNT.toFloat()
        assertTrue("Expected ~3x flake reduction, got $ratio", ratio in 2.5f..3.5f)

        for (score in 5..DevicePerfScorer.MAX_SCORE) {
            assertFalse("Score $score should use full winter", SeasonalPerfProfile.isLowGpuScore(score))
            val profile = SeasonalPerfProfile.resolveWinterProfile(score)
            assertFalse(profile.lightMode)
            assertEquals(SeasonalPerfProfile.FULL_WINTER_FLAKE_COUNT, profile.winterFlakeCount)
            assertEquals(SeasonalPerfProfile.FULL_WEATHER_SNOW_FLAKE_COUNT, profile.weatherSnowFlakeCount)
            assertEquals(SeasonalPerfProfile.FULL_FRAME_INTERVAL_MS, profile.frameIntervalMs)
            assertTrue(profile.drawTileSnowCaps)
        }
    }

    @Test
    fun seasonalCatalogCreatesLightOrFullWinterEffectKeepingGarlandActive() {
        val philipsLight = SeasonalCatalog.createEffectForKey("season:winter", gpuPerfScore = 3) as WinterSnowEffect
        assertTrue(philipsLight.lightMode)
        assertEquals(SeasonalPerfProfile.LIGHT_WINTER_FLAKE_COUNT, philipsLight.flakeCount)
        assertTrue("Garland must remain enabled in light winter mode", philipsLight.garlandEnabled)

        val weatherLight = SeasonalCatalog.createEffectForKey("weather:snow", gpuPerfScore = 4) as WinterSnowEffect
        assertTrue(weatherLight.lightMode)
        assertEquals(SeasonalPerfProfile.LIGHT_WEATHER_SNOW_FLAKE_COUNT, weatherLight.flakeCount)
        assertFalse(weatherLight.garlandEnabled)

        val fullWinter = SeasonalCatalog.createEffectForKey("season:winter", gpuPerfScore = 5) as WinterSnowEffect
        assertFalse(fullWinter.lightMode)
        assertEquals(SeasonalPerfProfile.FULL_WINTER_FLAKE_COUNT, fullWinter.flakeCount)
        assertTrue(fullWinter.garlandEnabled)

        // release() est sûr et idempotent (aucune exception ni référence pendante)
        philipsLight.release()
        philipsLight.release()
        fullWinter.release()
    }

    @Test
    fun lowGpuAntiOverdrawSimplifiesTilesAndRestrictsSnowToPureBackground() {
        // Score GPU <= 4/9 (Philips 55POS901F/12 = 3/9) : tuiles simplifiées + flocons sur fond pur uniquement
        val lowProfile = SeasonalPerfProfile.resolveWinterProfile(3)
        assertTrue(lowProfile.simplifyTiles)
        assertTrue(lowProfile.snowOnlyOnPureBackground)

        // Tuiles visibles -> flocons coupés ; Fond pur / mode ambiant -> flocons affichés
        assertFalse(
            SeasonalPerfProfile.shouldRenderOverlay(
                effectsEnabled = true,
                performanceMode = false,
                snowOnlyOnPureBg = lowProfile.snowOnlyOnPureBackground,
                pureBackgroundActive = false
            )
        )
        assertTrue(
            SeasonalPerfProfile.shouldRenderOverlay(
                effectsEnabled = true,
                performanceMode = false,
                snowOnlyOnPureBg = lowProfile.snowOnlyOnPureBackground,
                pureBackgroundActive = true
            )
        )

        // Score GPU >= 5/9 : rendu complet conservé même par-dessus les tuiles
        val fullProfile = SeasonalPerfProfile.resolveWinterProfile(5)
        assertFalse(fullProfile.simplifyTiles)
        assertFalse(fullProfile.snowOnlyOnPureBackground)
        assertTrue(
            SeasonalPerfProfile.shouldRenderOverlay(
                effectsEnabled = true,
                performanceMode = false,
                snowOnlyOnPureBg = fullProfile.snowOnlyOnPureBackground,
                pureBackgroundActive = false
            )
        )

        // Mode Performance coupe toujours l'overlay même sur fond pur
        assertFalse(
            SeasonalPerfProfile.shouldRenderOverlay(
                effectsEnabled = true,
                performanceMode = true,
                snowOnlyOnPureBg = false,
                pureBackgroundActive = true
            )
        )
    }
}
