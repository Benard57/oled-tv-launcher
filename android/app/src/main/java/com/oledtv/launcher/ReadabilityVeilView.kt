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
 * Voile de lisibilité statique (haut gauche sous l'horloge + bas sous les rangées).
 * Mis en cache matériel : peint une seule fois.
 */
class ReadabilityVeilView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val radialPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linearPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ovalMatrix = Matrix()

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val cx = w * (330f / 1920f)
        val cy = h * (200f / 1080f)
        val rx = w * (1050f / 1920f)
        val ry = h * (460f / 1080f)

        val radial = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                Color.argb(140, 0, 0, 0),
                Color.argb(71, 0, 0, 0),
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
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), radialPaint)
        canvas.drawRect(0f, height * 0.28f, width.toFloat(), height.toFloat(), linearPaint)
    }
}
