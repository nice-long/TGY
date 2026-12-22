package com.tgy.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin

/**
 * Tab transition overlay following the exact 3 -> 2 -> 1 sketch sequence:
 * - Phase 1 (0.00 -> 0.30): Dripping edge at the top and sharp spikes at the bottom creep in.
 * - Phase 2 (0.30 -> 0.58): Drips flow deeply downward & spikes shoot high upward to cover the screen
 *   (the underlying tab switches silently at peak cover ~0.52).
 * - Phase 3 (0.58 -> 1.00): Crisscrossing neon lightning/slash streaks burst across and fade out,
 *   revealing the new tab underneath.
 */
class TabTransitionOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val deepFill = Color.parseColor("#0A0A0F")
    private val neonPink = Color.parseColor("#FF3B9A")
    private val neonPinkSoft = Color.parseColor("#FF79C6")

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = deepFill
        style = Paint.Style.FILL
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 59, 154)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val topDripPath = Path()
    private val bottomSpikePath = Path()

    private var progress = 0f
    private var hasSwapped = false
    private var animator: ValueAnimator? = null
    private var onMidSwap: (() -> Unit)? = null

    init {
        isClickable = false
        isFocusable = false
    }

    fun playTransition(onMidSwapAction: () -> Unit) {
        // Cancel previous animation cleanly; if swap hadn't run yet, run it immediately
        if (animator?.isRunning == true && !hasSwapped) {
            onMidSwap?.invoke()
            hasSwapped = true
        }
        animator?.cancel()

        onMidSwap = onMidSwapAction
        hasSwapped = false
        progress = 0f
        visibility = VISIBLE
        alpha = 1f

        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 560L
            interpolator = Fps24(560L)
            addUpdateListener { va ->
                progress = va.animatedValue as Float
                if (!hasSwapped && progress >= 0.52f) {
                    hasSwapped = true
                    onMidSwap?.invoke()
                }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!hasSwapped) {
                        hasSwapped = true
                        onMidSwap?.invoke()
                    }
                    visibility = GONE
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val p = progress

        // Curtain coverage factor: rises 0 -> 1 during phase 1 & 2, fades out during phase 3
        val curtainProgress = when {
            p < 0.52f -> (p / 0.52f).coerceIn(0f, 1f)
            else -> 1f
        }
        val curtainAlpha = when {
            p < 0.58f -> 1f
            else -> (1f - ((p - 0.58f) / 0.34f)).coerceIn(0f, 1f)
        }

        // Smooth ease-in-out curve for top drips and bottom spikes
        val easedCover = curtainProgress * curtainProgress * (3f - 2f * curtainProgress)

        if (curtainAlpha > 0.01f) {
            val baseReach = h * (0.14f + easedCover * 0.48f)

            // 1. Top dripping curtain (Image 3 -> Image 2)
            topDripPath.reset()
            topDripPath.moveTo(0f, 0f)
            topDripPath.lineTo(w, 0f)
            val dripDepths = floatArrayOf(0.55f, 1.05f, 0.48f, 1.28f, 0.62f, 0.96f, 0.58f)
            val segs = dripDepths.size
            val stepX = w / segs
            topDripPath.lineTo(w, baseReach * 0.55f)
            for (i in segs - 1 downTo 0) {
                val xRight = (i + 1) * stepX
                val xLeft = i * stepX
                val xMid = (xRight + xLeft) / 2f
                val depthY = (baseReach * dripDepths[i]).coerceAtMost(h * 0.72f)
                val waistY = (baseReach * 0.48f).coerceAtMost(h * 0.48f)
                topDripPath.cubicTo(
                    xRight - stepX * 0.15f, depthY * 0.95f,
                    xMid + stepX * 0.22f, depthY * 1.08f,
                    xMid, depthY
                )
                topDripPath.cubicTo(
                    xMid - stepX * 0.22f, depthY * 1.08f,
                    xLeft + stepX * 0.15f, waistY,
                    xLeft, waistY
                )
            }
            topDripPath.close()

            // 2. Bottom sharp spikes curtain (Image 3 -> Image 2)
            bottomSpikePath.reset()
            bottomSpikePath.moveTo(0f, h)
            val spikeHeights = floatArrayOf(0.62f, 1.08f, 0.52f, 1.32f, 0.66f, 1.12f, 0.58f, 0.94f)
            val sStep = w / spikeHeights.size
            for (i in spikeHeights.indices) {
                val xPeak = (i + 0.5f) * sStep
                val xValley = (i + 1f) * sStep
                val peakY = (h - baseReach * spikeHeights[i]).coerceAtLeast(h * 0.28f)
                val valleyY = (h - baseReach * 0.44f).coerceAtLeast(h * 0.52f)
                bottomSpikePath.lineTo(xPeak, peakY)
                bottomSpikePath.lineTo(xValley, valleyY)
            }
            bottomSpikePath.lineTo(w, h)
            bottomSpikePath.close()

            fillPaint.alpha = (curtainAlpha * 245).toInt()
            canvas.drawPath(topDripPath, fillPaint)
            canvas.drawPath(bottomSpikePath, fillPaint)

            glowPaint.strokeWidth = 7.5f * density
            glowPaint.color = Color.argb((curtainAlpha * 140).toInt(), 255, 59, 154)
            canvas.drawPath(topDripPath, glowPaint)
            canvas.drawPath(bottomSpikePath, glowPaint)

            corePaint.strokeWidth = 2.2f * density
            corePaint.color = Color.argb((curtainAlpha * 240).toInt(), 255, 255, 255)
            canvas.drawPath(topDripPath, corePaint)
            canvas.drawPath(bottomSpikePath, corePaint)
        }

        // 3. Crisscrossing neon slash streaks bursting across screen (Image 1)
        if (p >= 0.44f) {
            val slashP = ((p - 0.44f) / 0.56f).coerceIn(0f, 1f)
            val slashAlpha = sin(slashP * Math.PI).toFloat().coerceIn(0f, 1f)
            if (slashAlpha > 0.01f) {
                val strokes = arrayOf(
                    floatArrayOf(0.16f, 0.00f, 0.68f, 0.52f),
                    floatArrayOf(0.88f, 0.06f, 0.24f, 0.56f),
                    floatArrayOf(0.04f, 0.40f, 0.96f, 0.46f),
                    floatArrayOf(0.32f, 0.02f, 0.42f, 0.96f),
                    floatArrayOf(0.08f, 0.72f, 0.58f, 0.26f),
                    floatArrayOf(0.92f, 0.70f, 0.46f, 0.28f),
                    floatArrayOf(0.22f, 0.98f, 0.74f, 0.44f)
                )

                val drawFrac = (slashP * 1.45f).coerceIn(0f, 1f)
                for (i in strokes.indices) {
                    val s = strokes[i]
                    val x1 = s[0] * w
                    val y1 = s[1] * h
                    val x2 = x1 + (s[2] * w - x1) * drawFrac
                    val y2 = y1 + (s[3] * h - y1) * drawFrac

                    glowPaint.strokeWidth = (8.0f - (i % 3) * 1.2f) * density
                    glowPaint.color = Color.argb((slashAlpha * 165).toInt(), 255, 59, 154)
                    canvas.drawLine(x1, y1, x2, y2, glowPaint)

                    corePaint.strokeWidth = (2.6f - (i % 2) * 0.6f) * density
                    corePaint.color = if (i % 2 == 0) {
                        Color.argb((slashAlpha * 250).toInt(), 255, 255, 255)
                    } else {
                        Color.argb((slashAlpha * 240).toInt(), 255, 121, 198)
                    }
                    canvas.drawLine(x1, y1, x2, y2, corePaint)
                }
            }
        }
    }
}
