package com.tgy.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.util.LruCache
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

/** Ảnh đại diện kênh, cắt tròn. */
object Avatar {
    private val cache get() = Images.cache
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun load(view: ImageView, url: String) {
        view.scaleType = ImageView.ScaleType.CENTER_CROP
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) = outline.setOval(0, 0, v.width, v.height)
        }
        view.clipToOutline = true
        view.setBackgroundResource(R.drawable.bg_thumb_placeholder)
        view.tag = url
        val cached = if (url.isBlank()) null else cache.get(url)
        view.setImageBitmap(cached)
        if (cached != null || url.isBlank()) return
        scope.launch {
            val bmp = runCatching { Images.download(url, 128) }.getOrNull()
                ?: return@launch
            cache.put(url, bmp)
            withContext(Dispatchers.Main) {
                if (view.tag == url) view.setImageBitmap(bmp)
            }
        }
    }
}
