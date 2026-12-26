package com.oledtv.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Règles pures (testables hors Android) pour la playlist d'ambiance saisonnière :
 * paliers de volume dédiés, courbe de gain perceptuelle, mode de lecture et sélection de piste.
 */
object AmbientMusicMath {
    val VOLUME_STEPS = intArrayOf(0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100)
    const val DEFAULT_VOLUME_PERCENT = 20

    const val MODE_SEQUENTIAL = "sequential"
    const val MODE_SHUFFLE = "shuffle"
    const val MODE_SINGLE = "single"

    const val CROSSFADE_DURATION_MS = 2400L
    const val MANUAL_CROSSFADE_DURATION_MS = 650L
    const val MIN_TRACK_DURATION_FOR_CROSSFADE_MS = 6000L

    const val SEASON_ALL = "all"
    const val SEASON_WINTER = "winter"
    const val SEASON_SPRING = "spring"
    const val SEASON_SUMMER = "summer"
    const val SEASON_AUTUMN = "autumn"

    enum class AutoStartDecision { START_NOW, RETRY_LATER, SKIP }

    val AUTO_START_RETRY_DELAYS_MS = longArrayOf(600L, 1500L, 3000L)
    const val FADE_IN_STEPS = 16
    const val FADE_IN_STEP_DELAY_MS = 50L

    fun nextAutoStartRetryDelayMs(attempt: Int): Long? =
        AUTO_START_RETRY_DELAYS_MS.getOrNull(attempt)

    fun evaluateAutoStart(
        enabled: Boolean,
        hostActive: Boolean,
        availableTrackCount: Int,
        userInitiated: Boolean,
        externalAudioPlaying: Boolean,
        retryAttempt: Int
    ): AutoStartDecision {
        if (!shouldPlay(enabled, hostActive, availableTrackCount)) {
            return AutoStartDecision.SKIP
        }
        if (!userInitiated && externalAudioPlaying) {
            return if (nextAutoStartRetryDelayMs(retryAttempt) != null) {
                AutoStartDecision.RETRY_LATER
            } else {
                AutoStartDecision.SKIP
            }
        }
        return AutoStartDecision.START_NOW
    }

    fun fadeInGain(targetGain: Float, step: Int, totalSteps: Int = FADE_IN_STEPS): Float {
        if (targetGain <= 0f || totalSteps <= 0) return 0f
        if (step >= totalSteps) return targetGain.coerceIn(0f, 1f)
        val p = (step.coerceAtLeast(0).toFloat() / totalSteps.toFloat()).coerceIn(0f, 1f)
        val eased = 1f - (1f - p) * (1f - p)
        return (targetGain * eased).coerceIn(0f, 1f)
    }

    val SEASON_SUBDIRS = listOf(SEASON_WINTER, SEASON_SPRING, SEASON_SUMMER, SEASON_AUTUMN)
    val SEASON_TAGS = listOf(SEASON_WINTER, SEASON_SPRING, SEASON_SUMMER, SEASON_AUTUMN, SEASON_ALL)

    data class SeasonalTrackSlot(
        val id: String,
        val title: String,
        val seasonTag: String,
        val matchKeywords: List<String>
    )

    val WINTER_RECOMMENDED_SLOTS = listOf(
        SeasonalTrackSlot(
            id = "winter:last_christmas",
            title = "Last Christmas",
            seasonTag = SEASON_WINTER,
            matchKeywords = listOf("last christmas", "last_christmas", "last-christmas")
        ),
        SeasonalTrackSlot(
            id = "winter:petit_papa_noel",
            title = "Petit Papa Noël",
            seasonTag = SEASON_WINTER,
            matchKeywords = listOf("petit papa noel", "petit papa noël", "petit_papa_noel", "petit-papa-noel")
        )
    )

    fun recommendedSlotsForSeason(season: Season): List<SeasonalTrackSlot> = when (season) {
        Season.WINTER -> WINTER_RECOMMENDED_SLOTS
        Season.SPRING, Season.SUMMER, Season.AUTUMN, Season.NONE -> emptyList()
    }

    fun normalizeSeasonTag(raw: String?): String {
        val clean = raw?.trim()?.lowercase().orEmpty()
        return if (clean in SEASON_TAGS) clean else SEASON_ALL
    }

    fun seasonTagFor(season: Season): String = when (season) {
        Season.WINTER -> SEASON_WINTER
        Season.SPRING -> SEASON_SPRING
        Season.SUMMER -> SEASON_SUMMER
        Season.AUTUMN -> SEASON_AUTUMN
        Season.NONE -> SEASON_ALL
    }

    fun seasonTagLabel(tag: String): String = when (normalizeSeasonTag(tag)) {
        SEASON_WINTER -> "Hiver"
        SEASON_SPRING -> "Printemps"
        SEASON_SUMMER -> "Été"
        SEASON_AUTUMN -> "Automne"
        else -> "Toutes saisons"
    }

    fun resolveActiveMusicSeason(effectMode: String, calendarSeason: Season): Season = when (effectMode) {
        LauncherPrefs.EFFECT_MODE_WINTER -> Season.WINTER
        LauncherPrefs.EFFECT_MODE_SPRING -> Season.SPRING
        LauncherPrefs.EFFECT_MODE_SUMMER -> Season.SUMMER
        LauncherPrefs.EFFECT_MODE_AUTUMN -> Season.AUTUMN
        else -> calendarSeason
    }

    fun trackMatchesSeason(
        trackSeasonTag: String,
        activeSeason: Season,
        autoSeasonalPlaylist: Boolean
    ): Boolean {
        if (!autoSeasonalPlaylist) return true
        val normalized = normalizeSeasonTag(trackSeasonTag)
        if (normalized == SEASON_ALL) return true
        return normalized == seasonTagFor(activeSeason)
    }

