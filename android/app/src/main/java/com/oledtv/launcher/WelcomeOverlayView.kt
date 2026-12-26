package com.oledtv.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import androidx.core.content.res.ResourcesCompat
import java.util.Locale
import kotlin.math.cos
import kotlin.math.exp
import kotlin.random.Random

data class WelcomePhrase(
    val lead: String,
    val strong: String
) {
    val fullText: String
        get() = if (lead.isEmpty()) strong else "$lead $strong"
}

/**
 * Pool pur et testable des 20 phrases de démarrage, avec rotation sans répétition immédiate.
 */
object WelcomePhraseRotator {
    val PHRASES: List<WelcomePhrase> = listOf(
        WelcomePhrase("Votre Smart TV,", "repensée pour la fluidité."),
        WelcomePhrase("Allumé. Prêt.", "Fluide."),
        WelcomePhrase("Le luxe", "d'une interface légère."),
        WelcomePhrase("Votre télé,", "enfin réactive."),
        WelcomePhrase("Simple, rapide,", "sans effort."),
        WelcomePhrase("Tout est", "à sa place."),
        WelcomePhrase("Une navigation pensée", "pour aller droit au but."),
        WelcomePhrase("Votre salon,", "en plus fluide."),
        WelcomePhrase("L'interface qu'il manquait", "à votre télé."),
        WelcomePhrase("Zéro latence.", "Zéro distraction."),
        WelcomePhrase("Conçu pour démarrer", "au quart de tour."),
        WelcomePhrase("Clair, net,", "instantané."),
        WelcomePhrase("Vos applis préférées,", "en un instant."),
        WelcomePhrase("Moins de menus,", "plus d'action."),
        WelcomePhrase("Une expérience TV", "enfin moderne."),
        WelcomePhrase("Fluide", "dès la première seconde."),
        WelcomePhrase("L'essentiel de votre télé,", "bien rangé."),
        WelcomePhrase("Pensé pour être rapide,", "fait pour durer."),
        WelcomePhrase("", "Bon visionnage."),
        WelcomePhrase("Prêt", "quand vous l'êtes.")
    )

    val DEFAULT_PHRASE: WelcomePhrase = PHRASES.first()

    /**
     * Retourne un nouvel index aléatoire dans `0 until PHRASES.size` différent de [lastIndex].
     */
    fun nextIndex(lastIndex: Int, rng: Random = Random.Default): Int {
        val size = PHRASES.size
        if (size <= 1) return 0
        if (lastIndex !in 0 until size) {
            return rng.nextInt(size)
        }
        val pick = rng.nextInt(size - 1)
        return if (pick >= lastIndex) pick + 1 else pick
    }

    fun phraseAt(index: Int): WelcomePhrase =
        PHRASES.getOrElse(index) { DEFAULT_PHRASE }

    fun nextPhrase(lastIndex: Int, rng: Random = Random.Default): Pair<Int, WelcomePhrase> {
        val idx = nextIndex(lastIndex, rng)
        return idx to phraseAt(idx)
    }
}

/**
 * État pré-alloué et muté en place à chaque frame (zéro allocation dans onDraw()).
 */
class WelcomeFrameState {
    var contentAlpha: Float = 0f
    var overlayAlpha: Float = 1f
    var logoAlpha: Float = 0f
    var logoScale: Float = 1f
    var logoShiftNorm: Float = 0f
    var topProgress: Float = 0f
    var bottomProgress: Float = 0f
    var diagProgress: Float = 0f
    var standProgress: Float = 0f
    var facetAlpha: Float = 0f
    var sparkAlpha: Float = 0f
    var ruleProgress: Float = 0f
    var leadAlpha: Float = 0f
    var leadRiseNorm: Float = 0f
    var strongAlpha: Float = 0f
    var strongRiseNorm: Float = 0f
    var subAlpha: Float = 0f
    var subRiseNorm: Float = 0f
    var exitShiftNorm: Float = 0f

    fun reset() {
        contentAlpha = 0f
        overlayAlpha = 1f
        logoAlpha = 0f
        logoScale = 1f
        logoShiftNorm = 0f
        topProgress = 0f
        bottomProgress = 0f
        diagProgress = 0f
        standProgress = 0f
        facetAlpha = 0f
        sparkAlpha = 0f
        ruleProgress = 0f
        leadAlpha = 0f
        leadRiseNorm = 0f
        strongAlpha = 0f
        strongRiseNorm = 0f
        subAlpha = 0f
        subRiseNorm = 0f
        exitShiftNorm = 0f
    }
}

