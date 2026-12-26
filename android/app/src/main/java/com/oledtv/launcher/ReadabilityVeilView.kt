package com.oledtv.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/**
 * Voile de lisibilité adaptatif (scrim supérieur subtil sous l'horloge et la météo + dégradé bas sous les rangées).
 * S'adapte automatiquement aux fonds d'écran clairs (voile clair discret pour texte sombre) ou sombres.
 */
class ReadabilityVeilView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val topScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val radialPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linearPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ovalMatrix = Matrix()
    private var lightTopMode = false
    private var lowGpuMode = false

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    /**
     * En mode GPU modeste (score <= 4/9) : retire LAYER_TYPE_HARDWARE (évite un FBO plein écran)
     * et coupe le shader radial plein écran pour limiter l'overdraw.
     */
    fun setLowGpuMode(enabled: Boolean) {
        if (lowGpuMode == enabled) return
        lowGpuMode = enabled
        setLayerType(if (enabled) LAYER_TYPE_NONE else LAYER_TYPE_HARDWARE, null)
        if (width > 0 && height > 0) {
            rebuildShaders(width, height)
            invalidate()
        }
    }

    fun setLightTopMode(isLightTop: Boolean) {
        if (lightTopMode == isLightTop) return
        lightTopMode = isLightTop
        if (width > 0 && height > 0) {
            rebuildShaders(width, height)
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        rebuildShaders(w, h)
    }

    private fun rebuildShaders(w: Int, h: Int) {
        if (lightTopMode) {
            // Scrim clair très subtil en haut pour garantir un contraste net du texte sombre (#111111)
            topScrimPaint.shader = LinearGradient(
                0f, 0f, 0f, h * 0.27f,
                intArrayOf(
                    Color.argb(122, 255, 255, 255),
                    Color.argb(56, 255, 255, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            radialPaint.shader = null
        } else {
            // Scrim sombre subtil sur toute la largeur supérieure (horloge à gauche + météo à droite)
            topScrimPaint.shader = LinearGradient(
                0f, 0f, 0f, h * 0.28f,
                intArrayOf(
                    Color.argb(118, 0, 0, 0),
                    Color.argb(52, 0, 0, 0),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )

            val cx = w * (330f / 1920f)
            val cy = h * (200f / 1080f)
            val rx = w * (1050f / 1920f)
            val ry = h * (460f / 1080f)

            val radial = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    Color.argb(85, 0, 0, 0),
                    Color.argb(38, 0, 0, 0),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 0.75f),
                Shader.TileMode.CLAMP
            )
            ovalMatrix.reset()
            ovalMatrix.setScale(rx, ry)
            ovalMatrix.postTranslate(cx, cy)
            radial.setLocalMatrix(ovalMatrix)
            radialPaint.shader = radial
        }

        linearPaint.shader = LinearGradient(
            0f, h * 0.28f, 0f, h.toFloat(),
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(77, 0, 0, 0),
                Color.argb(158, 0, 0, 0)
            ),
            floatArrayOf(0f, 0.375f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height * 0.28f, topScrimPaint)
        if (!lightTopMode && !lowGpuMode && radialPaint.shader != null) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), radialPaint)
        }
        canvas.drawRect(0f, height * 0.28f, width.toFloat(), height.toFloat(), linearPaint)
    }
}
