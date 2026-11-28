package com.oledtv.launcher

import android.content.Context
import java.io.File

class LauncherPrefs(context: Context) {

    companion object {
        const val BG_AURORA = "aurora"
        const val BG_BLACK = "black"
        const val BG_STARS = "stars"
        const val BG_PHOTO = "photo"
        const val CUSTOM_WALLPAPER_FILE = "custom_wallpaper.jpg"

        const val DEFAULT_WEATHER_CITY = "Pont-à-Mousson"
        const val DEFAULT_WEATHER_LAT = 48.9044
        const val DEFAULT_WEATHER_LON = 6.0542
    }

    private val prefs = context.getSharedPreferences("oled_launcher_prefs", Context.MODE_PRIVATE)

    var bgMode: String
        get() = prefs.getString("bg_mode", BG_AURORA) ?: BG_AURORA
        set(value) {
            prefs.edit().putString("bg_mode", value).apply()
        }

    fun customPhotoFile(context: Context): File = File(context.filesDir, CUSTOM_WALLPAPER_FILE)

    fun hasCustomPhoto(context: Context): Boolean = customPhotoFile(context).exists()

    var hideHdmi2Earc: Boolean
        get() = prefs.getBoolean("hide_hdmi2_earc", true)
        set(value) {
            prefs.edit().putBoolean("hide_hdmi2_earc", value).apply()
        }

    var weatherCity: String
        get() = prefs.getString("weather_city", DEFAULT_WEATHER_CITY)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_WEATHER_CITY
        set(value) {
            val cleaned = value.trim().ifEmpty { DEFAULT_WEATHER_CITY }
            val changed = !cleaned.equals(weatherCity, ignoreCase = true)
            prefs.edit().apply {
                putString("weather_city", cleaned)
                if (changed) {
                    // Invalide immédiatement le cache météo & géocodage lors d'un changement de ville
                    remove("weather_fetched_at")
                    remove("weather_geo_city")
                }
            }.apply()
        }

    fun getCachedWeatherGeo(): Triple<String, Double, Double>? {
        val geoCity = prefs.getString("weather_geo_city", null) ?: return null
        if (!prefs.contains("weather_lat") || !prefs.contains("weather_lon")) return null
        val lat = java.lang.Double.longBitsToDouble(prefs.getLong("weather_lat", 0L))
        val lon = java.lang.Double.longBitsToDouble(prefs.getLong("weather_lon", 0L))
        return Triple(geoCity, lat, lon)
    }

    fun saveWeatherGeo(queryCity: String, resolvedName: String, lat: Double, lon: Double) {
        prefs.edit()
            .putString("weather_geo_city", queryCity)
            .putString("weather_resolved_name", resolvedName)
            .putLong("weather_lat", java.lang.Double.doubleToRawLongBits(lat))
            .putLong("weather_lon", java.lang.Double.doubleToRawLongBits(lon))
            .apply()
    }

    data class CachedWeather(
        val cityLabel: String,
        val queryCity: String,
        val tempC: Double,
        val weatherCode: Int,
        val isDay: Boolean,
        val fetchedAtMs: Long
    )

    fun getCachedWeather(): CachedWeather? {
        val fetchedAt = prefs.getLong("weather_fetched_at", 0L)
        if (fetchedAt <= 0L) return null
        val queryCity = prefs.getString("weather_cached_query", null) ?: return null
        val cityLabel = prefs.getString("weather_resolved_name", queryCity) ?: queryCity
        val temp = prefs.getFloat("weather_temp_c", Float.NaN)
        if (temp.isNaN()) return null
        val code = prefs.getInt("weather_code", 0)
        val isDay = prefs.getBoolean("weather_is_day", true)
        return CachedWeather(
            cityLabel = cityLabel,
            queryCity = queryCity,
            tempC = temp.toDouble(),
            weatherCode = code,
            isDay = isDay,
            fetchedAtMs = fetchedAt
        )
    }

    fun saveCachedWeather(
        queryCity: String,
        cityLabel: String,
        tempC: Double,
        weatherCode: Int,
        isDay: Boolean,
        fetchedAtMs: Long
    ) {
        prefs.edit()
            .putString("weather_cached_query", queryCity)
            .putString("weather_resolved_name", cityLabel)
            .putFloat("weather_temp_c", tempC.toFloat())
            .putInt("weather_code", weatherCode)
            .putBoolean("weather_is_day", isDay)
            .putLong("weather_fetched_at", fetchedAtMs)
            .apply()
    }
}
