package com.tgy.player

import android.animation.TimeInterpolator
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.floor

/** Giật khung 24 hình/giây kiểu anime: giữ nguyên tư thế cho tới khung kế tiếp. */
class Fps24(
    durationMs: Long,
    private val base: TimeInterpolator = LinearInterpolator()
) : TimeInterpolator {
    private val frames = (durationMs * 24f / 1000f).coerceAtLeast(1f)

    override fun getInterpolation(input: Float): Float =
        base.getInterpolation(if (input >= 1f) 1f else floor(input * frames) / frames)
}

/** Nhấn thì bẹp xuống, thả ra bật nảy quá đà. Trả về false để click vẫn chạy. */
fun View.animeTap(squashX: Float = 1.06f, squashY: Float = 0.86f) {
    setOnTouchListener { v, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(squashX).scaleY(squashY)
                .setDuration(85L).setInterpolator(Fps24(85L)).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f)
                .setDuration(333L).setInterpolator(Fps24(333L, OvershootInterpolator(4f))).start()
        }
        false
    }
}