/**
 * Logique pure et testable de la timeline Cinetic de démarrage à froid :
 * - FULL (3,20 s) : tracé vectoriel spring/PathInterpolator + typographie cinétique ancrée +
 *   maintien cristallin immobile + extinction vers #000000 pur + fondu GPU doux vers le launcher.
 * - FALLBACK (2,50 s) : apparition légère sur géométrie statique (zéro PathMeasure par frame) +
 *   extinction vers #000000 pur + fondu GPU doux vers le launcher.
 */
object WelcomeTimelineMath {
    const val FULL_DURATION_SEC = 3.20f
    const val FULL_CONTENT_EXIT_START_SEC = 2.42f
    const val FULL_PURE_BLACK_SEC = 2.84f

    const val FALLBACK_DURATION_SEC = 2.50f
    const val FALLBACK_CONTENT_EXIT_START_SEC = 1.82f
    const val FALLBACK_PURE_BLACK_SEC = 2.18f

    // Points de contrôle identiques aux PathInterpolator natifs Android
    const val ENTER_X1 = 0.16f
    const val ENTER_Y1 = 1.00f
    const val ENTER_X2 = 0.30f
    const val ENTER_Y2 = 1.00f

    const val EXIT_X1 = 0.40f
    const val EXIT_Y1 = 0.00f
    const val EXIT_X2 = 0.20f
    const val EXIT_Y2 = 1.00f

    private const val SPRING_DECAY = 7.4f
    private const val SPRING_OMEGA = 3.3f
    private val SPRING_END_RESIDUAL = exp(-SPRING_DECAY) * cos(SPRING_OMEGA)

    fun clamp01(x: Float): Float = x.coerceIn(0f, 1f)

    fun invLerp(a: Float, b: Float, x: Float): Float {
        if (b <= a) return if (x >= b) 1f else 0f
        return clamp01((x - a) / (b - a))
    }

    /**
     * Équivalent pur Kotlin de `android.view.animation.PathInterpolator(x1, y1, x2, y2)`
     * (résolution de Bézier cubique par Newton-Raphson pour cohérence exacte en JUnit).
     */
    fun cubicBezierEase(x: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val target = clamp01(x)
        if (target <= 0f) return 0f
        if (target >= 1f) return 1f
        var u = target
        repeat(6) {
            val inv = 1f - u
            val bx = 3f * inv * inv * u * x1 + 3f * inv * u * u * x2 + u * u * u
            val dx = 3f * inv * inv * x1 + 6f * inv * u * (x2 - x1) + 3f * u * u * (1f - x2)
            if (dx < 1e-5f) return@repeat
            u = (u - (bx - target) / dx).coerceIn(0f, 1f)
        }
        val inv = 1f - u
        return (3f * inv * inv * u * y1 + 3f * inv * u * u * y2 + u * u * u).coerceIn(0f, 1f)
    }

    fun defaultEnterCurve(u: Float): Float =
        cubicBezierEase(u, ENTER_X1, ENTER_Y1, ENTER_X2, ENTER_Y2)

    fun defaultExitCurve(u: Float): Float =
        cubicBezierEase(u, EXIT_X1, EXIT_Y1, EXIT_X2, EXIT_Y2)

    /**
     * Ressort amorti Cinetic normalisé (0 -> 1 avec micro-dépassement tactile maîtrisé ~1,015).
     */
    fun springSettle(u: Float): Float {
        val x = clamp01(u)
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        val raw = 1f - exp(-SPRING_DECAY * x) * cos(SPRING_OMEGA * x)
        val norm = 1f - SPRING_END_RESIDUAL
        return if (norm > 1e-4f) raw / norm else raw
    }

    fun evaluate(
        elapsedSec: Float,
        fallback: Boolean,
        hasLead: Boolean,
        out: WelcomeFrameState,
        enterCurve: (Float) -> Float = ::defaultEnterCurve,
        exitCurve: (Float) -> Float = ::defaultExitCurve
    ): WelcomeFrameState {
        out.reset()
        val t = elapsedSec.coerceAtLeast(0f)
        if (fallback) {
            evaluateFallback(t, out, enterCurve, exitCurve)
        } else {
            evaluateFull(t, hasLead, out, enterCurve, exitCurve)
        }
        return out
    }

