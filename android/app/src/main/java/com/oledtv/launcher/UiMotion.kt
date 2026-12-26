package com.oledtv.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.ScrollView
import kotlin.math.abs

/**
 * Micro-interactions composite-only (translation, scale, rotation, alpha) calibrées pour Android TV :
 * - Courbes ease-out réactives (< 300 ms)
 * - Indicateur de focus glissant avec étirement directionnel (bord avant en avance, arrière qui rattrape)
 * - Interrupteur écrasé (squishy toggle) avec rebond tactile
 * - Transitions origin-aware (pivot ancré sur le déclencheur)
 * - Inclinaison magnétique selon la vitesse de navigation D-pad
 */
object UiMotion {

    @Volatile
    var reducedMotion: Boolean = false

    /**
     * Mode anti-overdraw automatique quand le score GPU <= 4/9 :
     * coupe élévation/ombres, scale et withLayer() (FBO hardware) sur les tuiles au focus,
     * en gardant uniquement la bordure nette de focus ultra réactive.
     */
    @Volatile
    var lowGpuTileMode: Boolean = false

    val EASE_OUT = PathInterpolator(0.23f, 1f, 0.32f, 1f)
    val EASE_IN_OUT = PathInterpolator(0.77f, 0f, 0.175f, 1f)
    val FAST_OUT_SLOW_IN = PathInterpolator(0.4f, 0f, 0.2f, 1f)
    val DECELERATE = DecelerateInterpolator(1.6f)
    val SPRING_SOFT = OvershootInterpolator(1.6f)
    val SPRING_SQUISH = OvershootInterpolator(2.1f)

    /**
     * Calcule la vitesse normalisée [0f..1f] d'une navigation D-pad rapide (testable hors Android).
     */
    fun dpadVelocityFactor(elapsedMs: Long): Float {
        if (elapsedMs <= 0L || elapsedMs >= 280L) return 0f
        return ((280L - elapsedMs).toFloat() / 220f).coerceIn(0f, 1f)
    }

    /**
     * Calcule l'angle d'inclinaison (degrés) et le décalage magnétique (dp) selon la direction (-1 / +1)
     * et la vitesse [0f..1f] (testable hors Android).
     */
    fun computeMagneticTilt(direction: Int, velocity: Float): Pair<Float, Float> {
        if (direction == 0 || velocity <= 0.05f) return 0f to 0f
        val dir = if (direction > 0) 1f else -1f
        val rotationDeg = dir * (1.7f * velocity)
        val shiftDp = dir * (4.5f * velocity)
        return rotationDeg to shiftDp
    }

    /**
     * Anime une entrée de panneau/menu en ancrant le pivot sur la vue déclencheuse (menu qui sait d'où il vient).
     */
    fun animateOriginReveal(
        target: View,
        anchor: View? = null,
        fromScale: Float = 0.93f,
        durationMs: Long = 220L
    ) {
        target.animate().cancel()
        target.visibility = View.VISIBLE
        if (reducedMotion) {
            target.alpha = 1f
            target.scaleX = 1f
            target.scaleY = 1f
            return
        }
        target.alpha = 0f
        target.scaleX = fromScale
        target.scaleY = fromScale
        target.post {
            if (anchor != null && anchor.isAttachedToWindow && target.width > 0 && target.height > 0) {
                val anchorLoc = IntArray(2)
                val targetLoc = IntArray(2)
                anchor.getLocationInWindow(anchorLoc)
                target.getLocationInWindow(targetLoc)
                val px = (anchorLoc[0] + anchor.width * 0.5f - targetLoc[0]).coerceIn(0f, target.width.toFloat())
                val py = (anchorLoc[1] + anchor.height * 0.5f - targetLoc[1]).coerceIn(0f, target.height.toFloat())
                target.pivotX = px
                target.pivotY = py
            } else if (target.width > 0 && target.height > 0) {
                target.pivotX = target.width.toFloat()
                target.pivotY = target.height * 0.15f
            }
            target.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(durationMs)
                .setInterpolator(EASE_OUT)
                .start()
        }
    }

    /**
     * Transition douce d'un sous-menu de réglages ancrée verticalement sur la ligne cliquée.
     */
    fun animateSubmenuTransition(
        listContainer: View,
        pivotYRatio: Float = 0.25f,
        forward: Boolean = true
    ) {
        listContainer.animate().cancel()
        if (reducedMotion) {
            listContainer.alpha = 1f
            listContainer.translationX = 0f
            listContainer.scaleX = 1f
            listContainer.scaleY = 1f
            return
        }
        val density = listContainer.resources.displayMetrics.density
        val startTx = (if (forward) 14f else -14f) * density
        listContainer.alpha = 0f
        listContainer.translationX = startTx
        listContainer.scaleX = 0.97f
        listContainer.scaleY = 0.97f
        listContainer.post {
            if (listContainer.width > 0 && listContainer.height > 0) {
                listContainer.pivotX = listContainer.width * 0.5f
                listContainer.pivotY = (listContainer.height * pivotYRatio).coerceIn(0f, listContainer.height.toFloat())
            }
            listContainer.animate()
                .alpha(1f)
                .translationX(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200L)
                .setInterpolator(EASE_OUT)
                .start()
        }
    }

