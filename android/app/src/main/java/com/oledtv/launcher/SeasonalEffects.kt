package com.oledtv.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

enum class Season {
    NONE,
    SPRING,
    SUMMER,
    AUTUMN,
    WINTER
}

enum class WeatherVisualKind {
    NONE,
    RAIN,
    SNOW,
    MIST
}

/**
 * Cible mutable pré-allouée décrivant le rectangle écran d'une tuile pouvant accumuler de la neige.
 */
class SnowTileTarget {
    var left: Float = 0f
    var top: Float = 0f
    var right: Float = 0f
    var bottom: Float = 0f
    var cornerRadius: Float = 0f
    var seed: Int = 0
}

interface SeasonalEffect {
    fun init(width: Int, height: Int, density: Float)
    fun update(
        dtSeconds: Float,
        width: Int,
        height: Int,
        tileTargets: Array<SnowTileTarget> = emptyArray(),
        tileCount: Int = 0
    )
    fun draw(
        canvas: Canvas,
        tileTargets: Array<SnowTileTarget> = emptyArray(),
        tileCount: Int = 0
    )
    fun resetFromTop(width: Int, height: Int) {}
    fun release() {}
}

object SnowAccumulationMath {
    const val TAU_SECONDS = 150f
    const val MAX_PEAK_DP = 7.5f
    const val MAX_OVERHANG_DP = 2.4f

    /**
     * Progression monotone bornée dans [0, 1] :
     * - 0.0 (0 dp) au lancement (t = 0 s),
     * - ~0.33 (~2.5 dp) après 1 min,
     * - ~0.55 (~4.1 dp) après 2 min,
     * - ~0.86 (~6.5 dp) après 5 min,
     * - plafonnée strictement à 1.0 (7.5 dp max).
     */
    fun computeProgress(elapsedSeconds: Float, landingBonus: Float = 0f): Float {
        if (elapsedSeconds <= 0f && landingBonus <= 0f) return 0f
        val timeCurve = 1f - exp((-elapsedSeconds.coerceAtLeast(0f) / TAU_SECONDS).toDouble()).toFloat()
        return (timeCurve + landingBonus.coerceIn(0f, 0.14f)).coerceIn(0f, 1f)
    }

    /** Hauteur maximale du tas de neige (en dp) à un instant donné. */
    fun peakHeightDp(elapsedSeconds: Float, landingBonus: Float = 0f): Float =
        MAX_PEAK_DP * computeProgress(elapsedSeconds, landingBonus)

    /**
     * Enveloppe normalisée [0..1] d'un tas de neige organique le long du bord supérieur d'une tuile.
     * S'affine naturellement à 0 aux deux extrémités arrondies (t = 0 et t = 1).
     */
    fun driftProfile(t: Float, seed: Int): Float {
        val u = t.coerceIn(0f, 1f)
        val edgeEnvelope = sin(u * PI).toFloat().coerceAtLeast(0f)
        val p1 = ((seed * 1.37f) % (2f * PI.toFloat()))
        val p2 = ((seed * 2.91f) % (2f * PI.toFloat()))
        val mound = 0.68f +
            0.20f * sin((u * 2f * PI + p1).toDouble()).toFloat() +
            0.12f * sin((u * 4f * PI + p2).toDouble()).toFloat()
        return (edgeEnvelope * mound).coerceIn(0f, 1f)
    }
}

/**
 * Profil de rendu hivernal dérivé du score GPU (0..9) de [DevicePerfScorer].
 * - Score <= 4/9 : mode Hiver Léger (~1/3 des flocons, redessin ~24-30 FPS, sprites pré-rendus sans tas de neige Path).
 * - Score >= 5/9 : rendu hivernal complet actuel.
 */
data class WinterRenderProfile(
    val lightMode: Boolean,
    val winterFlakeCount: Int,
    val weatherSnowFlakeCount: Int,
    val frameIntervalMs: Long,
    val drawTileSnowCaps: Boolean,
    val simplifyTiles: Boolean = lightMode,
    val snowOnlyOnPureBackground: Boolean = lightMode
)

object SeasonalPerfProfile {
    const val LOW_GPU_SCORE_THRESHOLD = 4
    const val FULL_WINTER_FLAKE_COUNT = 58
    const val LIGHT_WINTER_FLAKE_COUNT = 20
    const val FULL_WEATHER_SNOW_FLAKE_COUNT = 34
    const val LIGHT_WEATHER_SNOW_FLAKE_COUNT = 12
    const val FULL_FRAME_INTERVAL_MS = 16L
    const val LIGHT_FRAME_INTERVAL_MS = 36L

    val FULL_WINTER_PROFILE = WinterRenderProfile(
        lightMode = false,
        winterFlakeCount = FULL_WINTER_FLAKE_COUNT,
        weatherSnowFlakeCount = FULL_WEATHER_SNOW_FLAKE_COUNT,
        frameIntervalMs = FULL_FRAME_INTERVAL_MS,
        drawTileSnowCaps = true,
        simplifyTiles = false,
        snowOnlyOnPureBackground = false
    )

    val LIGHT_WINTER_PROFILE = WinterRenderProfile(
        lightMode = true,
        winterFlakeCount = LIGHT_WINTER_FLAKE_COUNT,
        weatherSnowFlakeCount = LIGHT_WEATHER_SNOW_FLAKE_COUNT,
        frameIntervalMs = LIGHT_FRAME_INTERVAL_MS,
        drawTileSnowCaps = false,
        simplifyTiles = true,
        snowOnlyOnPureBackground = true
    )

    fun isLowGpuScore(gpuScore: Int): Boolean = gpuScore <= LOW_GPU_SCORE_THRESHOLD

    fun resolveWinterProfile(gpuScore: Int): WinterRenderProfile =
        if (isLowGpuScore(gpuScore)) LIGHT_WINTER_PROFILE else FULL_WINTER_PROFILE

    /**
     * Détermine si la couche décor (flocons/guirlandes) doit être rendue à l'instant T :
     * - Si [snowOnlyOnPureBg] est actif (automatique quand score GPU <= 4/9), les flocons ne s'affichent
     *   que sur le fond pur / mode ambiant et sont coupés dès que les tuiles sont visibles (zéro overdraw).
     */
    fun shouldRenderOverlay(
        effectsEnabled: Boolean,
        performanceMode: Boolean,
        snowOnlyOnPureBg: Boolean,
        pureBackgroundActive: Boolean
    ): Boolean {
        if (!effectsEnabled || performanceMode) return false
        return !snowOnlyOnPureBg || pureBackgroundActive
    }
}

