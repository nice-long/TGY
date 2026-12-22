package com.tgy.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/** Tải trước phần đầu Shorts vào bộ nhớ đệm 120MB để lướt mượt và phát ngay. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object ShortsCache {
    @Volatile
    private var cache: SimpleCache? = null
    @Volatile
    private var dataSourceFactory: CacheDataSource.Factory? = null

    @Synchronized
    private fun factory(c: Context): CacheDataSource.Factory {
        dataSourceFactory?.let { return it }
        val appCtx = c.applicationContext
        val store = cache ?: SimpleCache(
            File(appCtx.cacheDir, "shorts"),
            LeastRecentlyUsedCacheEvictor(120L * 1024 * 1024),
            StandaloneDatabaseProvider(appCtx)
        ).also { cache = it }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(8_000)

        return CacheDataSource.Factory()
            .setCache(store)
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(appCtx, httpFactory))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .also { dataSourceFactory = it }
    }

    private fun isHlsUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains(".m3u8") || lower.contains("manifest/hls")
    }

    fun source(c: Context, value: String): MediaSource {
        val f = factory(c)
        val parts = value.split("\n").filter { it.isNotBlank() }.map { url ->
            val item = MediaItem.fromUri(url)
            if (isHlsUrl(url)) {
                HlsMediaSource.Factory(f).createMediaSource(item)
            } else {
                ProgressiveMediaSource.Factory(f).createMediaSource(item)
            }
        }
        return if (parts.size > 1) MergingMediaSource(parts[0], parts[1]) else parts[0]
    }

    fun prefetch(c: Context, scope: CoroutineScope, value: String) {
        if (value.isBlank()) return
        val urls = value.split("\n").filter { it.isNotBlank() && !isHlsUrl(it) }
        if (urls.isEmpty()) return
        val f = factory(c)
        urls.forEachIndexed { i, url ->
            scope.launch(Dispatchers.IO) {
                if (!isActive) return@launch
                runCatching {
                    val spec = DataSpec.Builder()
                        .setUri(Uri.parse(url))
                        .setLength(if (i == 0) 600_000L else 160_000L)
                        .build()
                    CacheWriter(f.createDataSource(), spec, null, null).cache()
                }
            }
        }
    }
}