    /**
     * Applique un focus propre sans overshoot ni secouement, accéléré GPU via withLayer().
     */
    fun animateTileFocus(
        tileBox: View,
        hasFocus: Boolean,
        direction: Int = 0,
        velocity: Float = 0f,
        density: Float = 1f
    ) {
        tileBox.animate().cancel()
        tileBox.rotation = 0f
        tileBox.translationX = 0f
        tileBox.translationY = 0f
        if (lowGpuTileMode) {
            tileBox.elevation = 0f
            tileBox.scaleX = 1f
            tileBox.scaleY = 1f
            return
        }
        val targetScale = if (hasFocus) 1.04f else 1f
        if (reducedMotion) {
            tileBox.scaleX = targetScale
            tileBox.scaleY = targetScale
            return
        }
        tileBox.animate()
            .scaleX(targetScale)
            .scaleY(targetScale)
            .setDuration(if (hasFocus) 140L else 120L)
            .setInterpolator(FAST_OUT_SLOW_IN)
            .withLayer()
            .start()
    }

    /**
     * Configure l'état visuel d'un interrupteur (squishy toggle) et joue l'animation d'écrasement si demandé.
     */
    fun bindSquishyToggle(
        track: View,
        thumb: View,
        checked: Boolean,
        focused: Boolean,
        animate: Boolean,
        density: Float
    ) {
        val trackW = (46f * density)
        val trackH = (26f * density)
        val thumbSize = (20f * density)
        val inset = (3f * density)
        val travel = trackW - thumbSize - inset * 2f
        val targetTx = if (checked) travel else 0f

        val trackColor = when {
            checked && focused -> 0xFF16A34A.toInt()
            checked -> 0xFF22C55E.toInt()
            focused -> 0x380B0E14
            else -> 0x29FFFFFF
        }
        val strokeColor = when {
            focused -> 0x330B0E14
            else -> 0x26FFFFFF
        }
        val trackDrawable = ((track.background as? GradientDrawable)?.mutate() as? GradientDrawable)
            ?: GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = trackH * 0.5f
                track.background = this
            }
        trackDrawable.setColor(trackColor)
        trackDrawable.setStroke((1f * density).toInt().coerceAtLeast(1), strokeColor)
        track.invalidate()

        if (thumb.background !is GradientDrawable) {
            thumb.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }

        thumb.animate().cancel()
        if (!animate || reducedMotion) {
            thumb.translationX = targetTx
            thumb.scaleX = 1f
            thumb.scaleY = 1f
            return
        }

        // Phase 1 : écrasement horizontal (squish) + déplacement rapide, Phase 2 : rebond vers la forme ronde
        val startTx = if (checked) 0f else travel
        thumb.translationX = startTx
        thumb.scaleX = 1.28f
        thumb.scaleY = 0.78f
        thumb.animate()
            .translationX(targetTx)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(230L)
            .setInterpolator(SPRING_SQUISH)
            .start()
    }

    /**
     * Anime l'indicateur vertical glissant dans les réglages avec une transition décélérée propre.
     */
    class SlidingIndicatorController(private val indicator: View) {
        private var currentTop = -1f
        private var currentBottom = -1f
        var scrollLocked: Boolean = false
            private set

        fun setScrollLocked(locked: Boolean) {
            scrollLocked = locked
            if (locked) {
                indicator.animate().cancel()
            }
        }

        fun reset() {
            indicator.animate().cancel()
            scrollLocked = false
            currentTop = -1f
            currentBottom = -1f
            indicator.visibility = View.INVISIBLE
        }

        fun moveTo(targetView: View, instant: Boolean = false) {
            val inset = 6f * indicator.resources.displayMetrics.density
            val targetTop = targetView.top + inset
            val targetBottom = (targetView.bottom - inset).coerceAtLeast(targetTop + 12f)
            val baseHeight = indicator.height.takeIf { it > 0 }?.toFloat()
                ?: (28f * indicator.resources.displayMetrics.density)
            val targetH = (targetBottom - targetTop).coerceAtLeast(6f)
            val targetScaleY = targetH / baseHeight

            indicator.animate().cancel()
            indicator.pivotY = 0f

            if (reducedMotion || scrollLocked || instant || currentTop < 0f || currentBottom <= currentTop) {
                currentTop = targetTop
                currentBottom = targetBottom
                indicator.visibility = View.VISIBLE
                indicator.alpha = 1f
                indicator.translationY = targetTop
                indicator.scaleY = targetScaleY
                return
            }

            currentTop = targetTop
            currentBottom = targetBottom
            indicator.visibility = View.VISIBLE
            indicator.alpha = 1f
            indicator.animate()
                .translationY(targetTop)
                .scaleY(targetScaleY)
                .setDuration(140L)
                .setInterpolator(DECELERATE)
                .withLayer()
                .start()
        }
    }
}

/**
 * ScrollView dédié aux paramètres : désactive le scroll automatique concurrent du système
 * lors des changements de focus D-pad afin d'éviter toute saccade.
 */
class SmoothSettingsScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ScrollView(context, attrs, defStyleAttr) {
    init {
        isSmoothScrollingEnabled = false
    }

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect?): Int = 0
}