object SeasonalCatalog {

    /**
     * Retourne la saison météorologique active pour une date donnée :
     * - Hiver : décembre, janvier, février
     * - Printemps : mars, avril, mai
     * - Été : juin, juillet, août
     * - Automne : septembre, octobre, novembre
     */
    fun currentSeason(calendar: Calendar = Calendar.getInstance()): Season {
        return when (calendar.get(Calendar.MONTH)) {
            Calendar.DECEMBER, Calendar.JANUARY, Calendar.FEBRUARY -> Season.WINTER
            Calendar.MARCH, Calendar.APRIL, Calendar.MAY -> Season.SPRING
            Calendar.JUNE, Calendar.JULY, Calendar.AUGUST -> Season.SUMMER
            Calendar.SEPTEMBER, Calendar.OCTOBER, Calendar.NOVEMBER -> Season.AUTUMN
            else -> Season.NONE
        }
    }

    /** Convertit un code météo WMO (Open-Meteo) en effet visuel ultra-léger. */
    fun resolveWeatherVisual(weatherCode: Int?): WeatherVisualKind = when (weatherCode) {
        null -> WeatherVisualKind.NONE
        in 45..48 -> WeatherVisualKind.MIST
        in 51..67, in 80..84, in 95..99 -> WeatherVisualKind.RAIN
        in 71..77, in 85..86 -> WeatherVisualKind.SNOW
        else -> WeatherVisualKind.NONE
    }

    /**
     * Détermine la clé d'effet active en combinant le mode Performance, le mode choisi,
     * la saison courante et le dernier code météo Open-Meteo en cache.
     */
    fun resolveActiveEffectKey(
        effectMode: String,
        performanceMode: Boolean,
        calendar: Calendar = Calendar.getInstance(),
        liveWeatherCode: Int? = null
    ): String {
        if (performanceMode || effectMode == LauncherPrefs.EFFECT_MODE_OFF) return "none"
        return when (effectMode) {
            LauncherPrefs.EFFECT_MODE_WEATHER_LIVE -> when (resolveWeatherVisual(liveWeatherCode)) {
                WeatherVisualKind.RAIN -> "weather:rain"
                WeatherVisualKind.SNOW -> "weather:snow"
                WeatherVisualKind.MIST -> "weather:mist"
                WeatherVisualKind.NONE -> "none"
            }
            LauncherPrefs.EFFECT_MODE_WINTER -> "season:winter"
            LauncherPrefs.EFFECT_MODE_SPRING -> "season:spring"
            LauncherPrefs.EFFECT_MODE_SUMMER -> "season:summer"
            LauncherPrefs.EFFECT_MODE_AUTUMN -> "season:autumn"
            else -> when (currentSeason(calendar)) {
                Season.WINTER -> "season:winter"
                Season.SPRING -> "season:spring"
                Season.SUMMER -> "season:summer"
                Season.AUTUMN -> "season:autumn"
                Season.NONE -> "none"
            }
        }
    }

    fun createEffectForKey(
        effectKey: String,
        gpuPerfScore: Int = DevicePerfScorer.MAX_SCORE
    ): SeasonalEffect? {
        val winterProfile = SeasonalPerfProfile.resolveWinterProfile(gpuPerfScore)
        return when (effectKey) {
            "season:winter" -> WinterSnowEffect(
                flakeCount = winterProfile.winterFlakeCount,
                lightMode = winterProfile.lightMode
            )
            "season:spring" -> SpringBlossomEffect()
            "season:summer" -> SummerFirefliesEffect()
            "season:autumn" -> AutumnLeavesEffect()
            "weather:rain" -> LiveRainEffect()
            "weather:mist" -> LiveMistEffect()
            "weather:snow" -> WinterSnowEffect(
                flakeCount = winterProfile.weatherSnowFlakeCount,
                lightMode = winterProfile.lightMode
            ).apply { garlandEnabled = false }
            else -> null
        }
    }

    fun createEffect(season: Season): SeasonalEffect? = when (season) {
        Season.WINTER -> WinterSnowEffect()
        Season.SPRING -> SpringBlossomEffect()
        Season.SUMMER -> SummerFirefliesEffect()
        Season.AUTUMN -> AutumnLeavesEffect()
        Season.NONE -> null
    }

    fun effectModeLabel(mode: String): String = when (mode) {
        LauncherPrefs.EFFECT_MODE_WEATHER_LIVE -> "Météo live"
        LauncherPrefs.EFFECT_MODE_WINTER -> "Hiver (neige)"
        LauncherPrefs.EFFECT_MODE_SPRING -> "Printemps (fleurs)"
        LauncherPrefs.EFFECT_MODE_SUMMER -> "Été (lucioles)"
        LauncherPrefs.EFFECT_MODE_AUTUMN -> "Automne (feuilles)"
        LauncherPrefs.EFFECT_MODE_OFF -> "Désactivés"
        else -> "Auto (${label(currentSeason())})"
    }

    fun cycleEffectMode(current: String, delta: Int): String {
        val modes = LauncherPrefs.EFFECT_MODES
        val idx = modes.indexOf(current).coerceAtLeast(0)
        val next = ((idx + delta) % modes.size + modes.size) % modes.size
        return modes[next]
    }

    fun label(season: Season): String = when (season) {
        Season.WINTER -> "Hiver"
        Season.SPRING -> "Printemps"
        Season.SUMMER -> "Été"
        Season.AUTUMN -> "Automne"
        Season.NONE -> "Aucun"
    }

    fun ambientAudioRes(season: Season): Int? = when (season) {
        Season.WINTER -> R.raw.ambient_christmas
        Season.SPRING, Season.SUMMER, Season.AUTUMN, Season.NONE -> null
    }

    fun ambientAudioLabel(season: Season): String = when (season) {
        Season.WINTER -> "Jingle Bells · hiver"
        Season.SPRING, Season.SUMMER, Season.AUTUMN, Season.NONE -> "Pistes personnalisées"
    }
}

/**
 * Neige réaliste multi-couches en cristaux géométriques à 6 branches (3 variantes pré-rendues,
 * rotations douces, parallaxe, vent lent) avec accumulation progressive sur les tuiles (0 -> 7.5dp).
 * Zéro allocation par frame.
 */