    private fun normalizeSearchText(raw: String): String = raw.lowercase()
        .replace('ë', 'e')
        .replace('é', 'e')
        .replace('è', 'e')
        .replace('ê', 'e')
        .replace('_', ' ')
        .replace('-', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()

    fun matchSlotTitle(fileNameOrTitle: String, seasonTag: String): String? {
        val normalizedSeason = normalizeSeasonTag(seasonTag)
        if (normalizedSeason != SEASON_WINTER && normalizedSeason != SEASON_ALL) return null
        val haystack = normalizeSearchText(fileNameOrTitle.substringBeforeLast('.'))
        return WINTER_RECOMMENDED_SLOTS.firstOrNull { slot ->
            slot.matchKeywords.any { kw -> haystack.contains(normalizeSearchText(kw)) }
        }?.title
    }

    fun missingSlotsForSeason(
        season: Season,
        trackTitlesAndFileNames: List<String>
    ): List<SeasonalTrackSlot> {
        val slots = recommendedSlotsForSeason(season)
        if (slots.isEmpty()) return emptyList()
        val normalizedHaystacks = trackTitlesAndFileNames.map { normalizeSearchText(it) }
        return slots.filter { slot ->
            slot.matchKeywords.none { kw ->
                val nkw = normalizeSearchText(kw)
                normalizedHaystacks.any { it.contains(nkw) }
            }
        }
    }

    val MODES = listOf(MODE_SEQUENTIAL, MODE_SHUFFLE, MODE_SINGLE)

    private val SUPPORTED_EXTENSIONS = setOf("ogg", "mp3", "m4a", "wav", "flac", "aac", "opus")

    fun normalizeMode(raw: String?): String =
        if (raw in MODES) raw!! else MODE_SEQUENTIAL

    fun modeLabel(mode: String): String = when (normalizeMode(mode)) {
        MODE_SHUFFLE -> "Aléatoire"
        MODE_SINGLE -> "Boucle piste"
        else -> "Enchaînement"
    }

    fun cycleMode(currentMode: String, delta: Int): String {
        val idx = MODES.indexOf(normalizeMode(currentMode)).coerceAtLeast(0)
        val next = ((idx + delta) % MODES.size + MODES.size) % MODES.size
        return MODES[next]
    }

    /** Retourne le palier valide le plus proche dans [VOLUME_STEPS]. */
    fun nearestStep(percent: Int): Int {
        var best = VOLUME_STEPS[0]
        var bestDist = abs(percent - best)
        for (step in VOLUME_STEPS) {
            val dist = abs(percent - step)
            if (dist < bestDist) {
                best = step
                bestDist = dist
            }
        }
        return best
    }

    /**
     * Déplace le volume d'un palier (-1 ou +1, par pas de 10 %).
     * - wrap = false (flèches ◀/▶) : borne entre 0 % (muet) et 100 % comme un slider.
     * - wrap = true (bouton OK) : boucle 0 % → 10 % → … → 100 % → 0 %.
     */
    fun stepVolume(currentPercent: Int, delta: Int, wrap: Boolean): Int {
        val nearest = nearestStep(currentPercent)
        val idx = VOLUME_STEPS.indexOf(nearest).coerceAtLeast(0)
        val nextIdx = if (wrap) {
            ((idx + delta) % VOLUME_STEPS.size + VOLUME_STEPS.size) % VOLUME_STEPS.size
        } else {
            (idx + delta).coerceIn(0, VOLUME_STEPS.lastIndex)
        }
        return VOLUME_STEPS[nextIdx]
    }

    /**
     * Convertit un pourcentage [0..100] en gain linéaire interne MediaPlayer [0f..1f]
     * selon une courbe perceptuelle douce (évite qu'un 20 % paraisse trop fort sur barre de son).
     */
    fun gainForPercent(percent: Int): Float {
        val clamped = percent.coerceIn(0, 100)
        if (clamped == 0) return 0f
        return (clamped / 100f).pow(1.5f).coerceIn(0f, 1f)
    }

    /**
     * Calcule l'index de la piste suivante selon le mode de lecture.
     * En mode aléatoire avec >= 2 pistes, évite de rejouer immédiatement la même piste.
     */
    fun nextTrackIndex(
        currentIndex: Int,
        totalTracks: Int,
        mode: String,
        rng: Random = Random.Default
    ): Int {
        if (totalTracks <= 1) return 0
        val safeCur = currentIndex.coerceIn(0, totalTracks - 1)
        return when (normalizeMode(mode)) {
            MODE_SINGLE -> safeCur
            MODE_SHUFFLE -> {
                val pick = rng.nextInt(totalTracks - 1)
                if (pick >= safeCur) pick + 1 else pick
            }
            else -> (safeCur + 1) % totalTracks
        }
    }

    /** Indique si la musique doit jouer dans l'état courant. */
    fun shouldPlay(
        enabled: Boolean,
        hostActive: Boolean,
        hasCustomAudio: Boolean,
        season: Season
    ): Boolean {
        if (!enabled || !hostActive) return false
        return hasCustomAudio || season == Season.WINTER
    }

    fun shouldPlay(
        enabled: Boolean,
        hostActive: Boolean,
        availableTrackCount: Int
    ): Boolean = enabled && hostActive && availableTrackCount > 0

    /**
     * Calcule la courbe de fondu enchaîné à puissance constante (equal-power) pour une progression [0f..1f].
     * Retourne Pair(multiplicateurSortant, multiplicateurEntrant).
     */
    fun equalPowerFade(progress: Float): Pair<Float, Float> {
        val p = progress.coerceIn(0f, 1f)
        val angle = p * (PI / 2.0)
        val outGain = cos(angle).toFloat().coerceIn(0f, 1f)
        val inGain = sin(angle).toFloat().coerceIn(0f, 1f)
        return outGain to inGain
    }

    /**
     * Calcule dans combien de millisecondes déclencher le fondu enchaîné avant la fin de la piste.
     * Retourne null si la piste est trop courte pour un crossfade propre.
     */
    fun crossfadeTriggerDelayMs(
        durationMs: Int,
        positionMs: Int,
        crossfadeMs: Long = CROSSFADE_DURATION_MS
    ): Long? {
        if (durationMs < MIN_TRACK_DURATION_FOR_CROSSFADE_MS) return null
        val safePos = positionMs.coerceAtLeast(0)
        if (safePos >= durationMs) return null
        val triggerAt = (durationMs.toLong() - crossfadeMs).coerceAtLeast(0L)
        return (triggerAt - safePos.toLong()).coerceAtLeast(0L)
    }

    fun isSupportedAudioFileName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext.isNotEmpty() && ext in SUPPORTED_EXTENSIONS
    }

