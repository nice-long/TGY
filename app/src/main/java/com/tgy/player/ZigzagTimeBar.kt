package com.tgy.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.TimeBar
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.max
import kotlin.math.min

/**
 * Custom sharp zigzag / lightning TimeBar for TGY Player.
 * Replaces Media3's default flat progress bar with an angular neon-pink sawtooth line
 * and a diamond scrubber thumb.
 */
@UnstableApi
class ZigzagTimeBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), TimeBar {

    private val listeners = CopyOnWriteArraySet<TimeBar.OnScrubListener>()

    private var duration: Long = 0L
    private var position: Long = 0L
    private var bufferedPosition: Long = 0L
    private var scrubPosition: Long = 0L
    private var isScrubbing: Boolean = false
    private var keyTimeIncrement: Long = 10_000L
    var onScrubPreviewChanged: ((isScrubbing: Boolean, positionMs: Long, fraction: Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val amplitude = 4.5f * density
    private val segmentWidth = 9f * density
    private val thumbHalf = 6.5f * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.SQUARE
        color = Color.parseColor("#383850")
    }

    private val bufferedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.SQUARE
        color = Color.WHITE
    }

    private val playedGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.SQUARE
        color = Color.parseColor("#3DFF3B9A")
    }

    private val scrubPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.SQUARE
        color = Color.parseColor("#CCFF9BD2")
    }

    private val playedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.SQUARE
        color = Color.parseColor("#FF3B9A")
    }

    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#F5F5FA")
    }

    private val thumbStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        strokeJoin = Paint.Join.MITER
        color = Color.parseColor("#FF3B9A")
    }

    private val zigzagPath = Path()
    private val diamondPath = Path()

    private fun buildZigzagPath(startX: Float, endX: Float, centerY: Float) {
        zigzagPath.reset()
        if (endX <= startX) return
        var x = startX
        var up = true
        zigzagPath.moveTo(x, centerY)
        while (x < endX) {
            val nextX = min(x + segmentWidth, endX)
            val ratio = (nextX - x) / segmentWidth
            val targetY = if (nextX == endX && ratio < 0.99f) {
                centerY + (if (up) -amplitude else amplitude) * ratio
            } else {
                centerY + if (up) -amplitude else amplitude
            }
            zigzagPath.lineTo(nextX, targetY)
            x = nextX
            up = !up
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = paddingLeft + thumbHalf
        val right = width - paddingRight - thumbHalf
        val barWidth = max(0f, right - left)
        if (barWidth <= 0f) return

        val cy = height / 2f
        val dur = if (duration > 0L) duration.toFloat() else 1f
        val curFrac = if (duration > 0L) (position.toFloat() / dur).coerceIn(0f, 1f) else 0f
        val scrubFrac = if (duration > 0L) (scrubPosition.toFloat() / dur).coerceIn(0f, 1f) else 0f
        val bufferedFrac = if (duration > 0L) (bufferedPosition.toFloat() / dur).coerceIn(0f, 1f) else 0f

        val curX = left + barWidth * curFrac
        val playedX = if (isScrubbing) left + barWidth * scrubFrac else curX
        val bufferedX = left + barWidth * bufferedFrac

        // Full background zigzag
        buildZigzagPath(left, right, cy)
        canvas.drawPath(zigzagPath, bgPaint)

        // Buffered zigzag clipped to bufferedX
        if (bufferedX > left) {
            canvas.save()
            canvas.clipRect(left - 2f, 0f, bufferedX, height.toFloat())
            canvas.drawPath(zigzagPath, bufferedPaint)
            canvas.restore()
        }

        // Played neon zigzag with soft outer glow (up to current playback position)
        if (curX > left) {
            canvas.save()
            canvas.clipRect(left - 2f, 0f, curX, height.toFloat())
            canvas.drawPath(zigzagPath, playedGlowPaint)
            canvas.drawPath(zigzagPath, playedPaint)
            canvas.restore()
        }

        // Light-pink preview segment between current playback position and scrub position
        if (isScrubbing && kotlin.math.abs(playedX - curX) > 1f) {
            val sLeft = min(curX, playedX)
            val sRight = max(curX, playedX)
            canvas.save()
            canvas.clipRect(sLeft - 1f, 0f, sRight + 1f, height.toFloat())
            canvas.drawPath(zigzagPath, scrubPreviewPaint)
            canvas.restore()
        }

        // Sharp diamond thumb
        val r = if (isScrubbing) thumbHalf * 1.18f else thumbHalf
        diamondPath.reset()
        diamondPath.moveTo(playedX, cy - r)
        diamondPath.lineTo(playedX + r, cy)
        diamondPath.lineTo(playedX, cy + r)
        diamondPath.lineTo(playedX - r, cy)
        diamondPath.close()
        canvas.drawPath(diamondPath, thumbFillPaint)
        canvas.drawPath(diamondPath, thumbStrokePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || duration <= 0L) return false
        val left = paddingLeft + thumbHalf
        val right = width - paddingRight - thumbHalf
        val barWidth = max(1f, right - left)
        val frac = ((event.x - left) / barWidth).coerceIn(0f, 1f)
        val pos = (frac * duration).toLong()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                isScrubbing = true
                scrubPosition = pos
                listeners.forEach { it.onScrubStart(this, scrubPosition) }
                onScrubPreviewChanged?.invoke(true, scrubPosition, frac)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isScrubbing) {
                    scrubPosition = pos
                    listeners.forEach { it.onScrubMove(this, scrubPosition) }
                    onScrubPreviewChanged?.invoke(true, scrubPosition, frac)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isScrubbing) {
                    isScrubbing = false
                    val canceled = event.actionMasked == MotionEvent.ACTION_CANCEL
                    scrubPosition = pos
                    listeners.forEach { it.onScrubStop(this, scrubPosition, canceled) }
                    onScrubPreviewChanged?.invoke(false, scrubPosition, frac)
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun addListener(listener: TimeBar.OnScrubListener) {
        listeners.add(listener)
    }

    override fun removeListener(listener: TimeBar.OnScrubListener) {
        listeners.remove(listener)
    }

    override fun setKeyTimeIncrement(time: Long) {
        keyTimeIncrement = time
    }

    override fun setKeyCountIncrement(count: Int) {
        // Not needed
    }

    override fun setPosition(position: Long) {
        this.position = position.coerceAtLeast(0L)
        if (!isScrubbing) invalidate()
    }

    override fun setBufferedPosition(bufferedPosition: Long) {
        this.bufferedPosition = bufferedPosition.coerceAtLeast(0L)
        invalidate()
    }

    override fun setDuration(duration: Long) {
        this.duration = duration.coerceAtLeast(0L)
        invalidate()
    }

    override fun getPreferredUpdateDelay(): Long = 100L

    override fun setAdGroupTimesMs(
        adGroupTimesMs: LongArray?,
        playedAdGroups: BooleanArray?,
        adGroupCount: Int
    ) {
        // Ads are not rendered in TGY Player
    }
}
