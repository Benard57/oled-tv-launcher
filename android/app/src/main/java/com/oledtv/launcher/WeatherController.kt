package com.oledtv.launcher

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

object WeatherGeocoder {
    data class CityMatch(
        val name: String,
        val admin1: String?,
        val country: String?,
        val latitude: Double,
        val longitude: Double
    ) {
        fun subtitle(): String = listOfNotNull(
            admin1?.takeIf { it.isNotBlank() && !it.equals(name, ignoreCase = true) },
            country?.takeIf { it.isNotBlank() }
        ).joinToString(", ")
    }

    private const val TIMEOUT_MS = 8000

    /** Parse pure JSON de la réponse Open-Meteo Geocoding API (testable hors Android). */
    fun parseResults(jsonBody: String): List<CityMatch> {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("results") ?: return emptyList()
        val list = ArrayList<CityMatch>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val name = item.optString("name", "").trim()
            if (name.isEmpty()) continue
            val lat = item.optDouble("latitude", Double.NaN)
            val lon = item.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            list.add(
                CityMatch(
                    name = name,
                    admin1 = item.optString("admin1", "").takeIf { it.isNotBlank() },
                    country = item.optString("country", "").takeIf { it.isNotBlank() },
                    latitude = lat,
                    longitude = lon
                )
            )
        }
        return list
    }

    /** Interroge l'API de géocodage Open-Meteo (à appeler hors thread UI). */
    fun searchCities(query: String, count: Int = 8): List<CityMatch> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return emptyList()
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val endpoint = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=$count&language=fr&format=json"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "OLED-TV-Launcher/1.6")
        }
        return try {
            if (conn.responseCode !in 200..299) emptyList()
            else {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseResults(body)
            }
        } finally {
            conn.disconnect()
        }
    }
}

object WeatherCities {
    data class CityPreset(
        val key: String,
        val label: String,
        val lat: Double?,
        val lon: Double?
    )

    const val KEY_DEFAULT = "default"
    const val KEY_CUSTOM = "custom"
    const val KEY_OFF = "off"

    val PRESETS: List<CityPreset> = listOf(
        CityPreset(KEY_DEFAULT, "Pont-à-Mousson", 48.9044, 6.0542),
        CityPreset("nancy", "Nancy", 48.6921, 6.1844),
        CityPreset("metz", "Metz", 49.1193, 6.1757),
        CityPreset("paris", "Paris", 48.8566, 2.3522),
        CityPreset("lyon", "Lyon", 45.7640, 4.8357),
        CityPreset("marseille", "Marseille", 43.2965, 5.3698),
        CityPreset("strasbourg", "Strasbourg", 48.5734, 7.7521),
        CityPreset("new_york", "New York", 40.7128, -74.0060),
        CityPreset("tokyo", "Tokyo", 35.6762, 139.6503),
        CityPreset(KEY_OFF, "Désactivée", null, null)
    )

    fun resolve(
        key: String?,
        flavorLat: Double? = LauncherConfig.WEATHER_LAT,
        flavorLon: Double? = LauncherConfig.WEATHER_LON,
        flavorCity: String? = LauncherConfig.WEATHER_CITY,
        customName: String? = null,
        customLat: Double? = null,
        customLon: Double? = null
    ): CityPreset {
        val k = key?.takeIf { it.isNotBlank() } ?: KEY_DEFAULT
        if (k == KEY_CUSTOM && !customName.isNullOrBlank() && customLat != null && customLon != null) {
            return CityPreset(KEY_CUSTOM, customName, customLat, customLon)
        }
        if (k == KEY_DEFAULT) {
            return if (flavorLat != null && flavorLon != null) {
                CityPreset(KEY_DEFAULT, flavorCity ?: "Météo", flavorLat, flavorLon)
            } else {
                CityPreset(KEY_OFF, "Non configurée", null, null)
            }
        }
        return PRESETS.firstOrNull { it.key == k } ?: PRESETS.first()
    }

