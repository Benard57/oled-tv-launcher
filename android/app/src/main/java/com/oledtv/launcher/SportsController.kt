package com.oledtv.launcher

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Catalogue des championnats supportés par le widget Sports v3.0 (endpoints publics ESPN Site v2, sans clé API).
 */
enum class SportsLeague(
    val id: String,
    val badge: String,
    val label: String,
    val sportPath: String,
    val leagueSlug: String
) {
    UCL("ucl", "UCL", "Ligue des Champions", "soccer", "uefa.champions"),
    LIGUE_1("ligue1", "L1", "Ligue 1", "soccer", "fra.1"),
    NBA("nba", "NBA", "NBA", "basketball", "nba"),
    PREMIER_LEAGUE("epl", "PL", "Premier League", "soccer", "eng.1"),
    LA_LIGA("laliga", "LIGA", "La Liga", "soccer", "esp.1"),
    SERIE_A("seriea", "SA", "Serie A", "soccer", "ita.1"),
    BUNDESLIGA("bundesliga", "BUN", "Bundesliga", "soccer", "ger.1");

    fun scoreboardUrl(dateRange: String? = null): String {
        val base = "https://site.api.espn.com/apis/site/v2/sports/$sportPath/$leagueSlug/scoreboard"
        return if (!dateRange.isNullOrBlank()) "$base?dates=$dateRange" else base
    }

    companion object {
        fun fromId(id: String?): SportsLeague? =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }

        fun resolveSelected(ids: List<String>): List<SportsLeague> =
            ids.mapNotNull { fromId(it) }.distinct()
    }
}

enum class SportsMatchState {
    LIVE,
    UPCOMING,
    FINAL
}

data class SportsMatchItem(
    val leagueId: String,
    val leagueBadge: String,
    val homeAbbr: String,
    val awayAbbr: String,
    val homeScore: String,
    val awayScore: String,
    val state: SportsMatchState,
    val detail: String,
    val startEpochMs: Long
) {
    fun headlineText(): String = when (state) {
        SportsMatchState.UPCOMING -> "$homeAbbr vs $awayAbbr"
        else -> "$homeAbbr $homeScore – $awayScore $awayAbbr"
    }

    fun subtitleText(): String = when (state) {
        SportsMatchState.LIVE -> if (detail.isNotBlank()) "En direct · $detail" else "En direct"
        SportsMatchState.UPCOMING -> detail.ifBlank { "À venir" }
        SportsMatchState.FINAL -> if (detail.isNotBlank()) "Terminé · $detail" else "Terminé"
    }
}

object SportsRefreshPolicy {
    const val LIVE_FRESH_MS = 15L * 60L * 1000L
    const val IDLE_FRESH_MS = 30L * 60L * 1000L
    const val USABLE_MS = 24L * 60L * 60L * 1000L
    const val ERROR_BACKOFF_MS = 5L * 60L * 1000L

    fun shouldFetch(
        force: Boolean,
        hasCache: Boolean,
        hasLiveMatch: Boolean,
        cacheAgeMs: Long,
        failureAgeMs: Long?
    ): Boolean {
        if (force) return true
        val ttl = if (hasLiveMatch) LIVE_FRESH_MS else IDLE_FRESH_MS
        if (hasCache && cacheAgeMs in 0 until ttl) return false
        if (failureAgeMs != null && failureAgeMs in 0 until ERROR_BACKOFF_MS) return false
        return true
    }

    /** Sélectionne le match le plus pertinent d'une liste : LIVE > prochain UPCOMING > dernier FINAL. */
    fun pickHighlight(items: List<SportsMatchItem>, nowMs: Long): SportsMatchItem? {
        if (items.isEmpty()) return null
        items.firstOrNull { it.state == SportsMatchState.LIVE }?.let { return it }
        items.filter { it.state == SportsMatchState.UPCOMING && it.startEpochMs >= nowMs - 30 * 60 * 1000L }
            .minByOrNull { it.startEpochMs }
            ?.let { return it }
        return items.filter { it.state == SportsMatchState.FINAL }
            .maxByOrNull { it.startEpochMs }
            ?: items.first()
    }
}

