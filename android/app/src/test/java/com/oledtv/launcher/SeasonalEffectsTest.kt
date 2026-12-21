package com.oledtv.launcher

import org.junit.Assert.assertEquals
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
}