    private fun evaluateFull(
        t: Float,
        hasLead: Boolean,
        out: WelcomeFrameState,
        enterCurve: (Float) -> Float,
        exitCurve: (Float) -> Float
    ) {
        // Phase 4b (2,84 s -> 3,20 s) : contenu 100 % éteint sur #000000 pur, fondu de l'overlay vers le launcher
        if (t >= FULL_PURE_BLACK_SEC) {
            out.contentAlpha = 0f
            val revealP = exitCurve(invLerp(FULL_PURE_BLACK_SEC, FULL_DURATION_SEC, t))
            out.overlayAlpha = (1f - revealP).coerceIn(0f, 1f)
            return
        }

        // Phase 4a (2,42 s -> 2,84 s) : extinction douce du logo + phrase vers #000000 pur
        val exitP = exitCurve(invLerp(FULL_CONTENT_EXIT_START_SEC, FULL_PURE_BLACK_SEC, t))
        val contentAlpha = (1f - exitP).coerceIn(0f, 1f)
        out.contentAlpha = contentAlpha
        out.overlayAlpha = 1f
        out.exitShiftNorm = exitP

        // Phase 1 (0,00 s -> 0,68 s) : Prisme Variante A vif + ressort subtil (0,90 -> 1,00) + micro-élévation
        val logoSpring = springSettle(invLerp(0.02f, 0.64f, t))
        val logoFadeIn = enterCurve(invLerp(0.00f, 0.24f, t))
        out.logoAlpha = (logoFadeIn * contentAlpha).coerceIn(0f, 1f)
        out.logoScale = (0.90f + 0.10f * logoSpring) * (1f - 0.018f * exitP)
        out.logoShiftNorm = (1f - enterCurve(invLerp(0.02f, 0.54f, t)))

        out.topProgress = enterCurve(invLerp(0.02f, 0.44f, t))
        out.bottomProgress = enterCurve(invLerp(0.10f, 0.50f, t))
        out.diagProgress = enterCurve(invLerp(0.18f, 0.54f, t))
        out.standProgress = enterCurve(invLerp(0.26f, 0.58f, t))
        out.facetAlpha = (enterCurve(invLerp(0.30f, 0.64f, t)) * contentAlpha).coerceIn(0f, 1f)
        out.sparkAlpha = (enterCurve(invLerp(0.40f, 0.66f, t)) * contentAlpha).coerceIn(0f, 1f)

        // Filet d'accent cyan centré (signature partagée avec la démo Cinetic)
        out.ruleProgress = enterCurve(invLerp(0.56f, 0.96f, t))

        // Phase 2 (0,46 s -> 1,18 s) : Phrase rotative (lead + strong sur baseline verrouillée)
        if (hasLead) {
            val leadP = enterCurve(invLerp(0.46f, 0.94f, t))
            out.leadAlpha = (leadP * contentAlpha).coerceIn(0f, 1f)
            out.leadRiseNorm = 1f - leadP
        } else {
            out.leadAlpha = 0f
            out.leadRiseNorm = 0f
        }

        val strongStart = if (hasLead) 0.62f else 0.46f
        val strongP = enterCurve(invLerp(strongStart, strongStart + 0.50f, t))
        out.strongAlpha = (strongP * contentAlpha).coerceIn(0f, 1f)
        out.strongRiseNorm = 1f - strongP

        val subP = enterCurve(invLerp(0.84f, 1.20f, t))
        out.subAlpha = (subP * contentAlpha).coerceIn(0f, 1f)
        out.subRiseNorm = 1f - subP
    }

