package com.tgy.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class LocalLibrary(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("tgy_library", Context.MODE_PRIVATE)

    companion object {
        const val KEY_HISTORY = "history"
        const val KEY_LIKED = "liked"
        const val KEY_SAVED = "saved"
        const val KEY_DOWNLOADS = "downloads"
        const val KEY_PLAYLISTS = "playlists"
        const val KEY_LOCAL_MUSIC = "local_music"
        private const val KEY_PLAYLIST_MAP = "playlist_map_json"
        private const val KEY_HIDDEN_LOCAL = "hidden_local_urls"

        private const val KEY_COOLDOWN_MAP = "watched_cooldown_map"
        private const val KEY_EARLY_SKIP_MAP = "early_skip_map"

        const val COOLDOWN_MS = 24L * 60L * 60L * 1000L
        const val EARLY_SKIP_THRESHOLD_MS = 15_000L
        private const val MAX_LIST_ITEMS = 100
        private const val MAX_COOLDOWN_ENTRIES = 300
    }

    fun getList(key: String): MutableList<VideoCard> {
        val raw = prefs.getString(key, "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
        val result = mutableListOf<VideoCard>()
        val seenKeys = HashSet<String>()
        var hadDuplicates = false

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val rawUrl = obj.optString("url", "")
            if (rawUrl.isBlank()) {
                hadDuplicates = true
                continue
            }
            val dedupKey = YouTubeUrlUtils.dedupKey(rawUrl)
            if (!seenKeys.add(dedupKey)) {
                hadDuplicates = true
                continue
            }
            val normalizedUrl = YouTubeUrlUtils.normalizeUrl(rawUrl)
            if (normalizedUrl != rawUrl) hadDuplicates = true
            result.add(
                VideoCard(
                    title = obj.optString("title", "Video"),
                    url = normalizedUrl,
                    channel = obj.optString("channel", ""),
                    thumbnailUrl = obj.optString("thumbnailUrl", ""),
                    durationSec = obj.optLong("durationSec", -1L),
                    lastWatchedAt = obj.optLong("lastWatchedAt", 0L),
                    isLive = obj.optBoolean("isLive", false)
                )
            )
        }

        if (hadDuplicates) {
            saveList(key, result)
        }
        return result
    }

    private fun saveList(key: String, items: List<VideoCard>) {
        val arr = JSONArray()
        items.take(MAX_LIST_ITEMS).forEach { item ->
            val obj = JSONObject()
                .put("title", item.title)
                .put("url", YouTubeUrlUtils.normalizeUrl(item.url))
                .put("channel", item.channel)
                .put("thumbnailUrl", item.thumbnailUrl)
                .put("durationSec", item.durationSec)
                .put("lastWatchedAt", item.lastWatchedAt)
                .put("isLive", item.isLive)
            arr.put(obj)
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    fun addToHistory(item: VideoCard, nowMs: Long = System.currentTimeMillis()) {
        val normalizedUrl = YouTubeUrlUtils.normalizeUrl(item.url)
        val key = YouTubeUrlUtils.dedupKey(normalizedUrl)
        val list = getList(KEY_HISTORY)
        list.removeAll { YouTubeUrlUtils.dedupKey(it.url) == key }
        list.add(0, item.copy(url = normalizedUrl, lastWatchedAt = nowMs))
        saveList(KEY_HISTORY, list)
        markWatched(normalizedUrl, nowMs)
    }

    fun addToDownloads(item: VideoCard) {
        val normalizedUrl = YouTubeUrlUtils.normalizeUrl(item.url)
        val key = YouTubeUrlUtils.dedupKey(normalizedUrl)
        val list = getList(KEY_DOWNLOADS)
        list.removeAll { YouTubeUrlUtils.dedupKey(it.url) == key }
        list.add(0, item.copy(url = normalizedUrl))
        saveList(KEY_DOWNLOADS, list)
    }

    fun clearKey(key: String) {
        if (key == KEY_HISTORY) {
            prefs.edit()
                .putString(KEY_HISTORY, "[]")
                .putString(KEY_COOLDOWN_MAP, "{}")
                .putString(KEY_EARLY_SKIP_MAP, "{}")
                .apply()
        } else {
            prefs.edit().putString(key, "[]").apply()
        }
    }

    fun contains(key: String, url: String): Boolean {
        val targetKey = YouTubeUrlUtils.dedupKey(url)
        return getList(key).any { YouTubeUrlUtils.dedupKey(it.url) == targetKey }
    }

    fun toggle(key: String, item: VideoCard): Boolean {
        val normalizedUrl = YouTubeUrlUtils.normalizeUrl(item.url)
        val targetKey = YouTubeUrlUtils.dedupKey(normalizedUrl)
        val list = getList(key)
        val existed = list.removeAll { YouTubeUrlUtils.dedupKey(it.url) == targetKey }
        if (!existed) {
            list.add(0, item.copy(url = normalizedUrl))
        }
        saveList(key, list)
        return !existed
    }

    private fun readTimestampMap(prefKey: String, nowMs: Long): MutableMap<String, Long> {
        val raw = prefs.getString(prefKey, "{}") ?: "{}"
        val obj = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        val map = mutableMapOf<String, Long>()
        var dirty = false
        val iter = obj.keys()
        while (iter.hasNext()) {
            val k = iter.next()
            val ts = obj.optLong(k, 0L)
            if (ts > 0L && nowMs - ts < COOLDOWN_MS) {
                map[k] = ts
            } else {
                dirty = true
            }
        }
        if (dirty) {
            writeTimestampMap(prefKey, map)
        }
        return map
    }

    private fun writeTimestampMap(prefKey: String, map: Map<String, Long>) {
        val sorted = if (map.size > MAX_COOLDOWN_ENTRIES) {
            map.entries.sortedByDescending { it.value }.take(MAX_COOLDOWN_ENTRIES)
        } else {
            map.entries
        }
        val obj = JSONObject()
        for ((k, v) in sorted) {
            obj.put(k, v)
        }
        prefs.edit().putString(prefKey, obj.toString()).apply()
    }

    fun markWatched(url: String, nowMs: Long = System.currentTimeMillis()) {
        val key = YouTubeUrlUtils.dedupKey(url)
        if (key.isBlank()) return
        val map = readTimestampMap(KEY_COOLDOWN_MAP, nowMs)
        map[key] = nowMs
        writeTimestampMap(KEY_COOLDOWN_MAP, map)
    }

    fun markEarlySkip(url: String, nowMs: Long = System.currentTimeMillis()) {
        val key = YouTubeUrlUtils.dedupKey(url)
        if (key.isBlank()) return
        val skipMap = readTimestampMap(KEY_EARLY_SKIP_MAP, nowMs)
        skipMap[key] = nowMs
        writeTimestampMap(KEY_EARLY_SKIP_MAP, skipMap)
        markWatched(url, nowMs)
    }

    fun getActiveHiddenKeys(nowMs: Long = System.currentTimeMillis()): Set<String> {
        val hidden = HashSet<String>()
        hidden.addAll(readTimestampMap(KEY_COOLDOWN_MAP, nowMs).keys)
        hidden.addAll(readTimestampMap(KEY_EARLY_SKIP_MAP, nowMs).keys)
        // Bảo đảm lịch sử cũ có lastWatchedAt trong 24h cũng được tính nhất quán
        for (card in getList(KEY_HISTORY)) {
            if (card.lastWatchedAt > 0L && nowMs - card.lastWatchedAt < COOLDOWN_MS) {
                hidden.add(YouTubeUrlUtils.dedupKey(card.url))
            }
        }
        hidden.removeAll(WatchProgress.keys(appContext))
        return hidden
    }

    /**
     * Lọc trùng Tầng 1 (11 ký tự Video ID) + Tầng 3 (ẩn video đã xem/skip trong 24h qua).
     * Nếu sessionShownKeys không rỗng (khi Refresh Trang chủ), video chưa hiện lượt trước
     * sẽ được đẩy lên trên để tránh lặp cảm giác cũ khi làm mới.
     */
    fun filterFeed(
        rawItems: List<VideoCard>,
        excludeKey: String? = null,
        hideRecent24h: Boolean = false,
        sessionShownKeys: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis()
    ): FeedFilterResult {
        val seen = HashSet<String>()
        val deduped = ArrayList<VideoCard>(rawItems.size)
        var removedDup = 0

        for (item in rawItems) {
            if (item.url.isBlank()) {
                removedDup++
                continue
            }
            val key = YouTubeUrlUtils.dedupKey(item.url)
            if (excludeKey != null && key == excludeKey) {
                removedDup++
                continue
            }
            if (!seen.add(key)) {
                removedDup++
                continue
            }
            deduped.add(item.copy(url = YouTubeUrlUtils.normalizeUrl(item.url)))
        }

        val hiddenKeys = if (hideRecent24h) getActiveHiddenKeys(nowMs) else emptySet()
        var hiddenCount = 0
        val afterCooldown = if (hiddenKeys.isEmpty()) {
            deduped
        } else {
            deduped.filter { card ->
                val hide = YouTubeUrlUtils.dedupKey(card.url) in hiddenKeys
                if (hide) hiddenCount++
                !hide
            }
        }

        val ordered = if (sessionShownKeys.isEmpty()) {
            afterCooldown
        } else {
            val (seenBefore, fresh) = afterCooldown.partition {
                YouTubeUrlUtils.dedupKey(it.url) in sessionShownKeys
            }
            fresh + seenBefore
        }

        return FeedFilterResult(
            items = ordered,
            hiddenCount = hiddenCount,
            removedDuplicateCount = removedDup
        )
    }

    /** Xuất toàn bộ thư viện & lịch sử ra JSON để đồng bộ cloud. */
    fun exportJson(): JSONObject {
        return JSONObject()
            .put(KEY_HISTORY, JSONArray(prefs.getString(KEY_HISTORY, "[]") ?: "[]"))
            .put(KEY_LIKED, JSONArray(prefs.getString(KEY_LIKED, "[]") ?: "[]"))
            .put(KEY_SAVED, JSONArray(prefs.getString(KEY_SAVED, "[]") ?: "[]"))
            .put(KEY_PLAYLIST_MAP, JSONObject(prefs.getString(KEY_PLAYLIST_MAP, "{}") ?: "{}"))
    }

    /** Gộp dữ liệu từ cloud vào máy (không làm mất lịch sử cục bộ). */
    fun mergeFromJson(remote: JSONObject): Int {
        var addedTotal = 0
        val keys = listOf(KEY_HISTORY, KEY_LIKED, KEY_SAVED)
        for (key in keys) {
            val remoteArr = remote.optJSONArray(key) ?: continue
            val localList = getList(key)
            val byKey = LinkedHashMap<String, VideoCard>()
            for (item in localList) {
                byKey[YouTubeUrlUtils.dedupKey(item.url)] = item
            }
            for (i in 0 until remoteArr.length()) {
                val obj = remoteArr.optJSONObject(i) ?: continue
                val rawUrl = obj.optString("url", "")
                if (rawUrl.isBlank()) continue
                val normUrl = YouTubeUrlUtils.normalizeUrl(rawUrl)
                val dedup = YouTubeUrlUtils.dedupKey(normUrl)
                val remoteCard = VideoCard(
                    title = obj.optString("title", "Video"),
                    url = normUrl,
                    channel = obj.optString("channel", ""),
                    thumbnailUrl = obj.optString("thumbnailUrl", ""),
                    durationSec = obj.optLong("durationSec", -1L),
                    lastWatchedAt = obj.optLong("lastWatchedAt", 0L),
                    isLive = obj.optBoolean("isLive", false)
                )
                val existing = byKey[dedup]
                if (existing == null) {
                    byKey[dedup] = remoteCard
                    addedTotal++
                } else if (key == KEY_HISTORY && remoteCard.lastWatchedAt > existing.lastWatchedAt) {
                    byKey[dedup] = remoteCard
                }
            }
            val merged = if (key == KEY_HISTORY) {
                byKey.values.sortedByDescending { it.lastWatchedAt }
            } else {
                byKey.values.toList()
            }
            saveList(key, merged)
        }
        return addedTotal
    }

    fun getPlaylistNames(): List<String> {
        val obj = runCatching { JSONObject(prefs.getString(KEY_PLAYLIST_MAP, "{}") ?: "{}") }.getOrElse { JSONObject() }
        val names = mutableListOf<String>()
        val it = obj.keys()
        while (it.hasNext()) names.add(it.next())
        return names.sorted()
    }

    fun getPlaylistItems(name: String): MutableList<VideoCard> {
        val obj = runCatching { JSONObject(prefs.getString(KEY_PLAYLIST_MAP, "{}") ?: "{}") }.getOrElse { JSONObject() }
        val arr = obj.optJSONArray(name) ?: return mutableListOf()
        val out = mutableListOf<VideoCard>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url", "")
            if (url.isBlank()) continue
            out.add(
                VideoCard(
                    title = o.optString("title", "Video"),
                    url = YouTubeUrlUtils.normalizeUrl(url),
                    channel = o.optString("channel", ""),
                    thumbnailUrl = o.optString("thumbnailUrl", ""),
                    durationSec = o.optLong("durationSec", -1L),
                    lastWatchedAt = o.optLong("lastWatchedAt", 0L),
                    isLive = o.optBoolean("isLive", false)
                )
            )
        }
        return out
    }

    fun getAllPlaylistItemsFlattened(): List<VideoCard> {
        val seen = HashSet<String>()
        val out = mutableListOf<VideoCard>()
        for (name in getPlaylistNames()) {
            for (card in getPlaylistItems(name)) {
                val k = YouTubeUrlUtils.dedupKey(card.url)
                if (seen.add(k)) out.add(card.copy(channel = "[$name] ${card.channel}"))
            }
        }
        return out
    }

    fun createPlaylist(rawName: String): Boolean {
        val name = rawName.trim()
        if (name.isBlank()) return false
        val obj = runCatching { JSONObject(prefs.getString(KEY_PLAYLIST_MAP, "{}") ?: "{}") }.getOrElse { JSONObject() }
        if (obj.has(name)) return false
        obj.put(name, JSONArray())
        prefs.edit().putString(KEY_PLAYLIST_MAP, obj.toString()).apply()
        return true
    }

    fun addToPlaylist(name: String, item: VideoCard) {
        val obj = runCatching { JSONObject(prefs.getString(KEY_PLAYLIST_MAP, "{}") ?: "{}") }.getOrElse { JSONObject() }
        val arr = obj.optJSONArray(name) ?: JSONArray()
        val norm = YouTubeUrlUtils.normalizeUrl(item.url)
        val targetKey = YouTubeUrlUtils.dedupKey(norm)
        val newArr = JSONArray()
        newArr.put(
            JSONObject()
                .put("title", item.title)
                .put("url", norm)
                .put("channel", item.channel)
                .put("thumbnailUrl", item.thumbnailUrl)
                .put("durationSec", item.durationSec)
                .put("lastWatchedAt", item.lastWatchedAt)
                .put("isLive", item.isLive)
        )
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (YouTubeUrlUtils.dedupKey(o.optString("url", "")) != targetKey) newArr.put(o)
        }
        obj.put(name, newArr)
        prefs.edit().putString(KEY_PLAYLIST_MAP, obj.toString()).apply()
    }

    fun removeFromKey(key: String, url: String) {
        val targetKey = YouTubeUrlUtils.dedupKey(url)
        val list = getList(key)
        list.removeAll { YouTubeUrlUtils.dedupKey(it.url) == targetKey }
        saveList(key, list)
    }

    fun getHiddenLocalUrls(): Set<String> {
        val raw = prefs.getString(KEY_HIDDEN_LOCAL, "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
        val out = HashSet<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotBlank()) out.add(s)
        }
        return out
    }

    fun hideLocalMusic(url: String) {
        if (url.isBlank()) return
        val set = getHiddenLocalUrls().toMutableSet()
        set.add(url)
        val arr = JSONArray()
        set.forEach { arr.put(it) }
        prefs.edit().putString(KEY_HIDDEN_LOCAL, arr.toString()).apply()
    }

    fun removeFromPlaylist(name: String, url: String) {
        val obj = runCatching { JSONObject(prefs.getString(KEY_PLAYLIST_MAP, "{}") ?: "{}") }.getOrElse { JSONObject() }
        val arr = obj.optJSONArray(name) ?: return
        val targetKey = YouTubeUrlUtils.dedupKey(url)
        val newArr = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (YouTubeUrlUtils.dedupKey(o.optString("url", "")) != targetKey) newArr.put(o)
        }
        obj.put(name, newArr)
        prefs.edit().putString(KEY_PLAYLIST_MAP, obj.toString()).apply()
    }

    fun deletePlaylist(name: String) {
        val obj = runCatching { JSONObject(prefs.getString(KEY_PLAYLIST_MAP, "{}") ?: "{}") }.getOrElse { JSONObject() }
        if (obj.has(name)) {
            obj.remove(name)
            prefs.edit().putString(KEY_PLAYLIST_MAP, obj.toString()).apply()
        }
    }
}