class WinterSnowEffect(
    val flakeCount: Int = SeasonalPerfProfile.FULL_WINTER_FLAKE_COUNT,
    val lightMode: Boolean = false,
    private val rng: Random = Random(System.nanoTime())
) : SeasonalEffect {

    private val x = FloatArray(flakeCount)
    private val y = FloatArray(flakeCount)
    private val depth = FloatArray(flakeCount)
    private val radius = FloatArray(flakeCount)
    private val speedY = FloatArray(flakeCount)
    private val driftAmp = FloatArray(flakeCount)
    private val driftSpeed = FloatArray(flakeCount)
    private val phase = FloatArray(flakeCount)
    private val rotation = FloatArray(flakeCount)
    private val rotSpeed = FloatArray(flakeCount)
    private val alpha = IntArray(flakeCount)
    private val variant = IntArray(flakeCount)

    private var density = 1f
    private var initialized = false
    private var elapsed = 0f
    private var landingBonus = 0f
    private var lastWidth = 0f
    var garlandEnabled: Boolean = true

    // Guirlande lumineuse fine le long du bord supérieur (sprites pré-rendus, zéro allocation par frame)
    private val garlandWirePath = Path()
    private var garlandWireBuiltWidth = -1f
    private var garlandWireBuiltDensity = -1f
    private val garlandSwags = 4
    private val garlandBulbsPerSwag = 5
    private val garlandBulbCount = garlandSwags * garlandBulbsPerSwag
    private val garlandBulbX = FloatArray(garlandBulbCount)
    private val garlandBulbY = FloatArray(garlandBulbCount)
    private val bulbDstRect = RectF()
    private val garlandWirePaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(74, 214, 224, 240)
            strokeCap = Paint.Cap.ROUND
        }
    }
    private val garlandSpritePaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }
    private val garlandPalette = intArrayOf(
        0xF4F5F7, // blanc pur doux
        0xD4DAE4, // gris argenté clair
        0xE4ECF8, // blanc givré neutre
        0xB8C2D4  // gris bleuté discret
    )
    private val garlandBulbBitmaps = arrayOfNulls<Bitmap>(garlandPalette.size)

    // 3 sprites de cristaux géométriques à 6 branches pré-rendus (zéro point/rond flou)
    private var crystalFineBitmap: Bitmap? = null
    private var crystalHexStarBitmap: Bitmap? = null
    private var crystalDendriteBitmap: Bitmap? = null

    private val spritePaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }
    private val fallbackArmPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = 0xFFF4F8FF.toInt()
        }
    }
    private val capShadowPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(72, 6, 14, 30)
        }
    }
    private val capBodyPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFEAF2FF.toInt()
        }
    }
    private val capHighlightPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFFFFFFF.toInt()
        }
    }

    private val snowPath = Path()
    private val highlightPath = Path()

    override fun init(width: Int, height: Int, density: Float) {
        if (width <= 0 || height <= 0) return
        this.density = density
        val w = width.toFloat()
        val h = height.toFloat()
        lastWidth = w
        if (!initialized) {
            for (i in 0 until flakeCount) {
                resetFlake(i, w, h, randomY = true)
            }
            initialized = true
        }
        if (crystalFineBitmap == null || crystalFineBitmap?.isRecycled == true) {
            buildCrystalSprites()
        }
        if (garlandBulbBitmaps[0] == null || garlandBulbBitmaps[0]?.isRecycled == true) {
            buildGarlandBulbSprites()
        }
    }

    override fun resetFromTop(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        lastWidth = w
        elapsed = 0f
        landingBonus = 0f
        for (i in 0 until flakeCount) {
            resetFlake(i, w, h, randomY = false)
            y[i] = -(rng.nextFloat() * h * 0.65f + 14f * density)
        }
        initialized = true
    }

    override fun release() {
        releaseCrystalSprites()
        releaseGarlandBulbSprites()
        garlandWireBuiltWidth = -1f
        garlandWireBuiltDensity = -1f
    }

    private fun releaseCrystalSprites() {
        crystalFineBitmap?.recycle()
        crystalFineBitmap = null
        crystalHexStarBitmap?.recycle()
        crystalHexStarBitmap = null
        crystalDendriteBitmap?.recycle()
        crystalDendriteBitmap = null
    }

    private fun releaseGarlandBulbSprites() {
        for (i in garlandBulbBitmaps.indices) {
            garlandBulbBitmaps[i]?.recycle()
            garlandBulbBitmaps[i] = null
        }
    }

    private fun buildCrystalSprites() {
        releaseCrystalSprites()
        if (lightMode) {
            crystalFineBitmap = renderCrystalSprite(size = 28, crystalKind = 0)
            crystalHexStarBitmap = renderCrystalSprite(size = 36, crystalKind = 1)
            crystalDendriteBitmap = renderCrystalSprite(size = 44, crystalKind = 2)
        } else {
            crystalFineBitmap = renderCrystalSprite(size = 40, crystalKind = 0)
            crystalHexStarBitmap = renderCrystalSprite(size = 52, crystalKind = 1)
            crystalDendriteBitmap = renderCrystalSprite(size = 64, crystalKind = 2)
        }
    }

    private fun buildGarlandBulbSprites() {
        releaseGarlandBulbSprites()
        val spriteSize = if (lightMode) 28 else 36
        for (i in garlandPalette.indices) {
            garlandBulbBitmaps[i] = renderGarlandBulbSprite(spriteSize, garlandPalette[i])
        }
    }

    /**
     * Pré-rend une seule fois le halo lumineux + cœur d'une ampoule de guirlande dans un petit
     * Bitmap ARGB_8888 (aucun RadialGradient, BlurMaskFilter ni drawCircle dans onDraw()).
     */
    private fun renderGarlandBulbSprite(size: Int, rgb: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val c = size / 2f
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val bl = rgb and 0xFF

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                c, c, c,
                intArrayOf(
                    Color.argb(245, r, g, bl),
                    Color.argb(196, r, g, bl),
                    Color.argb(92, r, g, bl),
                    Color.argb(30, r, g, bl),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.19f, 0.45f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(c, c, c, haloPaint)

        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(235, r, g, bl)
        }
        canvas.drawCircle(c, c, c * 0.19f, corePaint)
        return bmp
    }

    /**
     * Génère un cristal de neige géométrique à 6 branches ultra net :
     * - crystalKind 0 : cristal fin 6 branches + chevrons simples (plan lointain),
     * - crystalKind 1 : cristal étoile avec cœur hexagonal + chevrons symétriques (plan moyen),
     * - crystalKind 2 : dendrite complète avec cœur hexagonal + doubles chevrons (premier plan).
     */
    private fun renderCrystalSprite(size: Int, crystalKind: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val c = size / 2f
        val armLen = c * 0.84f

        // Halo glacé très discret au cœur (laisse les 6 branches parfaitement découpées)
        val glowRadius = c * 0.48f
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                c, c, glowRadius,
                intArrayOf(
                    Color.argb(95, 255, 255, 255),
                    Color.argb(28, 214, 234, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(c, c, glowRadius, glowPaint)

        val mainStroke = when (crystalKind) {
            0 -> size * 0.058f
            1 -> size * 0.052f
            else -> size * 0.048f
        }
        val twigStroke = mainStroke * 0.72f

        val armPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(248, 250, 253, 255)
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = mainStroke
        }
        val twigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(226, 232, 244, 255)
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = twigStroke
        }

        // Cœur hexagonal géométrique pour les styles 1 et 2
        if (crystalKind >= 1) {
            val hexPath = Path()
            val hexR = armLen * (if (crystalKind == 1) 0.32f else 0.28f)
            for (k in 0 until 6) {
                val a = k * (PI / 3.0)
                val hx = c + cos(a).toFloat() * hexR
                val hy = c + sin(a).toFloat() * hexR
                if (k == 0) hexPath.moveTo(hx, hy) else hexPath.lineTo(hx, hy)
            }
            hexPath.close()
            canvas.drawPath(hexPath, twigPaint)
        }

        // 6 branches principales + chevrons symétriques
        for (k in 0 until 6) {
            val angle = k * (PI / 3.0)
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()

            canvas.drawLine(c, c, c + cosA * armLen, c + sinA * armLen, armPaint)

            // Premier jeu de chevrons
            val b1Pos = when (crystalKind) {
                0 -> 0.58f
                1 -> 0.62f
                else -> 0.46f
            }
            val b1Len = armLen * when (crystalKind) {
                0 -> 0.28f
                1 -> 0.30f
                else -> 0.30f
            }
            drawChevronPair(canvas, c, cosA, sinA, angle, armLen * b1Pos, b1Len, twigPaint)

            // Second jeu de chevrons fins près de l'extrémité pour la dendrite détaillée
            if (crystalKind == 2) {
                drawChevronPair(
                    canvas, c, cosA, sinA, angle,
                    armLen * 0.72f,
                    armLen * 0.22f,
                    twigPaint
                )
            }
        }

        // Point cristallin net au centre
        val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(c, c, mainStroke * 0.85f, centerPaint)
        return bmp
    }

    private fun drawChevronPair(
        canvas: Canvas,
        center: Float,
        cosA: Float,
        sinA: Float,
        angle: Double,
        dist: Float,
        len: Float,
        paint: Paint
    ) {
        val bx = center + cosA * dist
        val by = center + sinA * dist
        val spread = 0.62 // ~35.5° de chaque côté de la branche
        val aLeft = angle - spread
        val aRight = angle + spread
        canvas.drawLine(
            bx, by,
            bx + cos(aLeft).toFloat() * len,
            by + sin(aLeft).toFloat() * len,
            paint
        )
        canvas.drawLine(
            bx, by,
            bx + cos(aRight).toFloat() * len,
            by + sin(aRight).toFloat() * len,
            paint
        )
    }

    private fun resetFlake(i: Int, w: Float, h: Float, randomY: Boolean) {
        // 3 strates parallaxe : ~38% loin (cristal fin), ~38% moyen (étoile hexagonale), ~24% proche (dendrite)
        val layerRoll = rng.nextFloat()
        val d: Float
        val spriteKind: Int
        when {
            layerRoll < 0.38f -> {
                d = rng.nextFloat() * 0.34f
                spriteKind = 0
            }
            layerRoll < 0.76f -> {
                d = 0.34f + rng.nextFloat() * 0.40f
                spriteKind = 1
            }
            else -> {
                d = 0.74f + rng.nextFloat() * 0.26f
                spriteKind = 2
            }
        }
        depth[i] = d
        variant[i] = spriteKind
        x[i] = rng.nextFloat() * w
        y[i] = if (randomY) rng.nextFloat() * h else -rng.nextFloat() * 38f * density - 14f * density
        // Rayons dimensionnés pour que les 6 branches soient reconnaissables à l'œil nu à toute profondeur
        radius[i] = (3.2f + d * 6.8f) * density
        speedY[i] = (11f + d * 36f) * density
        driftAmp[i] = (7f + d * 20f) * density
        driftSpeed[i] = 0.28f + rng.nextFloat() * 0.50f
        phase[i] = rng.nextFloat() * (2f * PI.toFloat())
        rotation[i] = rng.nextFloat() * 360f
        val dir = if (rng.nextBoolean()) 1f else -1f
        rotSpeed[i] = dir * (10f + rng.nextFloat() * 18f + d * 12f)
        alpha[i] = (54 + (d * 156f).toInt()).coerceIn(48, 212)
    }

    override fun update(
        dtSeconds: Float,
        width: Int,
        height: Int,
        tileTargets: Array<SnowTileTarget>,
        tileCount: Int
    ) {
        if (!initialized || width <= 0 || height <= 0) return
        elapsed += dtSeconds
        val w = width.toFloat()
        val h = height.toFloat()
        val margin = 24f * density

        // Brise hivernale lente et naturelle
        val globalWind = (
            sin((elapsed * 0.17f).toDouble()).toFloat() * 8.5f +
                sin((elapsed * 0.43f).toDouble()).toFloat() * 3.2f
            ) * density

        for (i in 0 until flakeCount) {
            val prevY = y[i]
            val d = depth[i]
            y[i] += speedY[i] * dtSeconds
            x[i] += globalWind * (0.35f + d * 0.85f) * dtSeconds
            rotation[i] = (rotation[i] + rotSpeed[i] * dtSeconds) % 360f

            if (x[i] < -margin) x[i] += w + margin * 2f
            else if (x[i] > w + margin) x[i] -= w + margin * 2f

            // Certains flocons de couche moyenne/avant se posent sur le bord supérieur des tuiles (mode complet uniquement)
            if (!lightMode && tileCount > 0 && d >= 0.30f) {
                val drawX = computeFlakeDrawX(i)
                var settled = false
                for (t in 0 until tileCount) {
                    val tile = tileTargets[t]
                    val inset = tile.cornerRadius * 0.4f
                    if (drawX >= tile.left + inset &&
                        drawX <= tile.right - inset &&
                        prevY <= tile.top + 3f * density &&
                        y[i] >= tile.top - 1f * density
                    ) {
                        if (rng.nextFloat() < 0.35f) {
                            landingBonus = (landingBonus + 0.0016f).coerceAtMost(0.14f)
                            resetFlake(i, w, h, randomY = false)
                            settled = true
                            break
                        }
                    }
                }
                if (settled) continue
            }

            if (y[i] > h + margin) {
                resetFlake(i, w, h, randomY = false)
            }
        }
    }

    private fun computeFlakeDrawX(i: Int): Float {
        val t1 = elapsed * driftSpeed[i] + phase[i]
        val sway = sin(t1.toDouble()).toFloat() * driftAmp[i] +
            sin((t1 * 1.73f + phase[i]).toDouble()).toFloat() * (driftAmp[i] * 0.30f)
        return x[i] + sway
    }

    override fun draw(canvas: Canvas, tileTargets: Array<SnowTileTarget>, tileCount: Int) {
        if (!initialized) return

        // 0. Guirlande lumineuse hivernale fine et douce le long du bord supérieur (optionnelle)
        if (garlandEnabled && lastWidth > 0f) {
            drawTopGarland(canvas, lastWidth)
        }

        // 1. Accumulation progressive de neige (0dp au lancement -> 7.5dp max) sur le haut des tuiles (mode complet)
        if (!lightMode && tileCount > 0) {
            drawTileSnowCaps(canvas, tileTargets, tileCount)
        }

        // 2. Flocons géométriques à 6 branches en parallaxe + rotation douce
        for (i in 0 until flakeCount) {
            val drawX = computeFlakeDrawX(i)
            val drawY = y[i]
            val r = radius[i]
            val a = alpha[i]

            val sprite = when (variant[i]) {
                0 -> crystalFineBitmap
                1 -> crystalHexStarBitmap
                else -> crystalDendriteBitmap
            }
            if (sprite != null && !sprite.isRecycled) {
                spritePaint.alpha = a
                val scale = (r * 2f) / sprite.width.toFloat()
                canvas.save()
                canvas.translate(drawX, drawY)
                canvas.rotate(rotation[i])
                canvas.scale(scale, scale)
                canvas.drawBitmap(sprite, -sprite.width / 2f, -sprite.height / 2f, spritePaint)
                canvas.restore()
            } else {
                // Repli vectoriel minimal à 6 branches si jamais le bitmap n'est pas encore prêt
                fallbackArmPaint.alpha = a
                fallbackArmPaint.strokeWidth = (0.9f * density).coerceAtLeast(1f)
                for (k in 0 until 3) {
                    val ang = Math.toRadians(rotation[i].toDouble() + k * 60.0)
                    val dx = cos(ang).toFloat() * r
                    val dy = sin(ang).toFloat() * r
                    canvas.drawLine(drawX - dx, drawY - dy, drawX + dx, drawY + dy, fallbackArmPaint)
                }
            }
        }
    }

    private fun drawTileSnowCaps(
        canvas: Canvas,
        tileTargets: Array<SnowTileTarget>,
        tileCount: Int
    ) {
        val progress = SnowAccumulationMath.computeProgress(elapsed, landingBonus)
        if (progress < 0.01f) return

        val maxPeakPx = SnowAccumulationMath.MAX_PEAK_DP * density * progress
        val maxOverhangPx = SnowAccumulationMath.MAX_OVERHANG_DP * density * progress
        val bodyAlpha = (90 + (progress * 155f).toInt()).coerceIn(0, 244)
        val shadowAlpha = (24 + (progress * 52f).toInt()).coerceIn(0, 76)
        val highlightAlpha = (60 + (progress * 140f).toInt()).coerceIn(0, 200)

        capShadowPaint.alpha = shadowAlpha
        capBodyPaint.alpha = bodyAlpha
        capHighlightPaint.alpha = highlightAlpha

        val segments = 18
        for (i in 0 until tileCount) {
            val tile = tileTargets[i]
            val tileW = tile.right - tile.left
            if (tileW <= 12f * density) continue

            val inset = (tile.cornerRadius * 0.42f).coerceAtMost(tileW * 0.14f)
            val startX = tile.left + inset
            val spanW = tileW - inset * 2f
            val baseY = tile.top + 0.6f * density
            val seed = tile.seed

            snowPath.reset()
            highlightPath.reset()

            snowPath.moveTo(startX, baseY)
            highlightPath.moveTo(startX, baseY)
            for (s in 1..segments) {
                val u = s.toFloat() / segments.toFloat()
                val px = startX + spanW * u
                val profile = SnowAccumulationMath.driftProfile(u, seed)
                val crestY = baseY - maxPeakPx * profile
                snowPath.lineTo(px, crestY)
                highlightPath.lineTo(px, crestY)
            }

            for (s in segments - 1 downTo 1) {
                val u = s.toFloat() / segments.toFloat()
                val px = startX + spanW * u
                val profile = SnowAccumulationMath.driftProfile(u, seed)
                val innerY = baseY - maxPeakPx * profile * 0.52f
                highlightPath.lineTo(px, innerY)
            }
            highlightPath.close()

            for (s in segments - 1 downTo 1) {
                val u = s.toFloat() / segments.toFloat()
                val px = startX + spanW * u
                val edge = sin(u * PI).toFloat().coerceAtLeast(0f)
                val wave = 0.62f + 0.38f * sin((u * 3f * PI + seed * 1.9f).toDouble()).toFloat()
                val lipY = baseY + maxOverhangPx * edge * wave
                snowPath.lineTo(px, lipY)
            }
            snowPath.close()

            canvas.save()
            canvas.translate(0f, 1.4f * density)
            canvas.drawPath(snowPath, capShadowPaint)
            canvas.restore()

            canvas.drawPath(snowPath, capBodyPaint)
            canvas.drawPath(highlightPath, capHighlightPaint)
        }
    }

    /**
     * Guirlande lumineuse très fine (4 drapés doux + 20 micro-ampoules chaudes à scintillement lent,
     * basse luminosité adaptée aux dalles OLED). Utilise uniquement les sprites Bitmap pré-rendus
     * avec variation d'alpha lente (zéro RadialGradient/drawCircle/allocation dans onDraw()).
     */
    private fun drawTopGarland(canvas: Canvas, widthPx: Float) {
        if (widthPx != garlandWireBuiltWidth || density != garlandWireBuiltDensity) {
            val swagW = widthPx / garlandSwags.toFloat()
            val topY = 2.5f * density
            val sagPx = 15.5f * density

            garlandWirePath.reset()
            garlandWirePath.moveTo(0f, topY)
            for (s in 0 until garlandSwags) {
                val x0 = s * swagW
                val xMid = x0 + swagW * 0.5f
                val x1 = x0 + swagW
                garlandWirePath.quadTo(xMid, topY + sagPx * 2f, x1, topY)
            }

            var idx = 0
            for (s in 0 until garlandSwags) {
                val x0 = s * swagW
                for (b in 1..garlandBulbsPerSwag) {
                    val u = b.toFloat() / (garlandBulbsPerSwag + 1).toFloat()
                    garlandBulbX[idx] = x0 + swagW * u
                    // Courbe quadratique exacte B(u) = 2*u*(1-u)*sag + topY
                    garlandBulbY[idx] = topY + (2f * u * (1f - u) * sagPx * 2f) + 1.8f * density
                    idx++
                }
            }
            garlandWireBuiltWidth = widthPx
            garlandWireBuiltDensity = density
        }

        garlandWirePaint.strokeWidth = (1.1f * density).coerceAtLeast(1f)
        canvas.drawPath(garlandWirePath, garlandWirePaint)

        val halfSprite = 11.5f * density
        for (bulbIdx in 0 until garlandBulbCount) {
            val bmp = garlandBulbBitmaps[bulbIdx % garlandBulbBitmaps.size]
            if (bmp == null || bmp.isRecycled) continue

            // Scintillement sinusoïdal très lent et asynchrone (cycle ~4 à 7 s), uniquement par alpha
            val speed = 0.85f + (bulbIdx % 5) * 0.19f
            val ph = bulbIdx * 1.31f
            val pulse = 0.5f + 0.5f * sin((elapsed * speed + ph).toDouble()).toFloat()
            val intensity = 0.34f + 0.54f * pulse

            garlandSpritePaint.alpha = (intensity * 230f).toInt().coerceIn(58, 220)
            val bx = garlandBulbX[bulbIdx]
            val by = garlandBulbY[bulbIdx]
            bulbDstRect.set(bx - halfSprite, by - halfSprite, bx + halfSprite, by + halfSprite)
            canvas.drawBitmap(bmp, null, bulbDstRect, garlandSpritePaint)
        }
    }
}