    fun formatTrackTitleFromFileName(fileName: String): String {
        val base = fileName.substringBeforeLast('.')
            .removePrefix("ambient_")
            .replace('_', ' ')
            .replace('-', ' ')
            .trim()
        if (base.isEmpty()) return fileName
        return base.split(Regex("\\s+")).joinToString(" ") { word ->
            word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }
}

/**
 * Règles pures (testables hors Android) pour le réglage du volume multimédia système
 * (`AudioManager.STREAM_MUSIC`) contrôlant Spotify, les applis musicales et la TV.
 */
object SystemVolumeMath {

    fun stepSizeForMax(maxVolume: Int): Int {
        if (maxVolume <= 0) return 1
        return if (maxVolume <= 25) 1 else (maxVolume / 20).coerceAtLeast(1)
    }

    fun percentFromStream(currentVolume: Int, maxVolume: Int, isMuted: Boolean = false): Int {
        if (isMuted || maxVolume <= 0 || currentVolume <= 0) return 0
        val ratio = (currentVolume.coerceIn(0, maxVolume) * 100f) / maxVolume.toFloat()
        return kotlin.math.round(ratio).toInt().coerceIn(0, 100)
    }

    fun stepStreamVolume(
        currentVolume: Int,
        maxVolume: Int,
        delta: Int,
        wrap: Boolean
    ): Int {
        if (maxVolume <= 0) return 0
        val safeCur = currentVolume.coerceIn(0, maxVolume)
        val step = stepSizeForMax(maxVolume)
        return when {
            delta > 0 -> {
                if (safeCur >= maxVolume) {
                    if (wrap) 0 else maxVolume
                } else {
                    (safeCur + step).coerceAtMost(maxVolume)
                }
            }
            delta < 0 -> {
                if (safeCur <= 0) {
                    if (wrap) maxVolume else 0
                } else {
                    (safeCur - step).coerceAtLeast(0)
                }
            }
            else -> safeCur
        }
    }

    fun formatVolumeLabel(currentVolume: Int, maxVolume: Int, isMuted: Boolean = false): String {
        val pct = percentFromStream(currentVolume, maxVolume, isMuted)
        return if (pct == 0) "0 % (Muet)" else "$pct %"
    }