    fun resolveFromPrefs(prefs: LauncherPrefs?): CityPreset = resolve(
        key = prefs?.weatherCityKey,
        customName = prefs?.weatherCustomCityName,
        customLat = prefs?.weatherCustomLat,
        customLon = prefs?.weatherCustomLon
    )

    fun cacheSignature(preset: CityPreset): String =
        if (preset.lat != null && preset.lon != null) {
            String.format(Locale.US, "%s:%s:%.3f:%.3f", preset.key, preset.label, preset.lat, preset.lon)
        } else {
            preset.key
        }

    fun cycleKey(currentKey: String?, delta: Int): String {
        val idx = PRESETS.indexOfFirst { it.key == currentKey }.let { if (it < 0) 0 else it }
        val next = ((idx + delta) % PRESETS.size + PRESETS.size) % PRESETS.size
        return PRESETS[next].key
    }
}

object WeatherRefreshPolicy {
    const val FRESH_MS = 45L * 60L * 1000L
    const val USABLE_MS = 12L * 60L * 60L * 1000L
    const val RETRY_BACKOFF_MS = 3L * 60L * 1000L
    const val INITIAL_RETRY_BACKOFF_MS = 15L * 1000L

    fun shouldFetch(
        force: Boolean,
        hasCache: Boolean,
        cacheAgeMs: Long,
        failureAgeMs: Long?
    ): Boolean {
        if (force) return true
        if (hasCache && cacheAgeMs in 0 until FRESH_MS) return false
        val backoff = if (hasCache) RETRY_BACKOFF_MS else INITIAL_RETRY_BACKOFF_MS
        if (failureAgeMs != null && failureAgeMs in 0 until backoff) return false
        return true
    }
}

