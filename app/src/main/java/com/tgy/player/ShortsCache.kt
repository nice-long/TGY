package com.tgy.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/** Tải trước phần đầu Shorts vào bộ nhớ đệm 100MB. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object ShortsCache {
    private var cache: SimpleCache? = null

    @Synchronized
    private fun factory(c: Context): CacheDataSource.Factory {
        val store = cache ?: SimpleCache(
            File(c.cacheDir, "shorts"),
            LeastRecentlyUsedCacheEvictor(100L * 1024 * 1024),
            StandaloneDatabaseProvider(c)
        ).also { cache = it }
        return CacheDataSource.Factory()
            .setCache(store)
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(c))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun source(c: Context, value: String): MediaSource {
        val progressive = ProgressiveMediaSource.Factory(factory(c))
        val parts = value.split("\n").map { progressive.createMediaSource(MediaItem.fromUri(it)) }
        return if (parts.size > 1) MergingMediaSource(parts[0], parts[1]) else parts[0]
    }

    fun prefetch(c: Context, scope: CoroutineScope, value: String) {
        if (value.isBlank()) return
        scope.launch(Dispatchers.IO) {
            value.split("\n").forEachIndexed { i, url ->
                runCatching {
                    val spec = DataSpec.Builder().setUri(Uri.parse(url))
                        .setLength(if (i == 0) 1_500_000L else 250_000L).build()
                    CacheWriter(factory(c).createDataSource(), spec, null, null).cache()
                }
            }
        }
    }
}