/**
 * Parseur JSON pur (testable hors Android) pour les réponses scoreboard ESPN Site API v2
 * ainsi que la sérialisation du cache local.
 */
object SportsParser {

    fun parseEspnScoreboard(
        league: SportsLeague,
        jsonBody: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<SportsMatchItem> {
        val root = MiniJson.parseObject(jsonBody) ?: return emptyList()
        val events = root["events"] as? List<*> ?: return emptyList()
        val results = ArrayList<SportsMatchItem>(events.size)
        for (rawEv in events) {
            val ev = rawEv as? Map<*, *> ?: continue
            val comps = ev["competitions"] as? List<*> ?: continue
            val comp = comps.firstOrNull() as? Map<*, *> ?: continue
            val competitors = comp["competitors"] as? List<*> ?: continue
            if (competitors.size < 2) continue

            var homeObj: Map<*, *>? = null
            var awayObj: Map<*, *>? = null
            for (rawC in competitors) {
                val c = rawC as? Map<*, *> ?: continue
                when ((c["homeAway"] as? String)?.lowercase(Locale.US)) {
                    "home" -> homeObj = c
                    "away" -> awayObj = c
                }
            }
            if (homeObj == null || awayObj == null) {
                homeObj = competitors.getOrNull(0) as? Map<*, *>
                awayObj = competitors.getOrNull(1) as? Map<*, *>
            }
            if (homeObj == null || awayObj == null) continue

            val homeAbbr = extractTeamAbbr(homeObj)
            val awayAbbr = extractTeamAbbr(awayObj)
            val homeScore = (homeObj["score"]?.toString()?.trim()).orEmpty().ifEmpty { "0" }
            val awayScore = (awayObj["score"]?.toString()?.trim()).orEmpty().ifEmpty { "0" }

            val statusObj = (comp["status"] as? Map<*, *>) ?: (ev["status"] as? Map<*, *>)
            val statusType = statusObj?.get("type") as? Map<*, *>
            val rawState = (statusType?.get("state") as? String)?.lowercase(Locale.US) ?: "pre"
            val state = when (rawState) {
                "in" -> SportsMatchState.LIVE
                "post" -> SportsMatchState.FINAL
                else -> SportsMatchState.UPCOMING
            }

            val startMs = parseIsoDate((ev["date"] as? String).orEmpty()) ?: nowMs
            val shortDetail = (statusType?.get("shortDetail") as? String)?.trim().orEmpty()
            val detail = when (state) {
                SportsMatchState.LIVE -> shortDetail.ifBlank { (statusObj?.get("displayClock") as? String).orEmpty() }
                SportsMatchState.UPCOMING -> formatUpcomingTime(startMs, nowMs)
                SportsMatchState.FINAL -> shortDetail.ifBlank { "Score final" }
            }

            results.add(
                SportsMatchItem(
                    leagueId = league.id,
                    leagueBadge = league.badge,
                    homeAbbr = homeAbbr,
                    awayAbbr = awayAbbr,
                    homeScore = homeScore,
                    awayScore = awayScore,
                    state = state,
                    detail = detail,
                    startEpochMs = startMs
                )
            )
        }
        return results
    }

    private fun extractTeamAbbr(competitor: Map<*, *>): String {
        val team = competitor["team"] as? Map<*, *>
        val abbr = (team?.get("abbreviation") as? String)?.trim().orEmpty()
        if (abbr.isNotEmpty()) return abbr.take(4).uppercase(Locale.US)
        val shortName = (team?.get("shortDisplayName") as? String)?.trim().orEmpty()
        if (shortName.isNotEmpty()) return shortName.take(4).uppercase(Locale.US)
        return "EQP"
    }

    fun parseIsoDate(iso: String): Long? {
        if (iso.isBlank()) return null
        val patterns = arrayOf(
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
        )
        for (p in patterns) {
            val fmt = SimpleDateFormat(p, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed = runCatching { fmt.parse(iso)?.time }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun formatUpcomingTime(startMs: Long, nowMs: Long): String {
        val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
        val calMatch = Calendar.getInstance().apply { timeInMillis = startMs }
        val timeFmt = SimpleDateFormat("HH:mm", Locale.FRANCE)
        val timeStr = timeFmt.format(Date(startMs))
        val sameYear = calNow.get(Calendar.YEAR) == calMatch.get(Calendar.YEAR)
        val dayDiff = if (sameYear) {
            calMatch.get(Calendar.DAY_OF_YEAR) - calNow.get(Calendar.DAY_OF_YEAR)
        } else {
            2
        }
        return when (dayDiff) {
            0 -> "Auj. $timeStr"
            1 -> "Dem. $timeStr"
            else -> {
                val dayFmt = SimpleDateFormat("EEE HH:mm", Locale.FRANCE)
                dayFmt.format(Date(startMs)).replaceFirstChar { it.uppercase(Locale.FRANCE) }
            }
        }
    }

    fun encodeCache(items: List<SportsMatchItem>): String {
        val list = items.map { item ->
            mapOf(
                "leagueId" to item.leagueId,
                "leagueBadge" to item.leagueBadge,
                "homeAbbr" to item.homeAbbr,
                "awayAbbr" to item.awayAbbr,
                "homeScore" to item.homeScore,
                "awayScore" to item.awayScore,
                "state" to item.state.name,
                "detail" to item.detail,
                "startEpochMs" to item.startEpochMs
            )
        }
        return MiniJson.encode(mapOf("items" to list), indent = 0)
    }

    fun decodeCache(raw: String): List<SportsMatchItem> {
        val root = MiniJson.parseObject(raw) ?: return emptyList()
        val arr = root["items"] as? List<*> ?: return emptyList()
        val list = ArrayList<SportsMatchItem>(arr.size)
        for (rawItem in arr) {
            val obj = rawItem as? Map<*, *> ?: continue
            val state = runCatching { SportsMatchState.valueOf((obj["state"] as? String).orEmpty()) }
                .getOrDefault(SportsMatchState.UPCOMING)
            list.add(
                SportsMatchItem(
                    leagueId = (obj["leagueId"] as? String).orEmpty(),
                    leagueBadge = (obj["leagueBadge"] as? String).orEmpty(),
                    homeAbbr = (obj["homeAbbr"] as? String).orEmpty(),
                    awayAbbr = (obj["awayAbbr"] as? String).orEmpty(),
                    homeScore = (obj["homeScore"] as? String)?.ifBlank { "0" } ?: "0",
                    awayScore = (obj["awayScore"] as? String)?.ifBlank { "0" } ?: "0",
                    state = state,
                    detail = (obj["detail"] as? String).orEmpty(),
                    startEpochMs = (obj["startEpochMs"] as? Number)?.toLong() ?: 0L
                )
            )
        }
        return list
    }
}

/**
 * Contrôleur Sports léger : cache local JSON 15–30 min, zéro polling en veille / arrière-plan.
 */
class SportsController(
    context: Context,
    private val launcherPrefs: LauncherPrefs
) {
    companion object {
        private const val PREFS_NAME = "launcher_sports_cache_v3"
        private const val KEY_JSON = "items_json"
        private const val KEY_AT = "fetched_at_ms"
        private const val KEY_SIG = "leagues_sig"
        private const val TIMEOUT_MS = 7000
    }

    private val cachePrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    @Volatile
    private var lastFailureAtMs = 0L

    fun selectedLeagues(): List<SportsLeague> =
        SportsLeague.resolveSelected(launcherPrefs.selectedSportsLeagues)

    fun isEnabledAndConfigured(): Boolean =
        launcherPrefs.sportsWidgetEnabled && selectedLeagues().isNotEmpty()

    fun clearFailureBackoff() {
        lastFailureAtMs = 0L
    }

    fun getCachedHighlights(): List<SportsMatchItem> {
        val leagues = selectedLeagues()
        if (!launcherPrefs.sportsWidgetEnabled || leagues.isEmpty()) return emptyList()
        val sig = leagues.joinToString(",") { it.id }
        if (cachePrefs.getString(KEY_SIG, "") != sig) return emptyList()
        val at = cachePrefs.getLong(KEY_AT, 0L)
        if (at <= 0L || System.currentTimeMillis() - at > SportsRefreshPolicy.USABLE_MS) return emptyList()
        val raw = cachePrefs.getString(KEY_JSON, "") ?: return emptyList()
        return SportsParser.decodeCache(raw)
    }

    /**
     * À appeler uniquement sur thread de fond, lorsque l'accueil est actif (jamais en veille).
     */
    fun fetchIfNeeded(force: Boolean = false): List<SportsMatchItem> {
        val leagues = selectedLeagues()
        if (!launcherPrefs.sportsWidgetEnabled || leagues.isEmpty()) return emptyList()

        val now = System.currentTimeMillis()
        val cached = getCachedHighlights()
        val at = cachePrefs.getLong(KEY_AT, 0L)
        val cacheAgeMs = if (cached.isNotEmpty() && at > 0L) now - at else Long.MAX_VALUE
        val hasLive = cached.any { it.state == SportsMatchState.LIVE }
        val failureAgeMs = if (lastFailureAtMs > 0L) now - lastFailureAtMs else null

        if (!SportsRefreshPolicy.shouldFetch(
                force = force,
                hasCache = cached.isNotEmpty(),
                hasLiveMatch = hasLive,
                cacheAgeMs = cacheAgeMs,
                failureAgeMs = failureAgeMs
            )
        ) {
            return cached
        }

        val dateRange = buildDateWindow(now)
        val highlights = ArrayList<SportsMatchItem>(leagues.size)
        var anySuccess = false

        for (league in leagues) {
            val body = runCatching { fetchUrl(league.scoreboardUrl(dateRange)) }.getOrNull()
                ?: runCatching { fetchUrl(league.scoreboardUrl(null)) }.getOrNull()
            if (body != null) {
                anySuccess = true
                val parsed = SportsParser.parseEspnScoreboard(league, body, now)
                SportsRefreshPolicy.pickHighlight(parsed, now)?.let { highlights.add(it) }
            }
        }

        if (anySuccess) {
            lastFailureAtMs = 0L
            // Trier : LIVE en premier, puis UPCOMING le plus proche, puis FINAL le plus récent
            val sorted = highlights.sortedWith(
                compareBy<SportsMatchItem>(
                    {
                        when (it.state) {
                            SportsMatchState.LIVE -> 0
                            SportsMatchState.UPCOMING -> 1
                            SportsMatchState.FINAL -> 2
                        }
                    },
                    { if (it.state == SportsMatchState.FINAL) -it.startEpochMs else it.startEpochMs }
                )
            )
            saveCache(leagues.joinToString(",") { it.id }, sorted, now)
            return sorted
        }

        lastFailureAtMs = now
        return cached
    }

    private fun buildDateWindow(nowMs: Long): String {
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val start = Calendar.getInstance().apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, -1)
        }
        val end = Calendar.getInstance().apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, 4)
        }
        return "${fmt.format(start.time)}-${fmt.format(end.time)}"
    }

    private fun fetchUrl(endpoint: String): String? {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "OLED-TV-Launcher/3.0")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun saveCache(sig: String, items: List<SportsMatchItem>, nowMs: Long) {
        cachePrefs.edit()
            .putString(KEY_SIG, sig)
            .putString(KEY_JSON, SportsParser.encodeCache(items))
            .putLong(KEY_AT, nowMs)
            .apply()
    }
}