class WeatherController(
    context: Context,
    private val launcherPrefs: LauncherPrefs? = null
) {

    data class WeatherReading(
        val tempC: Double,
        val weatherCode: Int,
        val maxC: Double,
        val minC: Double,
        val fetchedAtMs: Long,
        val cityKey: String = WeatherCities.KEY_DEFAULT
    ) {
        val tempText: String get() = "${tempC.roundToInt()}°"

        val conditionLabel: String
            get() = when {
                weatherCode <= 1 -> "Dégagé"
                weatherCode <= 3 -> "Nuageux"
                weatherCode <= 48 -> "Brouillard"
                weatherCode <= 57 -> "Bruine"
                weatherCode <= 67 -> "Pluie"
                weatherCode <= 77 -> "Neige"
                weatherCode <= 84 -> "Averses"
                weatherCode <= 86 -> "Neige"
                else -> "Orage"
            }

        val iconRes: Int
            get() = when {
                weatherCode <= 1 -> R.drawable.ic_weather_clear
                weatherCode <= 3 -> R.drawable.ic_weather_cloudy
                weatherCode <= 48 -> R.drawable.ic_weather_fog
                weatherCode <= 67 -> R.drawable.ic_weather_rain
                weatherCode <= 77 -> R.drawable.ic_weather_snow
                weatherCode <= 84 -> R.drawable.ic_weather_rain
                weatherCode <= 86 -> R.drawable.ic_weather_snow
                else -> R.drawable.ic_weather_storm
            }

        fun detailText(city: String?): String {
            val range = "${maxC.roundToInt()}° / ${minC.roundToInt()}°"
            return if (!city.isNullOrBlank()) {
                "$city · $conditionLabel · $range"
            } else {
                "$conditionLabel · $range"
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "launcher_weather_cache"
        private const val KEY_TEMP = "temp"
        private const val KEY_CODE = "code"
        private const val KEY_MAX = "max"
        private const val KEY_MIN = "min"
        private const val KEY_AT = "at"
        private const val KEY_CITY = "city_key"

        private const val USABLE_MS = WeatherRefreshPolicy.USABLE_MS
        private const val TIMEOUT_MS = 8000
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    @Volatile
    private var lastFailureAtMs = 0L

    private fun currentPreset(): WeatherCities.CityPreset =
        WeatherCities.resolveFromPrefs(launcherPrefs)

    val isConfigured: Boolean
        get() {
            val p = currentPreset()
            return p.lat != null && p.lon != null
        }

    val city: String?
        get() = currentPreset().takeIf { it.lat != null && it.lon != null }?.label

    fun clearFailureBackoff() {
        lastFailureAtMs = 0L
    }

    fun getCachedReading(): WeatherReading? {
        val preset = currentPreset()
        if (preset.lat == null || preset.lon == null) return null
        val expectedSig = WeatherCities.cacheSignature(preset)
        val cachedCity = prefs.getString(KEY_CITY, WeatherCities.KEY_DEFAULT) ?: WeatherCities.KEY_DEFAULT
        if (cachedCity != expectedSig) return null
        val at = prefs.getLong(KEY_AT, 0L)
        if (at <= 0L || System.currentTimeMillis() - at > USABLE_MS) return null
        return WeatherReading(
            tempC = prefs.getFloat(KEY_TEMP, 0f).toDouble(),
            weatherCode = prefs.getInt(KEY_CODE, 3),
            maxC = prefs.getFloat(KEY_MAX, 0f).toDouble(),
            minC = prefs.getFloat(KEY_MIN, 0f).toDouble(),
            fetchedAtMs = at,
            cityKey = cachedCity
        )
    }

    /**
     * Fetches fresh weather from Open-Meteo if cache is stale and outside failure backoff.
     * Must be called on a background thread.
     */
    fun fetchIfNeeded(force: Boolean = false): WeatherReading? {
        val preset = currentPreset()
        val lat = preset.lat ?: return null
        val lon = preset.lon ?: return null
        val sig = WeatherCities.cacheSignature(preset)
        val now = System.currentTimeMillis()
        val cached = getCachedReading()
        val cacheAgeMs = if (cached != null) now - cached.fetchedAtMs else Long.MAX_VALUE
        val failureAgeMs = if (lastFailureAtMs > 0L) now - lastFailureAtMs else null

        if (!WeatherRefreshPolicy.shouldFetch(
                force = force,
                hasCache = cached != null,
                cacheAgeMs = cacheAgeMs,
                failureAgeMs = failureAgeMs
            )
        ) {
            return cached
        }

        val fresh = runCatching { fetchFromOpenMeteo(lat, lon, sig) }.getOrNull()
        if (fresh != null) {
            lastFailureAtMs = 0L
            saveCache(fresh)
            return fresh
        }
        lastFailureAtMs = now
        return cached
    }

    private fun fetchFromOpenMeteo(lat: Double, lon: Double, cityKey: String): WeatherReading? {
        val endpoint = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&timezone=auto",
            lat,
            lon
        )
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "OLED-TV-Launcher/1.4")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val current = json.optJSONObject("current") ?: return null
            val daily = json.optJSONObject("daily") ?: return null
            val maxArr = daily.optJSONArray("temperature_2m_max") ?: return null
            val minArr = daily.optJSONArray("temperature_2m_min") ?: return null
            if (maxArr.length() == 0 || minArr.length() == 0) return null

            return WeatherReading(
                tempC = current.getDouble("temperature_2m"),
                weatherCode = current.optInt("weather_code", 3),
                maxC = maxArr.getDouble(0),
                minC = minArr.getDouble(0),
                fetchedAtMs = System.currentTimeMillis(),
                cityKey = cityKey
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun saveCache(reading: WeatherReading) {
        prefs.edit()
            .putFloat(KEY_TEMP, reading.tempC.toFloat())
            .putInt(KEY_CODE, reading.weatherCode)
            .putFloat(KEY_MAX, reading.maxC.toFloat())
            .putFloat(KEY_MIN, reading.minC.toFloat())
            .putLong(KEY_AT, reading.fetchedAtMs)
            .putString(KEY_CITY, reading.cityKey)
            .apply()
    }
}
