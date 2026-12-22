package com.tgy.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

object StoryboardPreviewCache {
    private val sheetCache = object : LruCache<String, Bitmap>(8) {}

    fun getCachedFrame(frameset: StoryboardFrameset, posMs: Long): Pair<Int, Bitmap?>? {
        val frameIdx = frameIndexFor(frameset, posMs)
        val perPage = (frameset.framesPerPageX * frameset.framesPerPageY).coerceAtLeast(1)
        val pageIdx = frameIdx / perPage
        val url = frameset.urls.getOrNull(pageIdx) ?: return null
        val sheet = sheetCache.get(url) ?: return frameIdx to null
        return frameIdx to cropFrame(sheet, frameset, frameIdx % perPage)
    }

    suspend fun loadFrame(frameset: StoryboardFrameset, posMs: Long): Bitmap? = withContext(Dispatchers.IO) {
        val frameIdx = frameIndexFor(frameset, posMs)
        val perPage = (frameset.framesPerPageX * frameset.framesPerPageY).coerceAtLeast(1)
        val pageIdx = frameIdx / perPage
        val url = frameset.urls.getOrNull(pageIdx) ?: return@withContext null
        val sheet = sheetCache.get(url) ?: downloadSheet(url)?.also { sheetCache.put(url, it) } ?: return@withContext null
        cropFrame(sheet, frameset, frameIdx % perPage)
    }

    private fun frameIndexFor(frameset: StoryboardFrameset, posMs: Long): Int {
        val dur = frameset.durationPerFrameMs.coerceAtLeast(1).toLong()
        return (posMs.coerceAtLeast(0L) / dur).toInt().coerceIn(0, (frameset.totalCount - 1).coerceAtLeast(0))
    }

    private fun cropFrame(sheet: Bitmap, frameset: StoryboardFrameset, indexInPage: Int): Bitmap? {
        return runCatching {
            val cols = frameset.framesPerPageX.coerceAtLeast(1)
            val rows = frameset.framesPerPageY.coerceAtLeast(1)
            val col = indexInPage % cols
            val row = indexInPage / cols
            // Scale in case downloaded sprite resolution differs from declared metadata
            val cellW = (sheet.width.toFloat() / cols).coerceAtLeast(1f)
            val cellH = (sheet.height.toFloat() / rows).coerceAtLeast(1f)
            val left = (col * cellW).toInt().coerceIn(0, (sheet.width - 1).coerceAtLeast(0))
            val top = (row * cellH).toInt().coerceIn(0, (sheet.height - 1).coerceAtLeast(0))
            val w = cellW.toInt().coerceAtLeast(1).coerceAtMost(sheet.width - left)
            val h = cellH.toInt().coerceAtLeast(1).coerceAtMost(sheet.height - top)
            Bitmap.createBitmap(sheet, left, top, w, h)
        }.getOrNull()
    }

    private fun downloadSheet(rawUrl: String): Bitmap? {
        val url = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            conn.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