    private fun evaluateFallback(
        t: Float,
        out: WelcomeFrameState,
        enterCurve: (Float) -> Float,
        exitCurve: (Float) -> Float
    ) {
        if (t >= FALLBACK_PURE_BLACK_SEC) {
            out.contentAlpha = 0f
            val revealP = exitCurve(invLerp(FALLBACK_PURE_BLACK_SEC, FALLBACK_DURATION_SEC, t))
            out.overlayAlpha = (1f - revealP).coerceIn(0f, 1f)
            return
        }

        val exitP = exitCurve(invLerp(FALLBACK_CONTENT_EXIT_START_SEC, FALLBACK_PURE_BLACK_SEC, t))
        val contentAlpha = (1f - exitP).coerceIn(0f, 1f)
        out.contentAlpha = contentAlpha
        out.overlayAlpha = 1f
        out.exitShiftNorm = exitP

        val logoP = enterCurve(invLerp(0.00f, 0.42f, t))
        out.logoAlpha = (logoP * contentAlpha).coerceIn(0f, 1f)
        out.logoScale = (0.96f + 0.04f * logoP) * (1f - 0.012f * exitP)
        out.logoShiftNorm = 1f - logoP
        out.topProgress = 1f
        out.bottomProgress = 1f
        out.diagProgress = 1f
        out.standProgress = 1f
        out.facetAlpha = out.logoAlpha
        out.sparkAlpha = out.logoAlpha

        val textP = enterCurve(invLerp(0.20f, 0.62f, t))
        out.ruleProgress = textP
        out.leadAlpha = (textP * contentAlpha).coerceIn(0f, 1f)
        out.leadRiseNorm = (1f - textP) * 0.55f
        out.strongAlpha = (textP * contentAlpha).coerceIn(0f, 1f)
        out.strongRiseNorm = (1f - textP) * 0.55f
        out.subAlpha = (textP * contentAlpha).coerceIn(0f, 1f)
        out.subRiseNorm = (1f - textP) * 0.35f
    }
}

/**
 * Vue native de l'animation de démarrage à froid (style Cinetic minimaliste OLED) :
 * - Fond #000000 pur (zéro RadialGradient diffus, zéro banding, zéro halo granuleux).
 * - Courbes PathInterpolator + ressort maîtrisé sur le logo Prisme Variante A et la phrase rotative
 *   issue du pool de 20 phrases (`WelcomePhraseRotator`).
 * - Hardware layer GPU pendant l'animation (libérée immédiatement en sortie) et zéro allocation dans onDraw().
 * - Deux modes :
 *     * FULL (3,20 s · 60 fps) : tracé vectoriel fluide + reveal baseline + fondu doux vers le launcher.
 *     * FALLBACK (2,50 s) : apparition légère sur géométrie statique (zéro PathMeasure) + fondu doux.
 */
class WelcomeOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val FULL_DURATION_MS = 3200L
        const val FALLBACK_DURATION_MS = 2500L

        fun formatSubtitle(versionName: String = BuildConfig.VERSION_NAME): String {
            val clean = versionName.trim()
            return if (clean.isEmpty()) {
                "OLED TV LAUNCHER"
            } else {
                "OLED TV LAUNCHER  ·  V${clean.uppercase(Locale.ROOT)}"
            }
        }
    }

    private val msgSub: String = formatSubtitle(BuildConfig.VERSION_NAME)
    private var currentPhrase: WelcomePhrase = WelcomePhraseRotator.DEFAULT_PHRASE

    private val enterInterpolator = PathInterpolator(
        WelcomeTimelineMath.ENTER_X1,
        WelcomeTimelineMath.ENTER_Y1,
        WelcomeTimelineMath.ENTER_X2,
        WelcomeTimelineMath.ENTER_Y2
    )
    private val exitInterpolator = PathInterpolator(
        WelcomeTimelineMath.EXIT_X1,
        WelcomeTimelineMath.EXIT_Y1,
        WelcomeTimelineMath.EXIT_X2,
        WelcomeTimelineMath.EXIT_Y2
    )
    private val enterCurveFn: (Float) -> Float = enterInterpolator::getInterpolation
    private val exitCurveFn: (Float) -> Float = exitInterpolator::getInterpolation

    private val frameState = WelcomeFrameState()
    private var animator: ValueAnimator? = null
    private var pendingStartRunnable: Runnable? = null
    private var elapsedSec: Float = 0f
    private var isFallbackMode: Boolean = false
    private var geometryReady: Boolean = false
    private var lastFrameWasPureBlack: Boolean = false
    private var onFinishedCallback: (() -> Unit)? = null

    // Géométrie pré-allouée (Prisme Variante A — repère source 220×220)
    private val pathTopLeft = Path()
    private val pathBottomRight = Path()
    private val pathDiagonal = Path()
    private val pathStand = Path()
    private val pathFacet = Path()
    private val scratchPath = Path()

    private val measureTopLeft = PathMeasure()
    private val measureBottomRight = PathMeasure()
    private val measureDiagonal = PathMeasure()
    private val measureStand = PathMeasure()

    private var lenTopLeft = 0f
    private var lenBottomRight = 0f
    private var lenDiagonal = 0f
    private var lenStand = 0f

    private var uiScale = 1f
    private var logoCenterX = 0f
    private var logoCenterY = 0f
    private var logoScale = 1f
    private var sparkX = 0f
    private var sparkY = 0f
    private var sparkRadius = 4.5f
    private var ruleCenterY = 0f
    private var ruleHalfWidth = 22f
    private var msgBaselineY = 0f
    private var msgClipTop = 0f
    private var msgClipBottom = 0f
    private var subBaselineY = 0f
    private var totalMsgWidth = 0f
    private var leadWidth = 0f
    private var msgGapPx = 0f

    private val facetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokeTopPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val strokeBottomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0xFFF4F5F7.toInt()
    }
    private val strokeDiagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xFF7DD3FC.toInt()
    }
    private val strokeStandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xC7F4F5F7.toInt()
    }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xFF7DD3FC.toInt()
    }

    private val leadTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFCBD5E1.toInt()
        textAlign = Paint.Align.LEFT
    }
    private val strongTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.LEFT
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x73F4F5F7
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.22f
    }

    init {
        // Fond #000000 pur OLED (zéro halo radial, zéro banding)
        setBackgroundColor(Color.BLACK)
        isClickable = true
        isFocusable = false
        val lightFace = runCatching { ResourcesCompat.getFont(context, R.font.manrope_light) }.getOrNull()
        val semiFace = runCatching { ResourcesCompat.getFont(context, R.font.manrope_semibold) }.getOrNull()
        leadTextPaint.typeface = lightFace ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        strongTextPaint.typeface = semiFace ?: Typeface.create("sans-serif", Typeface.BOLD)
        subTextPaint.typeface = semiFace ?: Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        geometryReady = false
        if (w > 0 && h > 0 && visibility == VISIBLE) {
            prepareGeometry(w, h)
        }
    }

    private fun prepareGeometry(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        geometryReady = true

        val s = (minOf(w / 1920f, h / 1080f)).coerceAtLeast(0.35f)
        uiScale = s
        val logoSize = 204f * s
        logoScale = logoSize / 220f
        logoCenterX = w * 0.5f
        logoCenterY = h * 0.415f

        val ox = logoCenterX - logoSize * 0.5f
        val oy = logoCenterY - logoSize * 0.5f
        fun px(x: Float) = ox + x * logoScale
        fun py(y: Float) = oy + y * logoScale

        // 1. Demi-cadre supérieur-gauche
        pathTopLeft.reset()
        pathTopLeft.moveTo(px(146f), py(52f))
        pathTopLeft.lineTo(px(50f), py(52f))
        pathTopLeft.cubicTo(px(37.8f), py(52f), px(28f), py(61.8f), px(28f), py(74f))
        pathTopLeft.lineTo(px(28f), py(136f))
        pathTopLeft.cubicTo(px(28f), py(148.2f), px(37.8f), py(158f), px(50f), py(158f))
        pathTopLeft.lineTo(px(72f), py(158f))
        measureTopLeft.setPath(pathTopLeft, false)
        lenTopLeft = measureTopLeft.length

        // 2. Demi-cadre inférieur-droit
        pathBottomRight.reset()
        pathBottomRight.moveTo(px(74f), py(158f))
        pathBottomRight.lineTo(px(170f), py(158f))
        pathBottomRight.cubicTo(px(182.2f), py(158f), px(192f), py(148.2f), px(192f), py(136f))
        pathBottomRight.lineTo(px(192f), py(74f))
        pathBottomRight.cubicTo(px(192f), py(61.8f), px(182.2f), py(52f), px(170f), py(52f))
        pathBottomRight.lineTo(px(164f), py(52f))
        measureBottomRight.setPath(pathBottomRight, false)
        lenBottomRight = measureBottomRight.length

        // 3. Coupe prismatique diagonale cyan
        pathDiagonal.reset()
        pathDiagonal.moveTo(px(68f), py(140f))
        pathDiagonal.lineTo(px(146f), py(66f))
        measureDiagonal.setPath(pathDiagonal, false)
        lenDiagonal = measureDiagonal.length

        // 4. Socle minimaliste
        pathStand.reset()
        pathStand.moveTo(px(80f), py(178f))
        pathStand.lineTo(px(140f), py(178f))
        measureStand.setPath(pathStand, false)
        lenStand = measureStand.length

        // 5. Facette prismatique interne nette
        pathFacet.reset()
        pathFacet.moveTo(px(48f), py(146f))
        pathFacet.lineTo(px(138f), py(60f))
        pathFacet.lineTo(px(174f), py(60f))
        pathFacet.lineTo(px(174f), py(146f))
        pathFacet.close()

        sparkX = px(146f)
        sparkY = py(66f)
        sparkRadius = 4.6f * logoScale

        strokeTopPaint.strokeWidth = 8.5f * logoScale
        strokeBottomPaint.strokeWidth = 8.5f * logoScale
        strokeDiagPaint.strokeWidth = 4.5f * logoScale
        strokeStandPaint.strokeWidth = 6.0f * logoScale
        rulePaint.strokeWidth = 2.4f * s

        strokeTopPaint.shader = LinearGradient(
            px(28f), py(48f), px(192f), py(162f),
            intArrayOf(Color.WHITE, 0xFFE5ECFF.toInt(), 0xFF7DD3FC.toInt()),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        facetPaint.shader = LinearGradient(
            px(60f), py(54f), px(174f), py(156f),
            Color.argb(38, 255, 255, 255),
            Color.argb(8, 125, 211, 252),
            Shader.TileMode.CLAMP
        )

        val baseMsgSize = 54f * s
        subTextPaint.textSize = 17.5f * s
        measurePhraseLayout(w, s, baseMsgSize)

        ruleHalfWidth = 24f * s
        msgBaselineY = logoCenterY + logoSize * 0.5f + 86f * s
        val fm = strongTextPaint.fontMetrics
        msgClipTop = msgBaselineY + fm.ascent - 6f * s
        msgClipBottom = msgBaselineY + fm.descent + 6f * s
        ruleCenterY = msgBaselineY + 30f * s
        subBaselineY = ruleCenterY + 34f * s
    }

    private fun measurePhraseLayout(w: Int, s: Float, baseMsgSize: Float) {
        val lead = currentPhrase.lead
        val strong = currentPhrase.strong
        var msgSize = baseMsgSize
        leadTextPaint.textSize = msgSize
        strongTextPaint.textSize = msgSize
        msgGapPx = if (lead.isEmpty()) 0f else 15f * s
        leadWidth = if (lead.isEmpty()) 0f else leadTextPaint.measureText(lead)
        var strongWidth = strongTextPaint.measureText(strong)
        totalMsgWidth = leadWidth + msgGapPx + strongWidth

        val maxWidth = w * 0.86f
        if (totalMsgWidth > maxWidth && maxWidth > 0f) {
            val fitRatio = maxWidth / totalMsgWidth
            msgSize = baseMsgSize * fitRatio
            leadTextPaint.textSize = msgSize
            strongTextPaint.textSize = msgSize
            msgGapPx = if (lead.isEmpty()) 0f else 15f * s * fitRatio
            leadWidth = if (lead.isEmpty()) 0f else leadTextPaint.measureText(lead)
            strongWidth = strongTextPaint.measureText(strong)
            totalMsgWidth = leadWidth + msgGapPx + strongWidth
        }
    }

    fun play(
        decision: WelcomeAnimDecision,
        phrase: WelcomePhrase = WelcomePhraseRotator.DEFAULT_PHRASE,
        onFinished: () -> Unit
    ) {
        cancelAnimationOnly()
        currentPhrase = phrase
        if (decision == WelcomeAnimDecision.SKIP) {
            visibility = GONE
            alpha = 1f
            onFinished()
            return
        }
        isFallbackMode = decision == WelcomeAnimDecision.FALLBACK
        onFinishedCallback = onFinished
        elapsedSec = 0f
        lastFrameWasPureBlack = false
        alpha = 1f
        visibility = VISIBLE
        // Hardware layer GPU active uniquement pendant l'animation (composite-only alpha fade en fin de course)
        setLayerType(LAYER_TYPE_HARDWARE, null)
        if (width > 0 && height > 0) {
            prepareGeometry(width, height)
        } else {
            geometryReady = false
        }

        val totalMs = if (isFallbackMode) FALLBACK_DURATION_MS else FULL_DURATION_MS
        invalidate()

        // Attend que la vue soit mesurée/affichée pour éviter de manger les premières frames pendant le cold boot
        val startRunnable = Runnable {
            pendingStartRunnable = null
            if (visibility != VISIBLE) return@Runnable
            if (!geometryReady && width > 0 && height > 0) {
                prepareGeometry(width, height)
            }
            elapsedSec = 0f
            lastFrameWasPureBlack = false
            animator = ValueAnimator.ofFloat(0f, totalMs / 1000f).apply {
                duration = totalMs
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val t = anim.animatedValue as Float
                    elapsedSec = t
                    WelcomeTimelineMath.evaluate(
                        elapsedSec = t,
                        fallback = isFallbackMode,
                        hasLead = currentPhrase.lead.isNotEmpty(),
                        out = frameState,
                        enterCurve = enterCurveFn,
                        exitCurve = exitCurveFn
                    )
                    // Fondu doux au noir vers le launcher 100 % GPU composite-only
                    if (alpha != frameState.overlayAlpha) {
                        alpha = frameState.overlayAlpha
                    }
                    val pureBlack = frameState.contentAlpha <= 0.002f
                    if (!pureBlack || !lastFrameWasPureBlack) {
                        lastFrameWasPureBlack = pureBlack
                        invalidate()
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        if (!cancelled) {
                            visibility = GONE
                            alpha = 1f
                            setLayerType(LAYER_TYPE_NONE, null)
                            releaseNativeResources()
                            val cb = onFinishedCallback
                            onFinishedCallback = null
                            cb?.invoke()
                        }
                    }
                })
                start()
            }
        }
        pendingStartRunnable = startRunnable
        if (isLaidOut && width > 0 && height > 0) {
            post(startRunnable)
        } else {
            postDelayed(startRunnable, 60L)
        }
    }

    fun cancelAndHide() {
        cancelAnimationOnly()
        visibility = GONE
        alpha = 1f
        setLayerType(LAYER_TYPE_NONE, null)
        releaseNativeResources()
        val cb = onFinishedCallback
        onFinishedCallback = null
        cb?.invoke()
    }

    /** Libère immédiatement les shaders Skia et Path natifs quand l'overlay est masqué. */
    fun releaseNativeResources() {
        geometryReady = false
        lastFrameWasPureBlack = false
        facetPaint.shader = null
        strokeTopPaint.shader = null
        pathTopLeft.reset()
        pathBottomRight.reset()
        pathDiagonal.reset()
        pathStand.reset()
        pathFacet.reset()
        scratchPath.reset()
        measureTopLeft.setPath(null, false)
        measureBottomRight.setPath(null, false)
        measureDiagonal.setPath(null, false)
        measureStand.setPath(null, false)
    }

    private fun cancelAnimationOnly() {
        pendingStartRunnable?.let { removeCallbacks(it) }
        pendingStartRunnable = null
        animator?.cancel()
        animator = null
    }

    override fun onDetachedFromWindow() {
        cancelAnimationOnly()
        setLayerType(LAYER_TYPE_NONE, null)
        releaseNativeResources()
        onFinishedCallback = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        if (!geometryReady) {
            prepareGeometry(width, height)
        }

        val state = WelcomeTimelineMath.evaluate(
            elapsedSec = elapsedSec,
            fallback = isFallbackMode,
            hasLead = currentPhrase.lead.isNotEmpty(),
            out = frameState,
            enterCurve = enterCurveFn,
            exitCurve = exitCurveFn
        )
        if (state.contentAlpha <= 0.002f) return

        val exitShiftY = -12f * uiScale * state.exitShiftNorm

        // 1. Logo Prisme Variante A (élévation douce + ressort scale, zéro halo diffus)
        if (state.logoAlpha > 0.003f) {
            val logoEnterY = 14f * uiScale * state.logoShiftNorm
            canvas.save()
            canvas.translate(0f, logoEnterY + exitShiftY)
            canvas.scale(state.logoScale, state.logoScale, logoCenterX, logoCenterY)

            if (isFallbackMode) {
                val logoAlphaInt = (state.logoAlpha * 255f).toInt().coerceIn(0, 255)
                facetPaint.alpha = logoAlphaInt
                canvas.drawPath(pathFacet, facetPaint)
                strokeTopPaint.alpha = logoAlphaInt
                canvas.drawPath(pathTopLeft, strokeTopPaint)
                strokeBottomPaint.alpha = logoAlphaInt
                canvas.drawPath(pathBottomRight, strokeBottomPaint)
                strokeDiagPaint.alpha = logoAlphaInt
                canvas.drawPath(pathDiagonal, strokeDiagPaint)
                strokeStandPaint.alpha = (state.logoAlpha * 198f).toInt().coerceIn(0, 255)
                canvas.drawPath(pathStand, strokeStandPaint)
                sparkPaint.alpha = (state.logoAlpha * 235f).toInt().coerceIn(0, 255)
                canvas.drawCircle(sparkX, sparkY, sparkRadius, sparkPaint)
            } else {
                if (state.facetAlpha > 0.003f) {
                    facetPaint.alpha = (state.facetAlpha * 255f).toInt().coerceIn(0, 255)
                    canvas.drawPath(pathFacet, facetPaint)
                }
                drawSegment(canvas, measureTopLeft, lenTopLeft, state.topProgress, strokeTopPaint, state.logoAlpha)
                drawSegment(canvas, measureBottomRight, lenBottomRight, state.bottomProgress, strokeBottomPaint, state.logoAlpha)
                drawSegment(canvas, measureDiagonal, lenDiagonal, state.diagProgress, strokeDiagPaint, state.logoAlpha)
                drawSegment(canvas, measureStand, lenStand, state.standProgress, strokeStandPaint, state.logoAlpha * 0.78f)

                if (state.sparkAlpha > 0.003f) {
                    sparkPaint.alpha = (state.sparkAlpha * 240f).toInt().coerceIn(0, 255)
                    canvas.drawCircle(sparkX, sparkY, sparkRadius, sparkPaint)
                }
            }
            canvas.restore()
        }

        // 2. Phrase rotative (pool de 20 phrases) — baseline verrouillée + clip de ligne Cinetic
        val startX = (width - totalMsgWidth) * 0.5f
        val riseDist = 24f * uiScale
        val hasLead = currentPhrase.lead.isNotEmpty()

        if ((hasLead && state.leadAlpha > 0.003f) || state.strongAlpha > 0.003f) {
            if (!isFallbackMode) {
                canvas.save()
                canvas.clipRect(0f, msgClipTop + exitShiftY, width.toFloat(), msgClipBottom + exitShiftY)
            }
            if (hasLead && state.leadAlpha > 0.003f) {
                leadTextPaint.alpha = (state.leadAlpha * 255f).toInt().coerceIn(0, 255)
                canvas.drawText(
                    currentPhrase.lead,
                    startX,
                    msgBaselineY + riseDist * state.leadRiseNorm + exitShiftY,
                    leadTextPaint
                )
            }
            if (state.strongAlpha > 0.003f) {
                strongTextPaint.alpha = (state.strongAlpha * 255f).toInt().coerceIn(0, 255)
                canvas.drawText(
                    currentPhrase.strong,
                    startX + leadWidth + msgGapPx,
                    msgBaselineY + riseDist * state.strongRiseNorm + exitShiftY,
                    strongTextPaint
                )
            }
            if (!isFallbackMode) {
                canvas.restore()
            }
        }

        // 3. Filet d'accent cyan centré (signature Cinetic partagée)
        if (state.ruleProgress > 0.003f) {
            val halfW = ruleHalfWidth * state.ruleProgress
            rulePaint.alpha = (state.ruleProgress * state.contentAlpha * 245f).toInt().coerceIn(0, 255)
            val ry = ruleCenterY + exitShiftY
            canvas.drawLine(logoCenterX - halfW, ry, logoCenterX + halfW, ry, rulePaint)
        }

        // 4. Sous-titre discret dynamique (OLED TV LAUNCHER · V1.0.0)
        if (state.subAlpha > 0.003f) {
            subTextPaint.alpha = (state.subAlpha * 115f).toInt().coerceIn(0, 255)
            canvas.drawText(
                msgSub,
                logoCenterX,
                subBaselineY + (10f * uiScale * state.subRiseNorm) + exitShiftY,
                subTextPaint
            )
        }
    }

    private fun drawSegment(
        canvas: Canvas,
        measure: PathMeasure,
        totalLen: Float,
        progress: Float,
        paint: Paint,
        alphaFactor: Float
    ) {
        if (progress <= 0.001f || totalLen <= 0f || alphaFactor <= 0.003f) return
        scratchPath.reset()
        measure.getSegment(0f, totalLen * progress, scratchPath, true)
        paint.alpha = (alphaFactor * 255f).toInt().coerceIn(0, 255)
        canvas.drawPath(scratchPath, paint)
    }
}
