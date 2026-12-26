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
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.res.ResourcesCompat
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sin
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
 * Vue native de l'animation de bienvenue :
 * - Logo validé : Variante A (Prisme / Écran stylisé minimal 16:10 ouvert en espace négatif)
 * - Rotation sur 20 phrases de démarrage sans répétition immédiate (`WelcomePhraseRotator`)
 * - Zéro allocation dans onDraw() : tous les Path, PathMeasure, Paint et Shaders sont pré-alloués.
 * - Deux modes :
 *     * FULL (8,80 s · 60 fps) : tracé progressif + souffle OLED qui s'éteint proprement vers #000000
 *     * FALLBACK (5,50 s) : fondu alpha léger sur logo statique + texte complet lisible, zéro halo
 */
class WelcomeOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val FULL_DURATION_MS = 8800L
        const val FALLBACK_DURATION_MS = 5500L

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

    private var animator: ValueAnimator? = null
    private var pendingStartRunnable: Runnable? = null
    private var elapsedSec: Float = 0f
    private var isFallbackMode: Boolean = false
    private var geometryReady: Boolean = false
    private var onFinishedCallback: (() -> Unit)? = null

    // Géométrie pré-allouée (Variante A — coordonnée source 220×220)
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

    private var logoCenterX = 0f
    private var logoCenterY = 0f
    private var logoScale = 1f
    private var sparkX = 0f
    private var sparkY = 0f
    private var sparkRadius = 4.5f
    private var msgBaselineY = 0f
    private var subBaselineY = 0f
    private var totalMsgWidth = 0f
    private var leadWidth = 0f
    private var msgGapPx = 0f

    private val backdropPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
        color = 0xFF93C5FD.toInt()
    }
    private val strokeStandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xB8F4F5F7.toInt()
    }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val leadTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFCFD5E2.toInt()
        textAlign = Paint.Align.LEFT
    }
    private val strongTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.LEFT
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x57F4F5F7
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.24f
    }

    init {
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
        val logoSize = 224f * s
        logoScale = logoSize / 220f
        logoCenterX = w * 0.5f
        logoCenterY = h * 0.43f

        val ox = logoCenterX - logoSize * 0.5f
        val oy = logoCenterY - logoSize * 0.5f
        fun px(x: Float) = ox + x * logoScale
        fun py(y: Float) = oy + y * logoScale

        // 1. Demi-cadre supérieur-gauche (M 146 52 H 50 C 37.8 52 28 61.8 28 74 V 136 C 28 148.2 37.8 158 50 158 H 72)
        pathTopLeft.reset()
        pathTopLeft.moveTo(px(146f), py(52f))
        pathTopLeft.lineTo(px(50f), py(52f))
        pathTopLeft.cubicTo(px(37.8f), py(52f), px(28f), py(61.8f), px(28f), py(74f))
        pathTopLeft.lineTo(px(28f), py(136f))
        pathTopLeft.cubicTo(px(28f), py(148.2f), px(37.8f), py(158f), px(50f), py(158f))
        pathTopLeft.lineTo(px(72f), py(158f))
        measureTopLeft.setPath(pathTopLeft, false)
        lenTopLeft = measureTopLeft.length

        // 2. Demi-cadre inférieur-droit (M 74 158 H 170 C 182.2 158 192 148.2 192 136 V 74 C 192 61.8 182.2 52 170 52 H 164)
        pathBottomRight.reset()
        pathBottomRight.moveTo(px(74f), py(158f))
        pathBottomRight.lineTo(px(170f), py(158f))
        pathBottomRight.cubicTo(px(182.2f), py(158f), px(192f), py(148.2f), px(192f), py(136f))
        pathBottomRight.lineTo(px(192f), py(74f))
        pathBottomRight.cubicTo(px(192f), py(61.8f), px(182.2f), py(52f), px(170f), py(52f))
        pathBottomRight.lineTo(px(164f), py(52f))
        measureBottomRight.setPath(pathBottomRight, false)
        lenBottomRight = measureBottomRight.length

        // 3. Coupe prismatique diagonale (M 68 140 L 146 66)
        pathDiagonal.reset()
        pathDiagonal.moveTo(px(68f), py(140f))
        pathDiagonal.lineTo(px(146f), py(66f))
        measureDiagonal.setPath(pathDiagonal, false)
        lenDiagonal = measureDiagonal.length

        // 4. Socle minimaliste (M 80 178 H 140)
        pathStand.reset()
        pathStand.moveTo(px(80f), py(178f))
        pathStand.lineTo(px(140f), py(178f))
        measureStand.setPath(pathStand, false)
        lenStand = measureStand.length

        // 5. Facette prismatique interne
        pathFacet.reset()
        pathFacet.moveTo(px(48f), py(146f))
        pathFacet.lineTo(px(138f), py(60f))
        pathFacet.lineTo(px(174f), py(60f))
        pathFacet.lineTo(px(174f), py(146f))
        pathFacet.close()

        sparkX = px(146f)
        sparkY = py(66f)
        sparkRadius = 4.5f * logoScale

        strokeTopPaint.strokeWidth = 8.5f * logoScale
        strokeBottomPaint.strokeWidth = 8.5f * logoScale
        strokeDiagPaint.strokeWidth = 4.5f * logoScale
        strokeStandPaint.strokeWidth = 6.0f * logoScale

        strokeTopPaint.shader = LinearGradient(
            px(28f), py(48f), px(192f), py(162f),
            intArrayOf(Color.WHITE, 0xFFE5ECFF.toInt(), 0xFF93C5FD.toInt()),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        facetPaint.shader = LinearGradient(
            px(60f), py(54f), px(174f), py(156f),
            Color.argb(36, 255, 255, 255),
            Color.argb(5, 147, 197, 253),
            Shader.TileMode.CLAMP
        )

        backdropPaint.shader = RadialGradient(
            logoCenterX, logoCenterY, maxOf(w, h) * 0.44f,
            intArrayOf(
                Color.argb(72, 44, 54, 128),
                Color.argb(34, 16, 18, 44),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        auraPaint.shader = RadialGradient(
            logoCenterX, logoCenterY, logoSize * 0.95f,
            intArrayOf(
                Color.argb(62, 147, 197, 253),
                Color.argb(30, 91, 124, 250),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.40f, 1f),
            Shader.TileMode.CLAMP
        )

        val baseMsgSize = 54f * s
        subTextPaint.textSize = 18f * s
        measurePhraseLayout(w, s, baseMsgSize)

        msgBaselineY = logoCenterY + logoSize * 0.5f + 98f * s
        subBaselineY = msgBaselineY + 52f * s
    }

    private fun measurePhraseLayout(w: Int, s: Float, baseMsgSize: Float) {
        val lead = currentPhrase.lead
        val strong = currentPhrase.strong
        var msgSize = baseMsgSize
        leadTextPaint.textSize = msgSize
        strongTextPaint.textSize = msgSize
        msgGapPx = if (lead.isEmpty()) 0f else 16f * s
        leadWidth = if (lead.isEmpty()) 0f else leadTextPaint.measureText(lead)
        var strongWidth = strongTextPaint.measureText(strong)
        totalMsgWidth = leadWidth + msgGapPx + strongWidth

        val maxWidth = w * 0.86f
        if (totalMsgWidth > maxWidth && maxWidth > 0f) {
            val fitRatio = maxWidth / totalMsgWidth
            msgSize = baseMsgSize * fitRatio
            leadTextPaint.textSize = msgSize
            strongTextPaint.textSize = msgSize
            msgGapPx = if (lead.isEmpty()) 0f else 16f * s * fitRatio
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
            onFinished()
            return
        }
        isFallbackMode = decision == WelcomeAnimDecision.FALLBACK
        onFinishedCallback = onFinished
        elapsedSec = 0f
        alpha = 1f
        visibility = VISIBLE
        if (width > 0 && height > 0) {
            prepareGeometry(width, height)
        } else {
            geometryReady = false
        }

        val totalMs = if (isFallbackMode) FALLBACK_DURATION_MS else FULL_DURATION_MS
        invalidate()

        // Attend que la vue soit réellement mesurée/affichée (évite de consommer les premières frames pendant le boot à froid)
        val startRunnable = Runnable {
            pendingStartRunnable = null
            if (visibility != VISIBLE) return@Runnable
            if (!geometryReady && width > 0 && height > 0) {
                prepareGeometry(width, height)
            }
            elapsedSec = 0f
            animator = ValueAnimator.ofFloat(0f, totalMs / 1000f).apply {
                duration = totalMs
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    elapsedSec = anim.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        if (!cancelled) {
                            visibility = GONE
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
            postDelayed(startRunnable, 80L)
        }
    }

    fun cancelAndHide() {
        cancelAnimationOnly()
        visibility = GONE
        releaseNativeResources()
        val cb = onFinishedCallback
        onFinishedCallback = null
        cb?.invoke()
    }

    /** Libère immédiatement les shaders Skia et Path natifs quand l'overlay est masqué. */
    fun releaseNativeResources() {
        geometryReady = false
        backdropPaint.shader = null
        auraPaint.shader = null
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

        val t = elapsedSec
        if (isFallbackMode) {
            drawFallbackFrame(canvas, t)
        } else {
            drawFullFrame(canvas, t)
        }
    }

    private fun drawFallbackFrame(canvas: Canvas, t: Float) {
        // Mode léger (score GPU < 6 · 5,50 s) : zéro halo, zéro tracé PathMeasure, uniquement des fondus alpha.
        // 0,00–0,90 s : apparition douce du logo statique
        // 0,45–1,45 s : apparition du slogan complet
        // 1,45–4,55 s : maintien lisible (~3,1 s)
        // 4,55–5,50 s : extinction progressive vers #000000
        val fadeOut = if (t > 4.55f) 1f - easeInOut(((t - 4.55f) / 0.95f).coerceIn(0f, 1f)) else 1f
        if (fadeOut <= 0.004f) return

        val logoAlpha = (easeOut((t / 0.90f).coerceIn(0f, 1f)) * fadeOut).coerceIn(0f, 1f)
        if (logoAlpha > 0.004f) {
            val logoAlphaInt = (logoAlpha * 255f).toInt()
            facetPaint.alpha = logoAlphaInt
            canvas.drawPath(pathFacet, facetPaint)

            strokeTopPaint.alpha = logoAlphaInt
            canvas.drawPath(pathTopLeft, strokeTopPaint)
            strokeBottomPaint.alpha = logoAlphaInt
            canvas.drawPath(pathBottomRight, strokeBottomPaint)
            strokeDiagPaint.alpha = logoAlphaInt
            canvas.drawPath(pathDiagonal, strokeDiagPaint)
            strokeStandPaint.alpha = (logoAlpha * 184f).toInt()
            canvas.drawPath(pathStand, strokeStandPaint)
        }

        val textAlpha = (easeOut(((t - 0.45f) / 1.00f).coerceIn(0f, 1f)) * fadeOut).coerceIn(0f, 1f)
        if (textAlpha > 0.004f) {
            val textAlphaInt = (textAlpha * 255f).toInt()
            val startX = (width - totalMsgWidth) * 0.5f
            leadTextPaint.alpha = textAlphaInt
            strongTextPaint.alpha = textAlphaInt
            subTextPaint.alpha = (textAlpha * 87f).toInt()
            if (currentPhrase.lead.isNotEmpty()) {
                canvas.drawText(currentPhrase.lead, startX, msgBaselineY, leadTextPaint)
            }
            canvas.drawText(currentPhrase.strong, startX + leadWidth + msgGapPx, msgBaselineY, strongTextPaint)
            canvas.drawText(msgSub, width * 0.5f, subBaselineY, subTextPaint)
        }
    }

    private fun drawFullFrame(canvas: Canvas, t: Float) {
        // 7,5 s – 8,8 s : extinction progressive vers #000000
        val exitAlpha = if (t > 7.50f) 1f - easeInOut(((t - 7.50f) / 1.30f).coerceIn(0f, 1f)) else 1f
        if (exitAlpha <= 0.004f) return

        // 1. Souffle de fond OLED + halo : montée (2,4 s – 5,2 s), respiration douce (5,2 s – 7,5 s), extinction (7,5 s – 8,8 s)
        val glowBreath = 0.88f + 0.12f * sin((t - 4.6f) * 2.1f)
        val backdropRise = easeOut(((t - 2.00f) / 2.60f).coerceIn(0f, 1f))
        val backdropFade = if (t > 7.35f) 1f - easeInOut(((t - 7.35f) / 1.25f).coerceIn(0f, 1f)) else 1f
        val backdropA = (backdropRise * glowBreath * backdropFade * exitAlpha).coerceIn(0f, 1f)
        if (backdropA > 0.004f) {
            backdropPaint.alpha = (backdropA * 255f).toInt()
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backdropPaint)
        }
        val auraRise = easeOut(((t - 2.40f) / 2.40f).coerceIn(0f, 1f))
        val auraFade = if (t > 7.25f) 1f - easeInOut(((t - 7.25f) / 1.25f).coerceIn(0f, 1f)) else 1f
        val auraA = (auraRise * glowBreath * auraFade * exitAlpha).coerceIn(0f, 1f)
        if (auraA > 0.004f) {
            auraPaint.alpha = (auraA * 255f).toInt()
            canvas.drawCircle(logoCenterX, logoCenterY, logoScale * 210f, auraPaint)
        }

        // 2. Logo Variante A (0,0 s – 2,8 s : tracé lent et fluide du Prisme + settle scale 0.94 -> 1.00)
        val logoEnter = easeOutExpo(((t - 0.08f) / 2.40f).coerceIn(0f, 1f))
        val curLogoScale = 0.94f + 0.06f * logoEnter
        val exitShiftY = if (t > 7.50f) -18f * logoScale * (1f - exitAlpha) else 0f

        canvas.save()
        canvas.translate(0f, exitShiftY)
        canvas.scale(curLogoScale, curLogoScale, logoCenterX, logoCenterY)

        val facetA = easeOut(((t - 1.65f) / 1.60f).coerceIn(0f, 1f)) * exitAlpha
        if (facetA > 0.004f) {
            facetPaint.alpha = (facetA * 255f).toInt()
            canvas.drawPath(pathFacet, facetPaint)
        }

        drawSegment(canvas, measureTopLeft, lenTopLeft, easeOutExpo(((t - 0.10f) / 2.00f).coerceIn(0f, 1f)), strokeTopPaint, exitAlpha)
        drawSegment(canvas, measureBottomRight, lenBottomRight, easeOutExpo(((t - 0.50f) / 1.85f).coerceIn(0f, 1f)), strokeBottomPaint, exitAlpha)
        drawSegment(canvas, measureDiagonal, lenDiagonal, easeOutExpo(((t - 1.00f) / 1.55f).coerceIn(0f, 1f)), strokeDiagPaint, exitAlpha)
        drawSegment(canvas, measureStand, lenStand, easeOutExpo(((t - 1.40f) / 1.40f).coerceIn(0f, 1f)), strokeStandPaint, exitAlpha * 0.72f)

        val sparkA = bellEnvelope(t, 1.95f, 3.10f, 6.80f) * exitAlpha
        if (sparkA > 0.004f) {
            sparkPaint.alpha = (sparkA * 230f).toInt()
            canvas.drawCircle(sparkX, sparkY, sparkRadius, sparkPaint)
        }
        canvas.restore()

        // 3. Message rotatif (2,4 s – 5,2 s, maintenu jusqu'à 7,5 s)
        val startX = (width - totalMsgWidth) * 0.5f
        val riseDist = 14f * logoScale
        val hasLead = currentPhrase.lead.isNotEmpty()

        if (hasLead) {
            val leadP = easeOutExpo(((t - 2.50f) / 1.20f).coerceIn(0f, 1f))
            if (leadP > 0.004f) {
                leadTextPaint.alpha = (leadP * exitAlpha * 255f).toInt()
                canvas.drawText(currentPhrase.lead, startX, msgBaselineY + riseDist * (1f - leadP) + exitShiftY, leadTextPaint)
            }
        }

        val strongStartSec = if (hasLead) 3.30f else 2.50f
        val strongP = easeOutExpo(((t - strongStartSec) / 1.30f).coerceIn(0f, 1f))
        if (strongP > 0.004f) {
            strongTextPaint.alpha = (strongP * exitAlpha * 255f).toInt()
            canvas.drawText(
                currentPhrase.strong,
                startX + leadWidth + msgGapPx,
                msgBaselineY + riseDist * (1f - strongP) + exitShiftY,
                strongTextPaint
            )
        }

        val subP = easeOut(((t - 4.30f) / 0.90f).coerceIn(0f, 1f))
        if (subP > 0.004f) {
            subTextPaint.alpha = (subP * exitAlpha * 87f).toInt()
            canvas.drawText(msgSub, width * 0.5f, subBaselineY + (8f * logoScale) * (1f - subP) + exitShiftY, subTextPaint)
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
        if (progress <= 0.001f || totalLen <= 0f || alphaFactor <= 0.004f) return
        scratchPath.reset()
        measure.getSegment(0f, totalLen * progress, scratchPath, true)
        paint.alpha = (alphaFactor * 255f).toInt().coerceIn(0, 255)
        canvas.drawPath(scratchPath, paint)
    }

    private fun easeOutExpo(x: Float): Float {
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        return 1f - (1f - x).pow(3.4f)
    }

    private fun easeOut(x: Float): Float {
        val u = x.coerceIn(0f, 1f)
        return 1f - (1f - u) * (1f - u)
    }

    private fun easeInOut(x: Float): Float {
        val u = x.coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    private fun bellEnvelope(t: Float, start: Float, peak: Float, end: Float): Float {
        if (t <= start || t >= end) return 0f
        return if (t <= peak) {
            easeOut((t - start) / (peak - start))
        } else {
            1f - easeInOut((t - peak) / (end - peak))
        }
    }
}