/**
 * Printemps : fleurs & pétales légers en dérive douce (26 particules, 2 sprites pré-rendus, zéro alloc par frame).
 */
class SpringBlossomEffect(
    private val count: Int = 26,
    private val rng: Random = Random(System.nanoTime())
) : SeasonalEffect {

    private val x = FloatArray(count)
    private val y = FloatArray(count)
    private val speedY = FloatArray(count)
    private val driftAmp = FloatArray(count)
    private val driftSpeed = FloatArray(count)
    private val phase = FloatArray(count)
    private val rotation = FloatArray(count)
    private val rotSpeed = FloatArray(count)
    private val scale = FloatArray(count)
    private val alpha = IntArray(count)
    private val kind = IntArray(count)

    private var density = 1f
    private var initialized = false
    private var elapsed = 0f

    private var petalLightBmp: Bitmap? = null
    private var petalPinkBmp: Bitmap? = null
    private val spritePaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }

    override fun init(width: Int, height: Int, density: Float) {
        if (width <= 0 || height <= 0) return
        this.density = density
        val w = width.toFloat()
        val h = height.toFloat()
        if (!initialized) {
            for (i in 0 until count) resetPetal(i, w, h, randomY = true)
            initialized = true
        }
        if (petalLightBmp == null || petalLightBmp?.isRecycled == true) {
            release()
            petalLightBmp = renderPetalSprite(32, 0xFFFCE7F3.toInt(), 0xFFF9A8D4.toInt())
            petalPinkBmp = renderPetalSprite(32, 0xFFFDF2F8.toInt(), 0xFFF472B6.toInt())
        }
    }

    override fun release() {
        petalLightBmp?.recycle()
        petalLightBmp = null
        petalPinkBmp?.recycle()
        petalPinkBmp = null
    }

    private fun renderPetalSprite(size: Int, innerColor: Int, edgeColor: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val mid = size / 2f
        val path = Path().apply {
            moveTo(mid, size * 0.14f)
            cubicTo(size * 0.86f, size * 0.24f, size * 0.84f, size * 0.72f, mid, size * 0.88f)
            cubicTo(size * 0.16f, size * 0.72f, size * 0.14f, size * 0.24f, mid, size * 0.14f)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                mid, mid * 0.9f, size * 0.44f,
                intArrayOf(innerColor, edgeColor),
                floatArrayOf(0.15f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawPath(path, paint)
        return bmp
    }

    private fun resetPetal(i: Int, w: Float, h: Float, randomY: Boolean) {
        val d = rng.nextFloat()
        x[i] = rng.nextFloat() * w
        y[i] = if (randomY) rng.nextFloat() * h else -rng.nextFloat() * 36f * density - 14f * density
        speedY[i] = (14f + d * 24f) * density
        driftAmp[i] = (12f + d * 22f) * density
        driftSpeed[i] = 0.45f + rng.nextFloat() * 0.55f
        phase[i] = rng.nextFloat() * (2f * PI.toFloat())
        rotation[i] = rng.nextFloat() * 360f
        rotSpeed[i] = (if (rng.nextBoolean()) 1f else -1f) * (18f + rng.nextFloat() * 32f)
        scale[i] = (0.36f + d * 0.34f) * density
        alpha[i] = (56 + (d * 114f).toInt()).coerceIn(48, 175)
        kind[i] = if (rng.nextBoolean()) 0 else 1
    }

    override fun update(
        dtSeconds: Float,
        width: Int,
        height: Int,
        tileTargets: Array<SnowTileTarget>,
        tileCount: Int
    ) {
        if (!initialized || width <= 0 || height <= 0) return
        elapsed += dtSeconds
        val w = width.toFloat()
        val h = height.toFloat()
        val margin = 24f * density
        val breeze = (9f + sin((elapsed * 0.23f).toDouble()).toFloat() * 6f) * density

        for (i in 0 until count) {
            y[i] += speedY[i] * dtSeconds
            x[i] += breeze * dtSeconds
            rotation[i] = (rotation[i] + rotSpeed[i] * dtSeconds) % 360f
            if (x[i] > w + margin) x[i] -= w + margin * 2f
            else if (x[i] < -margin) x[i] += w + margin * 2f
            if (y[i] > h + margin) resetPetal(i, w, h, randomY = false)
        }
    }

    override fun draw(canvas: Canvas, tileTargets: Array<SnowTileTarget>, tileCount: Int) {
        if (!initialized) return
        for (i in 0 until count) {
            val bmp = if (kind[i] == 0) petalLightBmp else petalPinkBmp
            if (bmp == null || bmp.isRecycled) continue
            val sway = sin((elapsed * driftSpeed[i] + phase[i]).toDouble()).toFloat() * driftAmp[i]
            val dx = x[i] + sway
            val dy = y[i]
            val s = scale[i]
            spritePaint.alpha = alpha[i]
            canvas.save()
            canvas.translate(dx, dy)
            canvas.rotate(rotation[i])
            canvas.scale(s, s * (0.72f + 0.28f * cos((elapsed * 1.4f + phase[i]).toDouble()).toFloat()))
            canvas.drawBitmap(bmp, -bmp.width / 2f, -bmp.height / 2f, spritePaint)
            canvas.restore()
        }
    }
}

/**
 * Été : lucioles subtiles à dérive organique lente et pulsation douce (20 lucioles, basse luminance OLED).
 */
class SummerFirefliesEffect(
    private val count: Int = 20,
    private val rng: Random = Random(System.nanoTime())
) : SeasonalEffect {

    private val baseX = FloatArray(count)
    private val baseY = FloatArray(count)
    private val ampX = FloatArray(count)
    private val ampY = FloatArray(count)
    private val freqX = FloatArray(count)
    private val freqY = FloatArray(count)
    private val phase = FloatArray(count)
    private val pulseSpeed = FloatArray(count)
    private val radius = FloatArray(count)
    private val warmTint = IntArray(count)

    private var density = 1f
    private var initialized = false
    private var elapsed = 0f

    private val glowPaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
    private val corePaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }

    override fun init(width: Int, height: Int, density: Float) {
        if (width <= 0 || height <= 0) return
        this.density = density
        val w = width.toFloat()
        val h = height.toFloat()
        if (!initialized) {
            val palette = intArrayOf(0xFDE68A, 0xD9F99D, 0xFEF08A)
            for (i in 0 until count) {
                baseX[i] = w * (0.06f + rng.nextFloat() * 0.88f)
                baseY[i] = h * (0.12f + rng.nextFloat() * 0.78f)
                ampX[i] = (18f + rng.nextFloat() * 44f) * density
                ampY[i] = (12f + rng.nextFloat() * 28f) * density
                freqX[i] = 0.14f + rng.nextFloat() * 0.24f
                freqY[i] = 0.18f + rng.nextFloat() * 0.28f
                phase[i] = rng.nextFloat() * (2f * PI.toFloat())
                pulseSpeed[i] = 0.55f + rng.nextFloat() * 0.85f
                radius[i] = (1.6f + rng.nextFloat() * 1.9f) * density
                warmTint[i] = palette[i % palette.size]
            }
            initialized = true
        }
    }

    override fun update(
        dtSeconds: Float,
        width: Int,
        height: Int,
        tileTargets: Array<SnowTileTarget>,
        tileCount: Int
    ) {
        if (!initialized) return
        elapsed += dtSeconds
    }

    override fun draw(canvas: Canvas, tileTargets: Array<SnowTileTarget>, tileCount: Int) {
        if (!initialized) return
        for (i in 0 until count) {
            val pulse = 0.5f + 0.5f * sin((elapsed * pulseSpeed[i] + phase[i]).toDouble()).toFloat()
            val intensity = pulse * pulse
            if (intensity < 0.04f) continue

            val fx = baseX[i] + sin((elapsed * freqX[i] + phase[i]).toDouble()).toFloat() * ampX[i]
            val fy = baseY[i] + cos((elapsed * freqY[i] + phase[i] * 1.3f).toDouble()).toFloat() * ampY[i]
            val rgb = warmTint[i]
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            val coreR = radius[i]

            glowPaint.color = Color.argb((intensity * 26f).toInt().coerceIn(0, 32), r, g, b)
            canvas.drawCircle(fx, fy, coreR * 5.2f, glowPaint)

            glowPaint.color = Color.argb((intensity * 68f).toInt().coerceIn(0, 82), r, g, b)
            canvas.drawCircle(fx, fy, coreR * 2.4f, glowPaint)

            corePaint.color = Color.argb((intensity * 185f).toInt().coerceIn(0, 195), r, g, b)
            canvas.drawCircle(fx, fy, coreR, corePaint)
        }
    }
}

