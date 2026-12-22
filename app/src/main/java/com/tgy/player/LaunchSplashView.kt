package com.tgy.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Cold-start splash animation for TGY Energy Player:
 * - Phase 1: Vertical speed streaks + rounded-square logo rushes upward with orbital motion arcs.
 * - Phase 2: Curved neon arcs spin tightly around the logo with anticipation tilt.
 * - Phase 3: Logo rapidly rotates and zooms massive ("xoay phóng to") while fading into the app.
 */
class LaunchSplashView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val neonPink = Color.parseColor("#FF3B9A")
    private val neonPinkSoft = Color.parseColor("#FF79C6")
    private val deepBg = Color.parseColor("#0A0A0F")

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = deepBg
        style = Paint.Style.FILL
    }

    private val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val arcGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 255, 59, 154)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val arcCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val logoBorderGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = neonPink
        style = Paint.Style.STROKE
    }

    private val logoBorderCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
    }

    private val logoBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0E0E16")
        style = Paint.Style.FILL
    }

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val logoRect = RectF()
    private val clipPath = Path()
    private val arcRect = RectF()

    private val logoBitmap: Bitmap? = runCatching {
        BitmapFactory.decodeResource(resources, R.drawable.logo_tgy_header)
    }.getOrNull()

    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var onFinished: (() -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
    }

    fun startAnimation(onEnd: () -> Unit) {
        onFinished = onEnd
        visibility = VISIBLE
        alpha = 1f
        progress = 0f

        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1280L
            interpolator = Fps24(1280L, PathInterpolator(0.22f, 0.0f, 0.18f, 1.0f))
            addUpdateListener { va ->
                progress = va.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    visibility = GONE
                    onFinished?.invoke()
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

        val density = resources.displayMetrics.density
        val cx = w / 2f
        val cy = h / 2f
        val p = progress

        // Background alpha fades out only during the final zoom phase (0.68 -> 1.0)
        val bgAlpha = if (p < 0.68f) 1f else (1f - ((p - 0.68f) / 0.32f)).coerceIn(0f, 1f)
        bgPaint.alpha = (bgAlpha * 255).toInt()
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Phase timelines
        val enterP = (p / 0.36f).coerceIn(0f, 1f)
        val holdP = ((p - 0.36f) / 0.26f).coerceIn(0f, 1f)
        val zoomP = ((p - 0.62f) / 0.38f).coerceIn(0f, 1f)

        // 1. Vertical rushing speed streaks underneath & behind the logo
        val streakAlpha = when {
            p < 0.30f -> enterP
            p < 0.68f -> 1f - ((p - 0.30f) / 0.38f) * 0.35f
            else -> (1f - zoomP) * 0.65f
        }.coerceIn(0f, 1f)

        if (streakAlpha > 0.01f) {
            val baseSize = min(w, h) * 0.34f
            val offsets = floatArrayOf(-0.42f, -0.22f, -0.06f, 0.14f, 0.38f)
            val lengths = floatArrayOf(0.55f, 0.85f, 0.72f, 0.95f, 0.60f)
            val widths = floatArrayOf(2.4f, 3.6f, 2.2f, 4.0f, 2.8f)

            for (i in offsets.indices) {
                val x = cx + offsets[i] * baseSize * 1.15f
                val drift = ((p * 2.1f) + i * 0.19f) % 1f
                val startY = cy + baseSize * 0.35f + drift * h * 0.08f
                val endY = startY + h * 0.32f * lengths[i]

                streakPaint.strokeWidth = widths[i] * density
                streakPaint.shader = LinearGradient(
                    x, startY, x, endY,
                    intArrayOf(
                        Color.argb((streakAlpha * 240).toInt(), 255, 59, 154),
                        Color.argb((streakAlpha * 180).toInt(), 255, 190, 225),
                        Color.argb(0, 255, 59, 154)
                    ),
                    floatArrayOf(0f, 0.35f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawLine(x, startY, x, endY, streakPaint)
            }
            streakPaint.shader = null
        }

        // 2. Curved orbital motion arcs around the logo
        val arcAlpha = when {
            p < 0.15f -> p / 0.15f
            p < 0.68f -> 1f
            else -> 1f - ((p - 0.68f) / 0.28f)
        }.coerceIn(0f, 1f)

        if (arcAlpha > 0.01f) {
            val baseSize = min(w, h) * 0.36f
            val arcScale = 1f + zoomP * 1.9f
            val spinBase = p * 260f + holdP * 45f

            val radii = floatArrayOf(baseSize * 0.78f, baseSize * 0.94f, baseSize * 1.12f)
            val sweeps = floatArrayOf(58f, 74f, 46f)
            val starts = floatArrayOf(-38f, 132f, 222f)

            for (i in radii.indices) {
                val r = radii[i] * arcScale
                arcRect.set(cx - r, cy - r, cx + r, cy + r)
                val dir = if (i % 2 == 0) 1f else -1f
                val startAngle = starts[i] + spinBase * dir

                arcGlowPaint.strokeWidth = (6.5f - i * 1.0f) * density
                arcGlowPaint.alpha = (arcAlpha * 115).toInt()
                canvas.drawArc(arcRect, startAngle, sweeps[i], false, arcGlowPaint)

                arcCorePaint.strokeWidth = (2.4f - i * 0.4f) * density
                arcCorePaint.color = if (i == 1) neonPinkSoft else Color.WHITE
                arcCorePaint.alpha = (arcAlpha * 235).toInt()
                canvas.drawArc(arcRect, startAngle, sweeps[i], false, arcCorePaint)
            }
        }

        // 3. Rounded-square Logo: rush up -> slight tilt charge -> spin & huge zoom-out
        val baseLogoSize = min(w, h) * 0.36f
        val easeOutBack = { t: Float ->
            val c1 = 1.70158f
            val c3 = c1 + 1f
            1f + c3 * Math.pow((t - 1f).toDouble(), 3.0).toFloat() + c1 * Math.pow((t - 1f).toDouble(), 2.0).toFloat()
        }

        val transY = (1f - easeOutBack(enterP)) * (h * 0.22f)
        val scale = when {
            p < 0.36f -> 0.52f + 0.48f * easeOutBack(enterP)
            p < 0.62f -> 1.0f + sin(holdP * Math.PI).toFloat() * 0.08f
            else -> 1.0f + (zoomP * zoomP) * 5.8f
        }
        val rotation = when {
            p < 0.36f -> -8f * (1f - enterP)
            p < 0.62f -> -12f * sin(holdP * Math.PI).toFloat()
            else -> -6f + (zoomP * zoomP) * 42f
        }
        val logoAlpha = if (p < 0.66f) 1f else (1f - ((p - 0.66f) / 0.34f)).coerceIn(0f, 1f)

        if (logoAlpha > 0.01f) {
            canvas.save()
            canvas.translate(cx, cy + transY)
            canvas.rotate(rotation)
            canvas.scale(scale, scale)

            val half = baseLogoSize / 2f
            val corner = baseLogoSize * 0.16f
            logoRect.set(-half, -half, half, half)

            // Outer neon glow frame
            logoBorderGlowPaint.strokeWidth = 7f * density
            logoBorderGlowPaint.alpha = (logoAlpha * 110).toInt()
            canvas.drawRoundRect(logoRect, corner, corner, logoBorderGlowPaint)

            // Solid dark background inside rounded square
            logoBgPaint.alpha = (logoAlpha * 255).toInt()
            canvas.drawRoundRect(logoRect, corner, corner, logoBgPaint)

            // Logo bitmap clipped cleanly inside rounded square
            if (logoBitmap != null) {
                clipPath.reset()
                clipPath.addRoundRect(logoRect, corner, corner, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                bitmapPaint.alpha = (logoAlpha * 255).toInt()
                canvas.drawBitmap(logoBitmap, null, logoRect, bitmapPaint)
                canvas.restore()
            }

            // Crisp neon pink border + thin white inner highlight
            logoBorderGlowPaint.strokeWidth = 2.6f * density
            logoBorderGlowPaint.alpha = (logoAlpha * 255).toInt()
            canvas.drawRoundRect(logoRect, corner, corner, logoBorderGlowPaint)

            logoBorderCorePaint.strokeWidth = 1.1f * density
            logoBorderCorePaint.alpha = (logoAlpha * 210).toInt()
            canvas.drawRoundRect(logoRect, corner, corner, logoBorderCorePaint)

            canvas.restore()
        }
    }
}
