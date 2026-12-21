package com.tgy.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class LocalLibrary(context: Context) {
    private val prefs = context.getSharedPreferences("tgy_library", Context.MODE_PRIVATE)

    companion object {
        const val KEY_HISTORY = "history"
        const val KEY_LIKED = "liked"
        const val KEY_SAVED = "saved"
        const val KEY_DOWNLOADS = "downloads"
    }

    fun getList(key: String): MutableList<VideoCard> {
        val raw = prefs.getString(key, "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
        val result = mutableListOf<VideoCard>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            result.add(
                VideoCard(
                    title = obj.optString("title", "Video"),
                    url = obj.optString("url", ""),
                    channel = obj.optString("channel", ""),
                    thumbnailUrl = obj.optString("thumbnailUrl", ""),
                    durationSec = obj.optLong("durationSec", -1L)
                )
            )
        }
        return result
    }

    private fun saveList(key: String, items: List<VideoCard>) {
        val arr = JSONArray()
        items.take(100).forEach { item ->
            val obj = JSONObject()
                .put("title", item.title)
                .put("url", item.url)
                .put("channel", item.channel)
                .put("thumbnailUrl", item.thumbnailUrl)
                .put("durationSec", item.durationSec)
            arr.put(obj)
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    fun addToHistory(item: VideoCard) {
        val list = getList(KEY_HISTORY)
        list.removeAll { it.url == item.url }
        list.add(0, item)
        saveList(KEY_HISTORY, list)
    }

    fun addToDownloads(item: VideoCard) {
        val list = getList(KEY_DOWNLOADS)
        list.removeAll { it.url == item.url }
        list.add(0, item)
        saveList(KEY_DOWNLOADS, list)
    }

    fun clearKey(key: String) {
        prefs.edit().putString(key, "[]").apply()
    }

    fun contains(key: String, url: String): Boolean {
        return getList(key).any { it.url == url }
    }

    fun toggle(key: String, item: VideoCard): Boolean {
        val list = getList(key)
        val existed = list.removeAll { it.url == item.url }
        if (!existed) {
            list.add(0, item)
        }
        saveList(key, list)
        return !existed
    }
}