/**
 * Automne : feuilles discrètes (ambre, cuivre, ocre doux) avec balancement pendulaire et rotation lente.
 * 24 particules, 3 sprites pré-rendus, zéro allocation par frame.
 */
class AutumnLeavesEffect(
    private val count: Int = 24,
    private val rng: Random = Random(System.nanoTime())
) : SeasonalEffect {

    private val x = FloatArray(count)
    private val y = FloatArray(count)
    private val speedY = FloatArray(count)
    private val swayAmp = FloatArray(count)
    private val swaySpeed = FloatArray(count)
    private val phase = FloatArray(count)
    private val rotation = FloatArray(count)
    private val rotSpeed = FloatArray(count)
    private val scale = FloatArray(count)
    private val alpha = IntArray(count)
    private val variant = IntArray(count)

    private var density = 1f
    private var initialized = false
    private var elapsed = 0f

    private var leafAmber: Bitmap? = null
    private var leafCopper: Bitmap? = null
    private var leafOchre: Bitmap? = null
    private val spritePaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }

    override fun init(width: Int, height: Int, density: Float) {
        if (width <= 0 || height <= 0) return
        this.density = density
        val w = width.toFloat()
        val h = height.toFloat()
        if (!initialized) {
            for (i in 0 until count) resetLeaf(i, w, h, randomY = true)
            initialized = true
        }
        if (leafAmber == null || leafAmber?.isRecycled == true) {
            release()
            leafAmber = renderLeafSprite(36, 0xFFD97706.toInt(), 0xFF92400E.toInt())
            leafCopper = renderLeafSprite(36, 0xFFC2410C.toInt(), 0xFF7C2D12.toInt())
            leafOchre = renderLeafSprite(36, 0xFFCA8A04.toInt(), 0xFF713F12.toInt())
        }
    }

    override fun release() {
        leafAmber?.recycle(); leafAmber = null
        leafCopper?.recycle(); leafCopper = null
        leafOchre?.recycle(); leafOchre = null
    }

    private fun renderLeafSprite(size: Int, bodyColor: Int, veinColor: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val mid = size / 2f
        val path = Path().apply {
            moveTo(mid, size * 0.08f)
            cubicTo(size * 0.88f, size * 0.28f, size * 0.84f, size * 0.72f, mid, size * 0.90f)
            cubicTo(size * 0.16f, size * 0.72f, size * 0.12f, size * 0.28f, mid, size * 0.08f)
            close()
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = bodyColor
        }
        val veinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = size * 0.055f
            strokeCap = Paint.Cap.ROUND
            color = veinColor
        }
        c.drawPath(path, bodyPaint)
        c.drawLine(mid, size * 0.16f, mid, size * 0.94f, veinPaint)
        return bmp
    }

    private fun resetLeaf(i: Int, w: Float, h: Float, randomY: Boolean) {
        val d = rng.nextFloat()
        x[i] = rng.nextFloat() * w
        y[i] = if (randomY) rng.nextFloat() * h else -rng.nextFloat() * 44f * density - 18f * density
        speedY[i] = (15f + d * 26f) * density
        swayAmp[i] = (16f + d * 26f) * density
        swaySpeed[i] = 0.42f + rng.nextFloat() * 0.48f
        phase[i] = rng.nextFloat() * (2f * PI.toFloat())
        rotation[i] = rng.nextFloat() * 360f
        rotSpeed[i] = (if (rng.nextBoolean()) 1f else -1f) * (14f + rng.nextFloat() * 26f)
        scale[i] = (0.38f + d * 0.36f) * density
        alpha[i] = (54 + (d * 116f).toInt()).coerceIn(48, 174)
        variant[i] = i % 3
    }

    override fun update(
        dtSeconds: Float,
        width: Int,
        height: Int,
        tileTargets: Array<SnowTileTarget>,
        tileCount: Int
    ) {
        if (!initialized || width <= 0 || height <= 0) return
        elapsed += dtSeconds
        val w = width.toFloat()
        val h = height.toFloat()
        val margin = 28f * density
        val wind = (7f + sin((elapsed * 0.19f).toDouble()).toFloat() * 8f) * density

        for (i in 0 until count) {
            y[i] += speedY[i] * dtSeconds
            x[i] += wind * dtSeconds
            rotation[i] = (rotation[i] + rotSpeed[i] * dtSeconds) % 360f
            if (x[i] > w + margin) x[i] -= w + margin * 2f
            else if (x[i] < -margin) x[i] += w + margin * 2f
            if (y[i] > h + margin) resetLeaf(i, w, h, randomY = false)
        }
    }

    override fun draw(canvas: Canvas, tileTargets: Array<SnowTileTarget>, tileCount: Int) {
        if (!initialized) return
        for (i in 0 until count) {
            val bmp = when (variant[i]) {
                0 -> leafAmber
                1 -> leafCopper
                else -> leafOchre
            }
            if (bmp == null || bmp.isRecycled) continue
            val sway = sin((elapsed * swaySpeed[i] + phase[i]).toDouble()).toFloat() * swayAmp[i]
            val dx = x[i] + sway
            val dy = y[i]
            val s = scale[i]
            spritePaint.alpha = alpha[i]
            canvas.save()
            canvas.translate(dx, dy)
            canvas.rotate(rotation[i])
            canvas.scale(s, s)
            canvas.drawBitmap(bmp, -bmp.width / 2f, -bmp.height / 2f, spritePaint)
            canvas.restore()
        }
    }
}