    fun arrowBounds(currentVolume: Int, maxVolume: Int, isMuted: Boolean = false): Pair<Boolean, Boolean> {
        if (maxVolume <= 0) return false to false
        val effective = if (isMuted) 0 else currentVolume.coerceIn(0, maxVolume)
        return (effective > 0) to (effective < maxVolume)
    }
}

/**
 * Contrôleur audio léger basé sur [MediaPlayer] avec gestion complète de playlist :
 * - Plusieurs pistes intégrées (Jingle Bells, Douce Nuit, We Wish You…) + pistes importées ou déposées dans le dossier Music de l'app
 * - Modes : Enchaînement, Aléatoire, Boucle piste
 * - Joue uniquement au premier plan (onResume → play, onPause → pause immédiate, onStop → release)
 * - Gain interne indépendant du volume global de la TV
 */
class AmbientMusicController(
    private val context: Context,
    private val prefs: LauncherPrefs
) {

    data class PlaylistTrack(
        val id: String,
        val title: String,
        val isCustom: Boolean,
        val rawResId: Int? = null,
        val file: File? = null,
        val seasonTag: String = AmbientMusicMath.SEASON_ALL
    )

    data class LocalAudioCandidate(
        val displayName: String,
        val sourceLabel: String,
        val uri: Uri? = null,
        val file: File? = null
    )

    companion object {
        private const val FADE_IN_DURATION_MS = 850L
        private const val MAX_CUSTOM_AUDIO_BYTES = 50L * 1024L * 1024L
        private const val TV_STUBS_PACKAGE = "com.android.tv.frameworkpackagestubs"

        fun builtInTracksForSeason(season: Season): List<PlaylistTrack> = when (season) {
            Season.WINTER -> listOf(
                PlaylistTrack(
                    id = "raw:jingle_bells",
                    title = "Jingle Bells",
                    isCustom = false,
                    rawResId = R.raw.ambient_christmas,
                    seasonTag = AmbientMusicMath.SEASON_WINTER
                ),
                PlaylistTrack(
                    id = "raw:silent_night",
                    title = "Douce Nuit",
                    isCustom = false,
                    rawResId = R.raw.ambient_silent_night,
                    seasonTag = AmbientMusicMath.SEASON_WINTER
                ),
                PlaylistTrack(
                    id = "raw:we_wish_you",
                    title = "We Wish You a Merry Christmas",
                    isCustom = false,
                    rawResId = R.raw.ambient_we_wish_you,
                    seasonTag = AmbientMusicMath.SEASON_WINTER
                )
            )
            // Saisons prêtes à accueillir des pistes dédiées (importées ou futures ressources légères .ogg)
            Season.SPRING -> emptyList()
            Season.SUMMER -> emptyList()
            Season.AUTUMN -> emptyList()
            Season.NONE -> emptyList()
        }

        fun allBuiltInTracks(): List<PlaylistTrack> =
            builtInTracksForSeason(Season.WINTER) +
                builtInTracksForSeason(Season.SPRING) +
                builtInTracksForSeason(Season.SUMMER) +
                builtInTracksForSeason(Season.AUTUMN)

        fun hasRealDocumentPicker(context: Context): Boolean {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "audio/*"
            }
            val matches = runCatching {
                context.packageManager.queryIntentActivities(intent, 0)
            }.getOrDefault(emptyList())
            return matches.any { info ->
                val pkg = info.activityInfo?.packageName.orEmpty()
                pkg.isNotEmpty() && pkg != TV_STUBS_PACKAGE
            }
        }

        /** Dossier dédié de l'app (toujours accessible sans permission runtime, pratique via adb push / USB). */
        fun appMusicDirectory(context: Context): File? =
            context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.apply {
                if (!exists()) runCatching { mkdirs() }
            }

        /**
         * Scanne les fichiers audio accessibles sur le stockage de la TV.
         */
        fun scanTvStorageAudio(context: Context): List<LocalAudioCandidate> {
            val results = ArrayList<LocalAudioCandidate>()
            val seenPaths = HashSet<String>()

            fun addFileIfValid(file: File, label: String) {
                if (!file.isFile || !file.canRead()) return
                val len = file.length()
                if (len <= 0L || len > MAX_CUSTOM_AUDIO_BYTES) return
                if (!AmbientMusicMath.isSupportedAudioFileName(file.name)) return
                val key = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                if (seenPaths.add(key)) {
                    results.add(
                        LocalAudioCandidate(
                            displayName = file.name,
                            sourceLabel = label,
                            file = file
                        )
                    )
                }
            }

            appMusicDirectory(context)?.listFiles()?.forEach { f ->
                addFileIfValid(f, "Dossier du launcher")
            }

            runCatching {
                val hasRelPath = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                val projection = if (hasRelPath) {
                    arrayOf(
                        MediaStore.Audio.Media._ID,
                        MediaStore.Audio.Media.DISPLAY_NAME,
                        MediaStore.Audio.Media.SIZE,
                        MediaStore.Audio.Media.RELATIVE_PATH
                    )
                } else {
                    arrayOf(
                        MediaStore.Audio.Media._ID,
                        MediaStore.Audio.Media.DISPLAY_NAME,
                        MediaStore.Audio.Media.SIZE
                    )
                }
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    "${MediaStore.Audio.Media.DISPLAY_NAME} ASC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                    val relCol = if (hasRelPath) {
                        cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                    } else {
                        -1
                    }
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameCol) ?: continue
                        val size = cursor.getLong(sizeCol)
                        if (size <= 0L || size > MAX_CUSTOM_AUDIO_BYTES) continue
                        if (!AmbientMusicMath.isSupportedAudioFileName(name)) continue
                        val id = cursor.getLong(idCol)
                        val rel = if (relCol >= 0) cursor.getString(relCol).orEmpty().trim('/') else ""
                        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                        val dedupKey = "ms:${rel.lowercase()}/${name.lowercase()}"
                        if (seenPaths.add(dedupKey)) {
                            results.add(
                                LocalAudioCandidate(
                                    displayName = name,
                                    sourceLabel = if (rel.isNotEmpty()) rel else "Stockage TV",
                                    uri = uri
                                )
                            )
                        }
                    }
                }
            }

            val stdDirs = listOf(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC) to "Music",
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) to "Download"
            )
            for ((dir, label) in stdDirs) {
                runCatching {
                    dir?.listFiles()?.forEach { f -> addFileIfValid(f, label) }
                }
            }

            return results.sortedBy { it.displayName.lowercase() }
        }

        /**
         * Importe un fichier audio dans la playlist interne du launcher et retourne la piste ajoutée.
         */
        fun importCustomAudio(
            context: Context,
            prefs: LauncherPrefs,
            uri: Uri? = null,
            file: File? = null,
            fallbackName: String? = null,
            seasonTag: String = AmbientMusicMath.SEASON_ALL
        ): Result<PlaylistTrack> = runCatching {
            val resolvedName = fallbackName
                ?: file?.name
                ?: uri?.let { queryDisplayName(context, it) }
                ?: "musique_perso.ogg"

            val safeExt = resolvedName.substringAfterLast('.', "ogg").lowercase()
                .takeIf { it in setOf("ogg", "mp3", "m4a", "wav", "flac", "aac", "opus") }
                ?: "ogg"
            val cleanBase = resolvedName.substringBeforeLast('.')
                .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
                .trim()
                .take(48)
                .ifEmpty { "piste_${System.currentTimeMillis()}" }

            val tmpFile = File(context.cacheDir, "incoming_audio.tmp")
            try {
                val inputStream = when {
                    file != null -> FileInputStream(file)
                    uri != null -> context.contentResolver.openInputStream(uri)
                        ?: throw IllegalArgumentException("Fichier audio illisible")
                    else -> throw IllegalArgumentException("Aucune source audio")
                }

                inputStream.use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_CUSTOM_AUDIO_BYTES) {
                                throw IllegalArgumentException("Fichier trop volumineux (max 50 Mo)")
                            }
                            output.write(buf, 0, n)
                        }
                        if (total <= 0L) {
                            throw IllegalArgumentException("Fichier audio vide")
                        }
                    }
                }

                validateAudioFile(tmpFile)

                val normalizedSeason = AmbientMusicMath.normalizeSeasonTag(seasonTag)
                val playlistDir = prefs.ambientPlaylistDir(context, normalizedSeason)
                val dest = File(playlistDir, "$cleanBase.$safeExt")
                if (dest.exists()) dest.delete()
                if (!tmpFile.renameTo(dest)) {
                    tmpFile.copyTo(dest, overwrite = true)
                    tmpFile.delete()
                }
                prefs.customAudioDisplayName = resolvedName
                val trackId = if (normalizedSeason == AmbientMusicMath.SEASON_ALL) {
                    "playlist:${dest.name}"
                } else {
                    "playlist:$normalizedSeason:${dest.name}"
                }
                prefs.ambientMusicTrackId = trackId
                val formattedTitle = AmbientMusicMath.matchSlotTitle(dest.name, normalizedSeason)
                    ?: AmbientMusicMath.formatTrackTitleFromFileName(dest.name)
                PlaylistTrack(
                    id = trackId,
                    title = formattedTitle,
                    isCustom = true,
                    file = dest,
                    seasonTag = normalizedSeason
                )
            } catch (t: Throwable) {
                tmpFile.delete()
                throw t
            }
        }

        private fun validateAudioFile(file: File) {
            val probe = MediaPlayer()
            try {
                probe.setDataSource(file.absolutePath)
                probe.prepare()
                if (probe.duration <= 0) {
                    throw IllegalArgumentException("Durée audio invalide")
                }
            } finally {
                runCatching { probe.release() }
            }
        }

        private fun queryDisplayName(context: Context, uri: Uri): String? {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = c.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
            }
            return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        }
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var preparingPlayer: MediaPlayer? = null
    private var preparingSourceKey: String? = null
    private var outgoingPlayer: MediaPlayer? = null
    private var hostActive = false
    private var currentSourceKey: String? = null
    private var savedPositionMs = 0
    private var fadeAnimator: ValueAnimator? = null
    private var autoStartRetryAttempt = 0
    private var fadeInStep = 0
    private var fadeInTargetPlayer: MediaPlayer? = null
    private var suppressedBySpotify = false
    private val rng = Random(System.nanoTime())

    private fun isLocalPlaybackSuppressed(): Boolean =
        SpotifyAuthMath.shouldSuppressLocalMusic(prefs.audioSource, suppressedBySpotify)

    fun setSuppressedBySpotify(suppressed: Boolean) {
        if (suppressedBySpotify == suppressed) {
            if (isLocalPlaybackSuppressed()) {
                cancelAutoStartRetry()
                pausePlayback()
            }
            return
        }
        suppressedBySpotify = suppressed
        if (isLocalPlaybackSuppressed()) {
            cancelAutoStartRetry()
            releasePreparingPlayer()
            pausePlayback()
        } else {
            syncPlayback(userInitiated = false)
        }
    }

    private val crossfadeRunnable = Runnable {
        beginAutomaticCrossfade()
    }

    private val autoStartRetryRunnable = Runnable {
        if (hostActive && prefs.ambientMusicEnabled && !isLocalPlaybackSuppressed()) {
            syncPlayback(userInitiated = false)
        }
    }

    private val fadeInRunnable = object : Runnable {
        override fun run() {
            val targetMp = fadeInTargetPlayer ?: return
            if (!hostActive || mediaPlayer !== targetMp) {
                fadeInTargetPlayer = null
                return
            }
            fadeInStep++
            val targetGain = AmbientMusicMath.gainForPercent(prefs.ambientMusicVolumePercent)
            val gain = AmbientMusicMath.fadeInGain(targetGain, fadeInStep, AmbientMusicMath.FADE_IN_STEPS)
            runCatching { targetMp.setVolume(gain, gain) }
            if (fadeInStep < AmbientMusicMath.FADE_IN_STEPS) {
                mainHandler.postDelayed(this, AmbientMusicMath.FADE_IN_STEP_DELAY_MS)
            } else {
                fadeInTargetPlayer = null
            }
        }
    }

    var onTrackChangedListener: ((PlaylistTrack?) -> Unit)? = null

    fun activeSeason(): Season =
        AmbientMusicMath.resolveActiveMusicSeason(prefs.seasonalEffectMode, SeasonalCatalog.currentSeason())

    /**
     * Retourne la playlist filtrée selon la saison active (si [autoSeasonal] est actif) :
     * 1. Pistes saisonnières intégrées (en hiver : Jingle Bells, Douce Nuit, We Wish You…)
     * 2. Pistes importées dans filesDir/ambient_playlist/ (racine = toutes saisons, sous-dossiers = par saison)
     * 3. Fichiers audio déposés directement dans le dossier Music de l'app (adb push / USB)
     */
    fun availableTracks(
        season: Season = activeSeason(),
        autoSeasonal: Boolean = prefs.ambientMusicAutoSeasonal
    ): List<PlaylistTrack> {
        val list = ArrayList<PlaylistTrack>()
        if (autoSeasonal) {
            list.addAll(builtInTracksForSeason(season))
        } else {
            list.addAll(allBuiltInTracks())
        }

        val seenFiles = HashSet<String>()
        val playlistDir = File(context.filesDir, LauncherPrefs.AMBIENT_PLAYLIST_DIR)
        fun scanPlaylistFolder(dir: File, tag: String) {
            if (!dir.isDirectory) return
            dir.listFiles()
                ?.filter { it.isFile && it.length() > 0L && AmbientMusicMath.isSupportedAudioFileName(it.name) }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { f ->
                    if (!AmbientMusicMath.trackMatchesSeason(tag, season, autoSeasonal)) return@forEach
                    val dedupKey = "$tag:${f.name.lowercase()}"
                    if (seenFiles.add(dedupKey)) {
                        val id = if (tag == AmbientMusicMath.SEASON_ALL) {
                            "playlist:${f.name}"
                        } else {
                            "playlist:$tag:${f.name}"
                        }
                        val title = AmbientMusicMath.matchSlotTitle(f.name, tag)
                            ?: AmbientMusicMath.formatTrackTitleFromFileName(f.name)
                        list.add(
                            PlaylistTrack(
                                id = id,
                                title = title,
                                isCustom = true,
                                file = f,
                                seasonTag = tag
                            )
                        )
                    }
                }
        }

        for (seasonSubdir in AmbientMusicMath.SEASON_SUBDIRS) {
            scanPlaylistFolder(File(playlistDir, seasonSubdir), seasonSubdir)
        }
        scanPlaylistFolder(playlistDir, AmbientMusicMath.SEASON_ALL)

        // Compatibilité avec le fichier unique v1.3/v1.4-init si présent
        val legacy = prefs.customAudioFile(context)
        if (legacy.isFile && legacy.length() > 0L && seenFiles.isEmpty()) {
            list.add(
                PlaylistTrack(
                    id = "legacy:custom",
                    title = prefs.customAudioDisplayName
                        ?.let { AmbientMusicMath.formatTrackTitleFromFileName(it) }
                        ?: "Musique personnalisée",
                    isCustom = true,
                    file = legacy,
                    seasonTag = AmbientMusicMath.SEASON_ALL
                )
            )
        }

        // Détection automatique des pistes déposées dans /sdcard/Android/data/<pkg>/files/Music (+ sous-dossiers saisonniers)
        appMusicDirectory(context)?.let { extRoot ->
            fun scanExtFolder(dir: File, tag: String) {
                if (!dir.isDirectory) return
                dir.listFiles()
                    ?.filter { it.isFile && it.length() > 0L && AmbientMusicMath.isSupportedAudioFileName(it.name) }
                    ?.sortedBy { it.name.lowercase() }
                    ?.forEach { f ->
                        if (!AmbientMusicMath.trackMatchesSeason(tag, season, autoSeasonal)) return@forEach
                        val dedupKey = "$tag:${f.name.lowercase()}"
                        if (seenFiles.add(dedupKey)) {
                            val title = AmbientMusicMath.matchSlotTitle(f.name, tag)
                                ?: AmbientMusicMath.formatTrackTitleFromFileName(f.name)
                            list.add(
                                PlaylistTrack(
                                    id = if (tag == AmbientMusicMath.SEASON_ALL) "ext:${f.name}" else "ext:$tag:${f.name}",
                                    title = title,
                                    isCustom = true,
                                    file = f,
                                    seasonTag = tag
                                )
                            )
                        }
                    }
            }
            for (seasonSubdir in AmbientMusicMath.SEASON_SUBDIRS) {
                scanExtFolder(File(extRoot, seasonSubdir), seasonSubdir)
            }
            scanExtFolder(extRoot, AmbientMusicMath.SEASON_ALL)
        }

        return list
    }

    fun allTracks(): List<PlaylistTrack> =
        availableTracks(season = activeSeason(), autoSeasonal = false)

    fun missingSlotsForSeason(season: Season): List<AmbientMusicMath.SeasonalTrackSlot> {
        val names = allTracks().flatMap { listOfNotNull(it.title, it.file?.name) }
        return AmbientMusicMath.missingSlotsForSeason(season, names)
    }

    fun missingSlotsForActiveSeason(): List<AmbientMusicMath.SeasonalTrackSlot> =
        missingSlotsForSeason(activeSeason())

    fun currentTrack(season: Season = activeSeason()): PlaylistTrack? {
        val tracks = availableTracks(season)
        if (tracks.isEmpty()) return null
        val savedId = prefs.ambientMusicTrackId
        return tracks.firstOrNull { it.id == savedId } ?: tracks.first()
    }

    fun selectTrackByDelta(delta: Int): PlaylistTrack? {
        val tracks = availableTracks()
        if (tracks.isEmpty()) return null
        val cur = currentTrack()
        val idx = tracks.indexOfFirst { it.id == cur?.id }.coerceAtLeast(0)
        val nextIdx = ((idx + delta) % tracks.size + tracks.size) % tracks.size
        val next = tracks[nextIdx]
        prefs.ambientMusicTrackId = next.id
        savedPositionMs = 0
        refreshFromPrefs(userInitiated = true)
        return next
    }

    fun selectTrack(trackId: String) {
        prefs.ambientMusicTrackId = trackId
        savedPositionMs = 0
        refreshFromPrefs(userInitiated = true)
    }

    fun startIfEligible() {
        if (!hostActive || !prefs.ambientMusicEnabled || isLocalPlaybackSuppressed()) return
        val isPlaying = runCatching { mediaPlayer?.isPlaying == true }.getOrDefault(false)
        if (!isPlaying && preparingPlayer == null) {
            syncPlayback(userInitiated = false)
        }
    }

    fun onHostWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) {
            startIfEligible()
        }
    }

    fun onHostResume() {
        hostActive = true
        autoStartRetryAttempt = 0
        cancelAutoStartRetry()
        syncPlayback(userInitiated = false)
    }

    fun onHostPause() {
        hostActive = false
        cancelAutoStartRetry()
        releasePreparingPlayer()
        pausePlayback()
    }

    fun onHostStop() {
        hostActive = false
        cancelAutoStartRetry()
        releasePlayer(savePosition = true)
    }

    fun onHostDestroy() {
        hostActive = false
        cancelAutoStartRetry()
        releasePlayer(savePosition = false)
    }

    fun refreshFromPrefs(userInitiated: Boolean = true) {
        syncPlayback(userInitiated = userInitiated)
    }

    fun applyVolumeNow() {
        val mp = mediaPlayer ?: return
        val gain = AmbientMusicMath.gainForPercent(prefs.ambientMusicVolumePercent)
        // Si un crossfade est en cours, le listener d'animation relit déjà le volume cible en direct.
        if (fadeAnimator?.isRunning == true && outgoingPlayer != null) return
        cancelFade()
        runCatching { mp.setVolume(gain, gain) }
    }

    fun activeTrackSubtitle(): String {
        val season = activeSeason()
        val tracks = availableTracks(season)
        val cur = currentTrack(season) ?: return SeasonalCatalog.ambientAudioLabel(season)
        val modeLabel = AmbientMusicMath.modeLabel(prefs.ambientMusicMode)
        return if (tracks.size > 1) {
            "${cur.title} · $modeLabel (${tracks.size} pistes)"
        } else {
            cur.title
        }
    }

    private fun trackSourceKey(track: PlaylistTrack): String = when {
        track.rawResId != null -> "raw:${track.rawResId}:${prefs.ambientMusicMode}"
        track.file != null -> "file:${track.file.absolutePath}:${track.file.lastModified()}:${prefs.ambientMusicMode}"
        else -> track.id
    }

    private fun syncPlayback(userInitiated: Boolean) {
        if (isLocalPlaybackSuppressed()) {
            cancelAutoStartRetry()
            releasePreparingPlayer()
            pausePlayback()
            return
        }
        val season = activeSeason()
        val tracks = availableTracks(season)
        if (!AmbientMusicMath.shouldPlay(prefs.ambientMusicEnabled, hostActive, tracks.size)) {
            cancelAutoStartRetry()
            releasePlayer(savePosition = false)
            return
        }

        val track = currentTrack(season) ?: run {
            cancelAutoStartRetry()
            releasePlayer(savePosition = false)
            return
        }
        val sourceKey = trackSourceKey(track)

        if (currentSourceKey != null && currentSourceKey != sourceKey) {
            // Si seul le mode de lecture a changé sur la même piste, ajuste isLooping et le timer de crossfade à chaud sans couper !
            val sameTrack = currentSourceKey?.substringBeforeLast(':') == sourceKey.substringBeforeLast(':')
            if (sameTrack && mediaPlayer != null) {
                currentSourceKey = sourceKey
                configureLoopAndCompletion(mediaPlayer!!, tracks)
                scheduleCrossfadeIfNeeded(mediaPlayer!!, tracks)
                applyVolumeNow()
                return
            }
            val prevActive = mediaPlayer
            if (userInitiated && prevActive != null && runCatching { prevActive.isPlaying }.getOrDefault(false)) {
                val created = createPreparedPlayer(track, tracks)
                if (created != null) {
                    crossfadeToPlayer(
                        incoming = created,
                        incomingSourceKey = sourceKey,
                        incomingTrack = track,
                        tracks = tracks,
                        durationMs = AmbientMusicMath.MANUAL_CROSSFADE_DURATION_MS
                    )
                    return
                }
            }
            releasePlayer(savePosition = false)
            savedPositionMs = 0
        }

        val existing = mediaPlayer
        if (existing != null && currentSourceKey == sourceKey) {
            if (runCatching { existing.isPlaying }.getOrDefault(false)) {
                cancelAutoStartRetry()
                autoStartRetryAttempt = 0
                if (userInitiated) {
                    applyVolumeNow()
                }
                return
            }
            val decision = AmbientMusicMath.evaluateAutoStart(
                enabled = prefs.ambientMusicEnabled,
                hostActive = hostActive,
                availableTrackCount = tracks.size,
                userInitiated = userInitiated,
                externalAudioPlaying = isExternalAudioPlaying(),
                retryAttempt = autoStartRetryAttempt
            )
            when (decision) {
                AmbientMusicMath.AutoStartDecision.SKIP -> return
                AmbientMusicMath.AutoStartDecision.RETRY_LATER -> {
                    scheduleAutoStartRetry()
                    return
                }
                AmbientMusicMath.AutoStartDecision.START_NOW -> {
                    cancelAutoStartRetry()
                    autoStartRetryAttempt = 0
                    startWithFadeIn(existing, tracks)
                    return
                }
            }
        }

        if (preparingPlayer != null && preparingSourceKey == sourceKey) {
            return
        }

        val decision = AmbientMusicMath.evaluateAutoStart(
            enabled = prefs.ambientMusicEnabled,
            hostActive = hostActive,
            availableTrackCount = tracks.size,
            userInitiated = userInitiated,
            externalAudioPlaying = isExternalAudioPlaying(),
            retryAttempt = autoStartRetryAttempt
        )
        when (decision) {
            AmbientMusicMath.AutoStartDecision.SKIP -> return
            AmbientMusicMath.AutoStartDecision.RETRY_LATER -> {
                scheduleAutoStartRetry()
                return
            }
            AmbientMusicMath.AutoStartDecision.START_NOW -> {
                cancelAutoStartRetry()
                autoStartRetryAttempt = 0
            }
        }

        preparePlayerAsync(track, tracks, sourceKey)
    }

    private fun cancelAutoStartRetry() {
        mainHandler.removeCallbacks(autoStartRetryRunnable)
    }

    private fun scheduleAutoStartRetry() {
        cancelAutoStartRetry()
        val delayMs = AmbientMusicMath.nextAutoStartRetryDelayMs(autoStartRetryAttempt) ?: return
        autoStartRetryAttempt++
        mainHandler.postDelayed(autoStartRetryRunnable, delayMs)
    }

    private fun releasePreparingPlayer() {
        val prep = preparingPlayer ?: return
        preparingPlayer = null
        preparingSourceKey = null
        runCatching { prep.release() }
    }

    private fun preparePlayerAsync(
        track: PlaylistTrack,
        tracks: List<PlaylistTrack>,
        sourceKey: String
    ) {
        releasePreparingPlayer()
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            when {
                track.rawResId != null -> {
                    context.resources.openRawResourceFd(track.rawResId).use { afd ->
                        mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    }
                }
                track.file != null -> {
                    mp.setDataSource(track.file.absolutePath)
                }
                else -> {
                    mp.release()
                    return
                }
            }
            mp.setVolume(0f, 0f)
            mp.setOnErrorListener { failed, _, _ ->
                when {
                    failed === outgoingPlayer -> releaseOutgoingPlayer()
                    failed === preparingPlayer -> releasePreparingPlayer()
                    failed === mediaPlayer -> releasePlayer(savePosition = false)
                }
                true
            }
            configureLoopAndCompletion(mp, tracks)
            preparingPlayer = mp
            preparingSourceKey = sourceKey
            mp.setOnPreparedListener { prepared ->
                if (!hostActive || !prefs.ambientMusicEnabled || isLocalPlaybackSuppressed() || preparingPlayer !== prepared) {
                    if (preparingPlayer === prepared) {
                        preparingPlayer = null
                        preparingSourceKey = null
                    }
                    runCatching { prepared.release() }
                    return@setOnPreparedListener
                }
                preparingPlayer = null
                preparingSourceKey = null
                mediaPlayer = prepared
                currentSourceKey = sourceKey
                if (savedPositionMs > 0) {
                    runCatching {
                        val dur = prepared.duration
                        if (dur > 2000 && savedPositionMs < dur - 1500) {
                            prepared.seekTo(savedPositionMs)
                        } else {
                            savedPositionMs = 0
                        }
                    }
                }
                startWithFadeIn(prepared, tracks)
                onTrackChangedListener?.invoke(track)
            }
            mp.prepareAsync()
        } catch (_: Throwable) {
            if (preparingPlayer === mp) {
                preparingPlayer = null
                preparingSourceKey = null
            }
            runCatching { mp.release() }
        }
    }

    private fun configureLoopAndCompletion(mp: MediaPlayer, tracks: List<PlaylistTrack>) {
        val shouldLoopSingle = prefs.ambientMusicMode == AmbientMusicMath.MODE_SINGLE || tracks.size <= 1
        mp.isLooping = shouldLoopSingle
        mp.setOnCompletionListener { completed ->
            // Ignore la fin d'une piste sortante déjà remplacée par un crossfade ou en boucle native
            if (completed !== mediaPlayer || shouldLoopSingle) return@setOnCompletionListener
            if (!hostActive || !prefs.ambientMusicEnabled || isLocalPlaybackSuppressed()) return@setOnCompletionListener
            val latestTracks = availableTracks()
            if (latestTracks.isEmpty()) return@setOnCompletionListener
            val curId = prefs.ambientMusicTrackId
            val curIdx = latestTracks.indexOfFirst { it.id == curId }.coerceAtLeast(0)
            val nextIdx = AmbientMusicMath.nextTrackIndex(curIdx, latestTracks.size, prefs.ambientMusicMode, rng)
            prefs.ambientMusicTrackId = latestTracks[nextIdx].id
            savedPositionMs = 0
            releasePlayer(savePosition = false)
            syncPlayback(userInitiated = true)
        }
    }

    private fun scheduleCrossfadeIfNeeded(mp: MediaPlayer, tracks: List<PlaylistTrack>) {
        cancelScheduledCrossfade()
        val shouldLoopSingle = prefs.ambientMusicMode == AmbientMusicMath.MODE_SINGLE || tracks.size <= 1
        if (shouldLoopSingle || !hostActive || !prefs.ambientMusicEnabled) return
        val duration = runCatching { mp.duration }.getOrDefault(0)
        val position = runCatching { mp.currentPosition }.getOrDefault(0)
        val delayMs = AmbientMusicMath.crossfadeTriggerDelayMs(
            durationMs = duration,
            positionMs = position,
            crossfadeMs = AmbientMusicMath.CROSSFADE_DURATION_MS
        ) ?: return
        mainHandler.postDelayed(crossfadeRunnable, delayMs)
    }

    private fun cancelScheduledCrossfade() {
        mainHandler.removeCallbacks(crossfadeRunnable)
    }

    private fun beginAutomaticCrossfade() {
        if (!hostActive || !prefs.ambientMusicEnabled || isLocalPlaybackSuppressed()) return
        val currentMp = mediaPlayer ?: return
        if (!runCatching { currentMp.isPlaying }.getOrDefault(false)) return
        val tracks = availableTracks()
        if (tracks.size <= 1 || prefs.ambientMusicMode == AmbientMusicMath.MODE_SINGLE) return

        val curId = prefs.ambientMusicTrackId
        val curIdx = tracks.indexOfFirst { it.id == curId }.coerceAtLeast(0)
        val nextIdx = AmbientMusicMath.nextTrackIndex(curIdx, tracks.size, prefs.ambientMusicMode, rng)
        val nextTrack = tracks[nextIdx]

        val nextMp = createPreparedPlayer(nextTrack, tracks) ?: return
        prefs.ambientMusicTrackId = nextTrack.id
        savedPositionMs = 0
        crossfadeToPlayer(
            incoming = nextMp,
            incomingSourceKey = trackSourceKey(nextTrack),
            incomingTrack = nextTrack,
            tracks = tracks,
            durationMs = AmbientMusicMath.CROSSFADE_DURATION_MS
        )
    }

    private fun crossfadeToPlayer(
        incoming: MediaPlayer,
        incomingSourceKey: String,
        incomingTrack: PlaylistTrack,
        tracks: List<PlaylistTrack>,
        durationMs: Long
    ) {
        cancelScheduledCrossfade()
        cancelFade()
        releaseOutgoingPlayer()

        val outgoing = mediaPlayer
        outgoingPlayer = outgoing
        mediaPlayer = incoming
        currentSourceKey = incomingSourceKey
        savedPositionMs = 0

        runCatching {
            incoming.setVolume(0f, 0f)
            incoming.start()
        }.onFailure {
            runCatching { incoming.release() }
            mediaPlayer = outgoing
            outgoingPlayer = null
            return
        }

        scheduleCrossfadeIfNeeded(incoming, tracks)
        onTrackChangedListener?.invoke(incomingTrack)

        fadeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            addUpdateListener { anim ->
                if (!hostActive) return@addUpdateListener
                val p = anim.animatedValue as Float
                val targetGain = AmbientMusicMath.gainForPercent(prefs.ambientMusicVolumePercent)
                val (outMult, inMult) = AmbientMusicMath.equalPowerFade(p)
                if (mediaPlayer === incoming) {
                    val inGain = targetGain * inMult
                    runCatching { incoming.setVolume(inGain, inGain) }
                }
                if (outgoing != null && outgoingPlayer === outgoing) {
                    val outGain = targetGain * outMult
                    runCatching { outgoing.setVolume(outGain, outGain) }
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    if (outgoingPlayer === outgoing) {
                        releaseOutgoingPlayer()
                    }
                    if (mediaPlayer === incoming && hostActive) {
                        val finalGain = AmbientMusicMath.gainForPercent(prefs.ambientMusicVolumePercent)
                        runCatching { incoming.setVolume(finalGain, finalGain) }
                    }
                }
            })
            start()
        }
    }

    private fun isExternalAudioPlaying(): Boolean {
        val ourPlaying = runCatching { mediaPlayer?.isPlaying == true }.getOrDefault(false)
        if (ourPlaying) return false
        return runCatching { audioManager?.isMusicActive == true }.getOrDefault(false)
    }

    private fun createPreparedPlayer(track: PlaylistTrack, tracks: List<PlaylistTrack>): MediaPlayer? {
        val mp = MediaPlayer()
        return try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            when {
                track.rawResId != null -> {
                    context.resources.openRawResourceFd(track.rawResId).use { afd ->
                        mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    }
                }
                track.file != null -> {
                    mp.setDataSource(track.file.absolutePath)
                }
                else -> {
                    mp.release()
                    return null
                }
            }
            mp.setVolume(0f, 0f)
            mp.setOnErrorListener { failed, _, _ ->
                if (failed === outgoingPlayer) {
                    releaseOutgoingPlayer()
                } else if (failed === mediaPlayer) {
                    releasePlayer(savePosition = false)
                }
                true
            }
            configureLoopAndCompletion(mp, tracks)
            mp.prepare()
            mp
        } catch (_: Throwable) {
            runCatching { mp.release() }
            null
        }
    }

    private fun startWithFadeIn(mp: MediaPlayer, tracks: List<PlaylistTrack>) {
        cancelFade()
        releaseOutgoingPlayer()
        runCatching {
            mp.setVolume(0f, 0f)
            mp.start()
        }.onFailure {
            releasePlayer(savePosition = false)
            return
        }

        scheduleCrossfadeIfNeeded(mp, tracks)

        val targetGain = AmbientMusicMath.gainForPercent(prefs.ambientMusicVolumePercent)
        if (targetGain <= 0f) return
        fadeInTargetPlayer = mp
        fadeInStep = 0
        mainHandler.postDelayed(fadeInRunnable, AmbientMusicMath.FADE_IN_STEP_DELAY_MS)
    }

    private fun pausePlayback() {
        cancelScheduledCrossfade()
        cancelFade()
        releaseOutgoingPlayer()
        val mp = mediaPlayer ?: return
        runCatching {
            if (mp.isPlaying) {
                savedPositionMs = mp.currentPosition
                mp.setVolume(0f, 0f)
                mp.pause()
            }
        }
    }

    private fun releaseOutgoingPlayer() {
        val out = outgoingPlayer ?: return
        outgoingPlayer = null
        runCatching {
            if (out.isPlaying) out.stop()
        }
        runCatching { out.release() }
    }

    private fun releasePlayer(savePosition: Boolean) {
        cancelScheduledCrossfade()
        cancelFade()
        releasePreparingPlayer()
        releaseOutgoingPlayer()
        val mp = mediaPlayer
        mediaPlayer = null
        currentSourceKey = null
        if (mp != null) {
            runCatching {
                if (savePosition && mp.isPlaying) {
                    savedPositionMs = mp.currentPosition
                }
                if (mp.isPlaying) {
                    mp.stop()
                }
            }
            runCatching { mp.release() }
        }
        if (!savePosition) {
            savedPositionMs = 0
        }
    }

    private fun cancelFade() {
        mainHandler.removeCallbacks(fadeInRunnable)
        fadeInTargetPlayer = null
        fadeInStep = 0
        fadeAnimator?.cancel()
        fadeAnimator = null
    }
}
