package com.tgy.player

import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/** Nhấn thì bẹp xuống, thả ra bật nảy quá đà. Trả về false để click vẫn chạy. */
fun View.animeTap(squashX: Float = 1.06f, squashY: Float = 0.86f) {
    setOnTouchListener { v, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(squashX).scaleY(squashY)
                .setDuration(85L).setInterpolator(DecelerateInterpolator()).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f)
                .setDuration(333L).setInterpolator(OvershootInterpolator(4f)).start()
        }
        false
    }
}
