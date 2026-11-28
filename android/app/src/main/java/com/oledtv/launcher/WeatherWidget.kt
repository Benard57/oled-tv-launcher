package com.oledtv.launcher

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

class WeatherWidget(
    private val prefs: LauncherPrefs,
    private val pillContainer: View,
    private val iconView: ImageView,
    private val tempView: TextView,
    private val cityView: TextView
) {

    companion object {
        const val CACHE_TTL_MS = 30L * 60L * 1000L // 30 minutes
        private const val TIMEOUT_MS = 5000

        val PRESET_CITIES = listOf(
            "Pont-à-Mousson",
            "Nancy",
            "Metz",
            "Strasbourg",
            "Paris",
            "Lyon"
        )
    }

    data class WeatherSnapshot(
        val cityLabel: String,
        val tempC: Double,
        val weatherCode: Int,
        val isDay: Boolean
    )

    /**
     * Charge la météo depuis le cache local (30 min) ou interroge Open-Meteo une seule fois
     * (appelé sur un thread de travail à l'ouverture, zéro service en arrière-plan).
     */
    fun fetchIfNeeded(forceRefresh: Boolean = false): WeatherSnapshot? {
        val requestedCity = prefs.weatherCity
        val now = System.currentTimeMillis()
        val cached = prefs.getCachedWeather()

        if (!forceRefresh && cached != null &&
            cached.queryCity.equals(requestedCity, ignoreCase = true) &&
            (now - cached.fetchedAtMs) in 0 until CACHE_TTL_MS
        ) {
            return WeatherSnapshot(
                cityLabel = cached.cityLabel,
                tempC = cached.tempC,
                weatherCode = cached.weatherCode,
                isDay = cached.isDay
            )
        }

        val fresh = runCatching { queryOpenMeteo(requestedCity, now) }.getOrNull()
        if (fresh != null) return fresh

        // En cas d'absence réseau, on conserve l'affichage du dernier cache valide pour cette ville
        if (cached != null && cached.queryCity.equals(requestedCity, ignoreCase = true)) {
            return WeatherSnapshot(
                cityLabel = cached.cityLabel,
                tempC = cached.tempC,
                weatherCode = cached.weatherCode,
                isDay = cached.isDay
            )
        }
        return null
    }

    fun render(snapshot: WeatherSnapshot?) {
        if (snapshot == null) {
            pillContainer.visibility = View.GONE
            return
        }
        iconView.setImageResource(iconForWmoCode(snapshot.weatherCode, snapshot.isDay))
        tempView.text = "${snapshot.tempC.roundToInt()}°C"
        cityView.text = snapshot.cityLabel
        pillContainer.visibility = View.VISIBLE
    }

    private fun queryOpenMeteo(requestedCity: String, nowMs: Long): WeatherSnapshot? {
        val (resolvedName, lat, lon) = resolveCoordinates(requestedCity) ?: return null

        val forecastUrl = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code,is_day&timezone=auto",
            lat,
            lon
        )
        val body = httpGet(forecastUrl) ?: return null
        val root = JSONObject(body)
        val current = root.optJSONObject("current") ?: return null
        if (!current.has("temperature_2m")) return null

        val tempC = current.getDouble("temperature_2m")
        val code = current.optInt("weather_code", 0)
        val isDay = current.optInt("is_day", 1) == 1

        prefs.saveCachedWeather(
            queryCity = requestedCity,
            cityLabel = resolvedName,
            tempC = tempC,
            weatherCode = code,
            isDay = isDay,
            fetchedAtMs = nowMs
        )

        return WeatherSnapshot(
            cityLabel = resolvedName,
            tempC = tempC,
            weatherCode = code,
            isDay = isDay
        )
    }

    private fun resolveCoordinates(city: String): Triple<String, Double, Double>? {
        if (city.equals(LauncherPrefs.DEFAULT_WEATHER_CITY, ignoreCase = true)) {
            return Triple(
                LauncherPrefs.DEFAULT_WEATHER_CITY,
                LauncherPrefs.DEFAULT_WEATHER_LAT,
                LauncherPrefs.DEFAULT_WEATHER_LON
            )
        }

        val cachedGeo = prefs.getCachedWeatherGeo()
        if (cachedGeo != null && cachedGeo.first.equals(city, ignoreCase = true)) {
            val resolvedName = prefs.getCachedWeather()?.cityLabel ?: city
            return Triple(resolvedName, cachedGeo.second, cachedGeo.third)
        }

        val encoded = URLEncoder.encode(city, "UTF-8")
        val geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=fr&format=json"
        val body = httpGet(geoUrl) ?: return null
        val results = JSONObject(body).optJSONArray("results") ?: return null
        if (results.length() == 0) return null

        val first = results.getJSONObject(0)
        val name = first.optString("name", city).ifBlank { city }
        val lat = first.getDouble("latitude")
        val lon = first.getDouble("longitude")
        prefs.saveWeatherGeo(city, name, lat, lon)
        return Triple(name, lat, lon)
    }

    private fun httpGet(urlStr: String): String? {
        val conn = (URL(urlStr).openConnection() as? HttpURLConnection) ?: return null
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun iconForWmoCode(code: Int, isDay: Boolean): Int {
        return when (code) {
            0, 1 -> if (isDay) R.drawable.ic_weather_sun else R.drawable.ic_weather_moon
            2 -> if (isDay) R.drawable.ic_weather_partly_cloudy else R.drawable.ic_weather_cloud
            3, 45, 48 -> R.drawable.ic_weather_cloud
            in 51..67, in 80..82 -> R.drawable.ic_weather_rain
            in 71..77, 85, 86 -> R.drawable.ic_weather_snow
            95, 96, 99 -> R.drawable.ic_weather_storm
            else -> R.drawable.ic_weather_cloud
        }
    }
}
