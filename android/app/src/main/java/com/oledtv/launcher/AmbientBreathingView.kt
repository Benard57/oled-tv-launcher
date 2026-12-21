package com.oledtv.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Voile d'ambiance très lent (respiration + dérive douce de 2 nappes radiales)
 * pour éviter toute image de fond parfaitement statique sur dalle OLED.
 * Zéro allocation par frame (matrices et shaders réutilisés).
 */
class AmbientBreathingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var phaseSec: Float = 0f
    private var breathingActive: Boolean = true

    private val washPaintA = Paint(Paint.ANTI_ALIAS_FLAG)
    private val washPaintB = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrixA = Matrix()
    private val matrixB = Matrix()
    private var shaderA: RadialGradient? = null
    private var shaderB: RadialGradient? = null

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setBreathingEnabled(enabled: Boolean) {
        breathingActive = enabled
        visibility = if (enabled) VISIBLE else GONE
    }

    fun updatePhase(elapsedSeconds: Float) {
        if (!breathingActive || visibility != VISIBLE) return
        phaseSec = elapsedSeconds
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        shaderA = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                Color.argb(46, 56, 128, 255),
                Color.argb(18, 42, 92, 220),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        washPaintA.shader = shaderA

        shaderB = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                Color.argb(40, 148, 86, 255),
                Color.argb(16, 98, 52, 196),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP
        )
        washPaintB.shader = shaderB
    }

    override fun onDraw(canvas: Canvas) {
        if (!breathingActive) return
        val w = width.toFloat()
        val h = height.toFloat()
        val sA = shaderA ?: return
        val sB = shaderB ?: return

        val twoPi = (2.0 * PI).toFloat()
        val tA = phaseSec * twoPi / 44f
        val tB = phaseSec * twoPi / 59f

        // Nappe bleu nuit / azur qui dérive doucement en haut à gauche / centre
        val cxA = w * (0.28f + 0.14f * sin(tA.toDouble()).toFloat())
        val cyA = h * (0.24f + 0.10f * cos((tA * 0.7f).toDouble()).toFloat())
        val rxA = w * (0.48f + 0.06f * sin((tA * 0.5f).toDouble()).toFloat())
        val ryA = h * (0.44f + 0.05f * cos((tA * 0.6f).toDouble()).toFloat())
        matrixA.reset()
        matrixA.setScale(rxA, ryA)
        matrixA.postTranslate(cxA, cyA)
        sA.setLocalMatrix(matrixA)
        washPaintA.alpha = (145 + (75f * (0.5f + 0.5f * sin(tA.toDouble()).toFloat())).toInt())
            .coerceIn(110, 230)
        canvas.drawRect(0f, 0f, w, h, washPaintA)

        // Nappe violette subtile en contre-phase vers la droite
        val cxB = w * (0.76f + 0.12f * cos(tB.toDouble()).toFloat())
        val cyB = h * (0.40f + 0.14f * sin((tB * 0.8f).toDouble()).toFloat())
        val rxB = w * (0.44f + 0.06f * cos((tB * 0.6f).toDouble()).toFloat())
        val ryB = h * (0.46f + 0.05f * sin((tB * 0.5f).toDouble()).toFloat())
        matrixB.reset()
        matrixB.setScale(rxB, ryB)
        matrixB.postTranslate(cxB, cyB)
        sB.setLocalMatrix(matrixB)
        washPaintB.alpha = (135 + (70f * (0.5f + 0.5f * cos(tB.toDouble()).toFloat())).toInt())
            .coerceIn(100, 220)
        canvas.drawRect(0f, 0f, w, h, washPaintB)
    }
}