/**
 * Météo live — Pluie fine discrète (traits obliques translucides, 40 gouttes, coût GPU négligeable).
 */
class LiveRainEffect(
    private val count: Int = 40,
    private val rng: Random = Random(System.nanoTime())
) : SeasonalEffect {

    private val x = FloatArray(count)
    private val y = FloatArray(count)
    private val len = FloatArray(count)
    private val speed = FloatArray(count)
    private val alpha = IntArray(count)

    private var density = 1f
    private var initialized = false

    private val rainPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = 0xFFC7D9F8.toInt()
        }
    }

    override fun init(width: Int, height: Int, density: Float) {
        if (width <= 0 || height <= 0) return
        this.density = density
        val w = width.toFloat()
        val h = height.toFloat()
        if (!initialized) {
            for (i in 0 until count) resetDrop(i, w, h, randomY = true)
            initialized = true
        }
    }

    private fun resetDrop(i: Int, w: Float, h: Float, randomY: Boolean) {
        val d = rng.nextFloat()
        x[i] = rng.nextFloat() * (w + 80f * density)
        y[i] = if (randomY) rng.nextFloat() * h else -rng.nextFloat() * 120f * density - 20f * density
        len[i] = (14f + d * 18f) * density
        speed[i] = (280f + d * 220f) * density
        alpha[i] = (28 + (d * 56f).toInt()).coerceIn(24, 90)
    }

    override fun update(
        dtSeconds: Float,
        width: Int,
        height: Int,
        tileTargets: Array<SnowTileTarget>,
        tileCount: Int
    ) {
        if (!initialized || width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        for (i in 0 until count) {
            y[i] += speed[i] * dtSeconds
            x[i] -= speed[i] * 0.14f * dtSeconds
            if (y[i] > h + 40f * density || x[i] < -40f * density) {
                resetDrop(i, w, h, randomY = false)
            }
        }
    }

    override fun draw(canvas: Canvas, tileTargets: Array<SnowTileTarget>, tileCount: Int) {
        if (!initialized) return
        rainPaint.strokeWidth = (0.95f * density).coerceAtLeast(1f)
        for (i in 0 until count) {
            rainPaint.alpha = alpha[i]
            val sx = x[i]
            val sy = y[i]
            val l = len[i]
            canvas.drawLine(sx, sy, sx - l * 0.14f, sy + l, rainPaint)
        }
    }
}

