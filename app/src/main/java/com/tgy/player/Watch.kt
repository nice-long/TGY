package com.tgy.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Vị trí đang xem dở, lưu trên máy. */
object WatchProgress {
    private const val MAX = 150
    private fun prefs(c: Context) = c.getSharedPreferences("tgy_progress", Context.MODE_PRIVATE)

    fun save(c: Context, url: String, posMs: Long, durMs: Long) {
        if (durMs <= 0L || posMs < LocalLibrary.EARLY_SKIP_THRESHOLD_MS) return
        val key = YouTubeUrlUtils.dedupKey(url)
        val p = prefs(c)
        if (posMs > durMs * 0.95) {
            p.edit().remove(key).apply()
            return
        }
        p.edit().putString(key, "$posMs|$durMs|${System.currentTimeMillis()}").apply()
        if (p.all.size > MAX) {
            val oldest = p.all.minByOrNull { (it.value as? String)?.substringAfterLast('|')?.toLongOrNull() ?: 0L }
            oldest?.let { p.edit().remove(it.key).apply() }
        }
    }

    private fun parts(c: Context, url: String) =
        prefs(c).getString(YouTubeUrlUtils.dedupKey(url), null)?.split('|')

    fun position(c: Context, url: String): Long = parts(c, url)?.getOrNull(0)?.toLongOrNull() ?: 0L

    fun percent(c: Context, url: String): Int {
        val s = parts(c, url) ?: return 0
        val pos = s.getOrNull(0)?.toLongOrNull() ?: return 0
        val dur = s.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0 } ?: return 0
        return (pos * 100 / dur).toInt().coerceIn(1, 99)
    }

    fun keys(c: Context): Set<String> = prefs(c).all.keys
}

data class Followed(val url: String, val name: String, val seen: Set<String>, val avatar: String = "")

object Follows {
    private fun prefs(c: Context) = c.getSharedPreferences("tgy_follows", Context.MODE_PRIVATE)

    fun all(c: Context): List<Followed> = prefs(c).all.mapNotNull { (url, v) ->
        val o = runCatching { JSONObject(v as String) }.getOrNull() ?: return@mapNotNull null
        val a = o.optJSONArray("seen") ?: JSONArray()
        Followed(url, o.optString("name"), (0 until a.length()).map { a.getString(it) }.toSet(), o.optString("avatar"))
    }

    fun isFollowing(c: Context, url: String) = prefs(c).contains(url)

    fun setAvatar(c: Context, url: String, avatar: String) {
        if (avatar.isBlank()) return
        val o = runCatching { JSONObject(prefs(c).getString(url, null)!!) }.getOrNull() ?: return
        prefs(c).edit().putString(url, o.put("avatar", avatar).toString()).apply()
    }

    fun put(c: Context, url: String, name: String, videos: List<VideoCard>, avatar: String = "") {
        val oldAvatar = runCatching { JSONObject(prefs(c).getString(url, null)!!).optString("avatar") }.getOrDefault("")
        val seen = JSONArray(videos.take(40).map { YouTubeUrlUtils.dedupKey(it.url) })
        prefs(c).edit().putString(url, JSONObject().put("name", name).put("seen", seen)
            .put("avatar", avatar.ifBlank { oldAvatar }).toString()).apply()
    }

    fun remove(c: Context, url: String) = prefs(c).edit().remove(url).apply()

    /** Kiểm tra video mới mỗi khoảng 3 giờ (Android có thể trễ để tiết kiệm pin). */
    fun schedule(c: Context) {
        val req = PeriodicWorkRequestBuilder<FollowWorker>(3, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("tgy_follow", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

class FollowWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        val manager = c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("tgy_new", "Video mới", NotificationManager.IMPORTANCE_DEFAULT)
        )
        for (f in Follows.all(c)) {
            val page = YouTubeExtractor.channelVideos(f.url).getOrNull() ?: continue
            val videos = page.videos
            if (videos.isEmpty() || !Follows.isFollowing(c, f.url)) continue
            val fresh = videos.take(5).filter { YouTubeUrlUtils.dedupKey(it.url) !in f.seen }
            if (f.seen.isNotEmpty() && fresh.isNotEmpty()) {
                val video = fresh.first()
                val intent = Intent(c, MainActivity::class.java)
                    .setAction(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, video.url)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val tap = PendingIntent.getActivity(
                    c, f.url.hashCode(), intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val note = NotificationCompat.Builder(c, "tgy_new")
                    .setSmallIcon(R.drawable.ic_play_circle)
                    .setContentTitle("${f.name} có video mới")
                    .setContentText(video.title)
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .build()
                runCatching { manager.notify(f.url.hashCode(), note) }
            }
            Follows.put(c, f.url, f.name, videos, page.avatarUrl)
        }
        return Result.success()
    }
}
