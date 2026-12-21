package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Update16FeaturesTest {

    @Test
    fun weatherGeocoderCityMatchFormatsSubtitle() {
        val ny = WeatherGeocoder.CityMatch(
            name = "New York",
            admin1 = "New York",
            country = "États-Unis",
            latitude = 40.71427,
            longitude = -74.00597
        )
        val pam = WeatherGeocoder.CityMatch(
            name = "Pont-à-Mousson",
            admin1 = "Grand Est",
            country = "France",
            latitude = 48.9044,
            longitude = 6.0542
        )
        assertEquals("États-Unis", ny.subtitle())
        assertEquals("Grand Est, France", pam.subtitle())

        val sig1 = WeatherCities.cacheSignature(WeatherCities.CityPreset(WeatherCities.KEY_CUSTOM, "New York", 40.714, -74.006))
        val sig2 = WeatherCities.cacheSignature(WeatherCities.CityPreset(WeatherCities.KEY_CUSTOM, "Tokyo", 35.676, 139.650))
        assertFalse(sig1 == sig2)
    }

    @Test
    fun weatherCitiesResolvesCustomCoordinates() {
        val resolved = WeatherCities.resolve(
            key = WeatherCities.KEY_CUSTOM,
            customName = "Tokyo",
            customLat = 35.6762,
            customLon = 139.6503
        )
        assertEquals("Tokyo", resolved.label)
        assertEquals(35.6762, resolved.lat ?: 0.0, 1e-4)
        assertEquals(139.6503, resolved.lon ?: 0.0, 1e-4)
    }

    @Test
    fun soundbarDetectionCoversAudioSystemAndSamsung() {
        assertTrue(HdmiCecStyleResolver.isSoundbarDevice("Audio System", HdmiCecStyleResolver.OVERRIDE_AUTO))
        assertTrue(HdmiCecStyleResolver.isSoundbarDevice("Samsung HW-Q990D", HdmiCecStyleResolver.OVERRIDE_AUTO))
        assertTrue(HdmiCecStyleResolver.isSoundbarDevice("HDMI 3", "soundbar"))
        assertFalse(HdmiCecStyleResolver.isSoundbarDevice("PlayStation 5", HdmiCecStyleResolver.OVERRIDE_AUTO))
    }

    @Test
    fun weatherReadabilityThresholdDetectsLightBackground() {
        assertTrue(WallpaperReadabilityMath.isLightWeatherSurface(0.95f))
        assertTrue(WallpaperReadabilityMath.isLightWeatherSurface(0.55f))
        assertFalse(WallpaperReadabilityMath.isLightWeatherSurface(0.20f))
    }

    @Test
    fun magneticTiltScalesWithFastDpadNavigation() {
        assertEquals(0f, UiMotion.dpadVelocityFactor(400L), 1e-4f)
        val fastVel = UiMotion.dpadVelocityFactor(80L)
        assertTrue(fastVel > 0.7f)
        val (deg, shift) = UiMotion.computeMagneticTilt(1, fastVel)
        assertTrue(deg > 1.0f)
        assertTrue(shift > 2.0f)
    }
}