/**
 * Météo live — Brume discrète (4 nappes translucides très lentes, zéro allocation par frame).
 */
class LiveMistEffect : SeasonalEffect {
    private var w = 0f
    private var h = 0f
    private var elapsed = 0f
    private var initialized = false
    private val mistPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(18, 210, 224, 240)
        }
    }

    override fun init(width: Int, height: Int, density: Float) {
        if (width <= 0 || height <= 0) return
        w = width.toFloat()
        h = height.toFloat()
        initialized = true
    }

    override fun update(
        dtSeconds: Float,
        width: Int,
        height: Int,
        tileTargets: Array<SnowTileTarget>,
        tileCount: Int
    ) {
        if (!initialized) return
        elapsed += dtSeconds
    }

    override fun draw(canvas: Canvas, tileTargets: Array<SnowTileTarget>, tileCount: Int) {
        if (!initialized || w <= 0f || h <= 0f) return
        for (i in 0 until 4) {
            val speed = 0.04f + i * 0.015f
            val cx = w * (0.2f + 0.6f * (0.5f + 0.5f * sin((elapsed * speed + i * 1.7f).toDouble()).toFloat()))
            val cy = h * (0.18f + i * 0.22f)
            val rx = w * (0.34f + (i % 2) * 0.12f)
            val ry = h * 0.16f
            mistPaint.alpha = 11 + (i % 2) * 5
            canvas.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, mistPaint)
        }
    }
}
