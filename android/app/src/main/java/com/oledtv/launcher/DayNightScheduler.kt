package com.oledtv.launcher

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * Planificateur pur (testable hors Android) de thème Jour / Nuit OLED :
 * - Mode OFF : aucun basculement automatique.
 * - Mode SCHEDULED : bascule selon heure Jour / heure Nuit configurables.
 * - Mode SUN : calcul astronomique local du lever/coucher du soleil (zéro appel réseau).
 *
 * En période Nuit -> bascule sur le noir pur OLED (#000000 / BG_BLACK).
 * En période Jour -> applique le fond de jour configuré (Aurora, Étoiles ou Photo).
 */
object DayNightScheduler {

    data class SunWindow(val sunriseMinutes: Int, val sunsetMinutes: Int)

    fun isNightTime(
        nowMinutes: Int,
        dayStartMinutes: Int,
        nightStartMinutes: Int
    ): Boolean {
        val now = ((nowMinutes % 1440) + 1440) % 1440
        val dayStart = ((dayStartMinutes % 1440) + 1440) % 1440
        val nightStart = ((nightStartMinutes % 1440) + 1440) % 1440
        if (dayStart == nightStart) return false
        return if (dayStart < nightStart) {
            now < dayStart || now >= nightStart
        } else {
            now in nightStart until dayStart
        }
    }

    /**
     * Calcul astronomique local simplifié (algorithme solaire USNO/NOAA, précision ~±3 min, zéro réseau).
     */
    fun computeSunWindow(
        dayOfYear: Int,
        latitudeDeg: Double,
        longitudeDeg: Double,
        utcOffsetMinutes: Int
    ): SunWindow {
        val clampedLat = latitudeDeg.coerceIn(-65.0, 65.0)
        val n = dayOfYear.coerceIn(1, 366).toDouble()
        val gamma = 2.0 * PI / 365.0 * (n - 1.0)
        val eqTime = 229.18 * (
            0.000075 +
                0.001868 * cos(gamma) - 0.032077 * sin(gamma) -
                0.014615 * cos(2.0 * gamma) - 0.040849 * sin(2.0 * gamma)
            )
        val decl = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) -
            0.006758 * cos(2.0 * gamma) + 0.000907 * sin(2.0 * gamma) -
            0.002697 * cos(3.0 * gamma) + 0.00148 * sin(3.0 * gamma)

        val latRad = Math.toRadians(clampedLat)
        val zenithRad = Math.toRadians(90.833)
        val cosHa = (cos(zenithRad) / (cos(latRad) * cos(decl)) - tan(latRad) * tan(decl))
            .coerceIn(-1.0, 1.0)
        val haDeg = Math.toDegrees(acos(cosHa))

        val solarNoonMin = 720.0 - 4.0 * longitudeDeg - eqTime + utcOffsetMinutes
        val sunrise = floor(solarNoonMin - 4.0 * haDeg).toInt().coerceIn(0, 1439)
        val sunset = floor(solarNoonMin + 4.0 * haDeg).toInt().coerceIn(0, 1439)
        return SunWindow(sunriseMinutes = sunrise, sunsetMinutes = sunset)
    }

    fun resolveEffectiveBgMode(
        prefs: LauncherPrefs,
        calendar: Calendar = Calendar.getInstance(),
        latDeg: Double = 48.8566,
        lonDeg: Double = 2.3522
    ): String {
        val mode = prefs.dayNightMode
        if (mode == LauncherPrefs.DAY_NIGHT_OFF) {
            return prefs.bgMode
        }
        val nowMin = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        val (dayStart, nightStart) = when (mode) {
            LauncherPrefs.DAY_NIGHT_SUN -> {
                val tzOffsetMin = TimeZone.getDefault().getOffset(calendar.timeInMillis) / 60000
                val sun = computeSunWindow(
                    dayOfYear = calendar.get(Calendar.DAY_OF_YEAR),
                    latitudeDeg = latDeg,
                    longitudeDeg = lonDeg,
                    utcOffsetMinutes = tzOffsetMin
                )
                sun.sunriseMinutes to sun.sunsetMinutes
            }
            else -> prefs.dayStartMinutes to prefs.nightStartMinutes
        }
        return if (isNightTime(nowMin, dayStart, nightStart)) {
            LauncherPrefs.BG_BLACK
        } else {
            prefs.dayBgMode
        }
    }

    fun formatMinutes(minutes: Int): String {
        val norm = ((minutes % 1440) + 1440) % 1440
        return "%02d:%02d".format(norm / 60, norm % 60)
    }

    fun stepMinutes(currentMinutes: Int, deltaMinutes: Int): Int {
        val norm = ((currentMinutes + deltaMinutes) % 1440 + 1440) % 1440
        return norm
    }

    fun formatModeLabel(mode: String): String = when (mode) {
        LauncherPrefs.DAY_NIGHT_SCHEDULED -> "Horaire fixe"
        LauncherPrefs.DAY_NIGHT_SUN -> "Soleil (lever / coucher)"
        else -> "Désactivé"
    }
}
