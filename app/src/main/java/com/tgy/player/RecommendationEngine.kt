package com.tgy.player

import android.content.Context
import org.json.JSONObject
import kotlin.math.abs

/**
 * Engine gợi ý cục bộ thuần Kotlin (siêu nhẹ, không cần server/model nặng).
 * - Học sở thích từ hành vi: xem sâu, Like, Lưu, bỏ qua sớm (<15s)
 * - Học từ khóa bắc cầu (co-occurrence) từ video liên quan để đề xuất khác từ khóa gốc
 * - Hỗ trợ nhập Prompt gu cá nhân ("Ưu tiên ...; né ...")
 * - Hỗ trợ 3 mức độ mở rộng gu: Bám sát / Cân bằng / Khám phá rộng
 */
class RecommendationEngine(context: Context) {
    private val prefs = context.getSharedPreferences("tgy_ai_reco", Context.MODE_PRIVATE)

    companion object {
        const val MODE_FOCUSED = 0     // Bám sát gu (10% khám phá)
        const val MODE_BALANCED = 1    // Cân bằng (20% khám phá)
        const val MODE_EXPLORE = 2     // Khám phá rộng (35% khám phá)

        private const val KEY_PROMPT = "taste_prompt"
        private const val KEY_MODE = "explore_mode"
        private const val KEY_TERMS = "term_weights"
        private const val KEY_CHANNELS = "channel_weights"
        private const val KEY_BRIDGES = "bridge_terms"

        private const val MAX_TERMS = 180
        private const val MAX_CHANNELS = 100
        private const val MAX_BRIDGES = 180

        private val STOP_WORDS = setOf(
            "và", "của", "là", "có", "cho", "với", "trong", "một", "các", "những",
            "này", "đó", "không", "được", "như", "khi", "để", "từ", "theo", "tại",
            "nhạc", "bài", "video", "official", "mv", "lyrics", "lyric", "audio",
            "full", "hd", "4k", "ft", "feat", "prod", "by", "the", "and", "for",
            "with", "from", "this", "that", "your", "you", "new", "ver", "version",
            "music", "song", "clip", "shorts", "short", "live", "2024", "2025", "2026"
        )

        private val AVOID_MARKERS = listOf("né ", "không ", "ko ", "tránh ", "bỏ ", "ít ")
        private val PREFER_MARKERS = listOf("ưu tiên ", "thích ", "thêm ", "gợi ý ", "nhiều ", "muốn ")
    }

    fun getPrompt(): String = prefs.getString(KEY_PROMPT, "") ?: ""

    fun setPrompt(prompt: String) {
        prefs.edit().putString(KEY_PROMPT, prompt.trim()).apply()
    }

    fun getExploreMode(): Int = prefs.getInt(KEY_MODE, MODE_BALANCED)

    fun setExploreMode(mode: Int) {
        prefs.edit().putInt(KEY_MODE, mode.coerceIn(MODE_FOCUSED, MODE_EXPLORE)).apply()
    }

    fun getExploreModeLabel(mode: Int = getExploreMode()): String = when (mode) {
        MODE_FOCUSED -> "Bám sát"
        MODE_EXPLORE -> "Khám phá rộng"
        else -> "Cân bằng"
    }

    fun resetMemory() {
        prefs.edit()
            .remove(KEY_TERMS)
            .remove(KEY_CHANNELS)
            .remove(KEY_BRIDGES)
            .remove(KEY_PROMPT)
            .putInt(KEY_MODE, MODE_BALANCED)
            .apply()
    }

    fun statsSummary(): String {
        val terms = loadMap(KEY_TERMS).size
        val bridges = loadMap(KEY_BRIDGES).size
        val channels = loadMap(KEY_CHANNELS).size
        return "Đã học $terms từ khóa • $bridges từ bắc cầu • $channels kênh"
    }

    /**
     * Tách prompt người dùng thành 2 nhóm: ưu tiên (positive) & muốn né (negative).
     * Ví dụ: "Ưu tiên dark trap, remix chill; né ballad, quá ồn"
     */
    fun parsePrompt(raw: String = getPrompt()): Pair<List<String>, List<String>> {
        if (raw.isBlank()) return emptyList<String>() to emptyList()
        val positive = mutableListOf<String>()
        val negative = mutableListOf<String>()

        val clauses = raw.lowercase().split(Regex("[;,.\\n/]+"))
        for (clause in clauses) {
            val trimmed = clause.trim()
            if (trimmed.isEmpty()) continue
            val isAvoid = AVOID_MARKERS.any { trimmed.startsWith(it) }
            var cleaned = trimmed
            for (m in AVOID_MARKERS + PREFER_MARKERS) {
                if (cleaned.startsWith(m)) {
                    cleaned = cleaned.removePrefix(m).trim()
                }
            }
            if (cleaned.length >= 2) {
                if (isAvoid) negative.add(cleaned) else positive.add(cleaned)
            }
        }
        return positive.distinct() to negative.distinct()
    }

    fun extractTerms(title: String): List<String> {
        val clean = title.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
        val words = clean.split(Regex("\\s+")).filter { it.length >= 2 && it !in STOP_WORDS }
        val tokens = mutableListOf<String>()
        tokens.addAll(words.take(8))
        // Bigram ngắn giúp giữ cụm như "dark trap", "sped up", "type beat"
        for (i in 0 until minOf(words.size - 1, 5)) {
            tokens.add("${words[i]} ${words[i + 1]}")
        }
        return tokens.distinct()
    }

    /**
     * Ghi nhận khi mở & trích xuất video thành công, đồng thời học từ khóa bắc cầu từ danh sách liên quan.
     */
    fun recordVideoOpened(card: VideoCard, related: List<VideoCard>) {
        val terms = loadMap(KEY_TERMS)
        val channels = loadMap(KEY_CHANNELS)
        val bridges = loadMap(KEY_BRIDGES)

        val mainTerms = extractTerms(card.title)
        for (t in mainTerms) addWeight(terms, t, 1.0f)
        if (card.channel.isNotBlank()) addWeight(channels, card.channel.lowercase().trim(), 1.2f)

        // Học từ khóa bắc cầu từ các video liên quan (khác từ khóa gốc)
        val mainSet = mainTerms.toHashSet()
        for (rel in related.take(12)) {
            for (rt in extractTerms(rel.title)) {
                if (rt !in mainSet) {
                    addWeight(bridges, rt, 0.7f)
                }
            }
        }

        saveMap(KEY_TERMS, terms, MAX_TERMS)
        saveMap(KEY_CHANNELS, channels, MAX_CHANNELS)
        saveMap(KEY_BRIDGES, bridges, MAX_BRIDGES)
    }

    fun recordPositiveSignal(card: VideoCard, weight: Float) {
        val terms = loadMap(KEY_TERMS)
        val channels = loadMap(KEY_CHANNELS)
        for (t in extractTerms(card.title)) addWeight(terms, t, weight)
        if (card.channel.isNotBlank()) addWeight(channels, card.channel.lowercase().trim(), weight * 1.2f)
        saveMap(KEY_TERMS, terms, MAX_TERMS)
        saveMap(KEY_CHANNELS, channels, MAX_CHANNELS)
    }

    fun recordEarlySkip(title: String, channel: String) {
        val terms = loadMap(KEY_TERMS)
        val channels = loadMap(KEY_CHANNELS)
        for (t in extractTerms(title)) addWeight(terms, t, -1.5f)
        if (channel.isNotBlank()) addWeight(channels, channel.lowercase().trim(), -2.0f)
        saveMap(KEY_TERMS, terms, MAX_TERMS)
        saveMap(KEY_CHANNELS, channels, MAX_CHANNELS)
    }

    /**
     * Chấm điểm và sắp xếp lại danh sách ứng viên theo gu + prompt + độ mở rộng.
     */
    fun rankCandidates(candidates: List<VideoCard>, seedSalt: Int = 0): List<VideoCard> {
        if (candidates.size <= 1) return candidates
        val terms = loadMap(KEY_TERMS)
        val channels = loadMap(KEY_CHANNELS)
        val bridges = loadMap(KEY_BRIDGES)
        val (promptPos, promptNeg) = parsePrompt()
        val mode = getExploreMode()
        val exploreBoost = when (mode) {
            MODE_FOCUSED -> 0.4f
            MODE_EXPLORE -> 2.2f
            else -> 1.1f
        }

        return candidates.sortedByDescending { card ->
            var score = 0f
            val titleLower = card.title.lowercase()
            val channelLower = card.channel.lowercase().trim()

            // 1. Prompt ưu tiên / muốn né
            for (p in promptPos) {
                if (titleLower.contains(p) || channelLower.contains(p)) score += 6.0f
            }
            for (n in promptNeg) {
                if (titleLower.contains(n) || channelLower.contains(n)) score -= 12.0f
            }

            // 2. Điểm từ khóa chính & kênh đã học
            val cardTerms = extractTerms(card.title)
            for (t in cardTerms) {
                terms[t]?.let { score += it.coerceIn(-4f, 6f) * 0.7f }
                bridges[t]?.let { score += it.coerceIn(0f, 5f) * 0.55f * (if (mode == MODE_EXPLORE) 1.3f else 1.0f) }
            }
            channels[channelLower]?.let { score += it.coerceIn(-4f, 6f) * 0.9f }

            // 3. Nhiễu nhỏ có kiểm soát để khám phá nhánh mới
            val noise = ((abs((card.url + seedSalt).hashCode()) % 100) / 100f) * exploreBoost
            score + noise
        }
    }

    /**
     * Sinh truy vấn mở rộng để tìm video liên quan dù khác từ khóa chính.
     */
    fun nextDiscoveryQuery(stepIndex: Int, fallbackQueries: List<String>): String {
        val (promptPos, _) = parsePrompt()
        val mode = getExploreMode()
        val bridges = loadMap(KEY_BRIDGES).entries.filter { it.value > 0.5f }.sortedByDescending { it.value }.map { it.key }
        val terms = loadMap(KEY_TERMS).entries.filter { it.value > 0.8f }.sortedByDescending { it.value }.map { it.key }

        val pool = mutableListOf<String>()
        // Ưu tiên prompt người dùng gõ tay
        pool.addAll(promptPos.take(4))

        // Trộn từ khóa bắc cầu (khác từ khóa gốc)
        val bridgeCount = when (mode) {
            MODE_FOCUSED -> 2
            MODE_EXPLORE -> 6
            else -> 4
        }
        pool.addAll(bridges.take(bridgeCount))

        // Trộn từ khóa đã xem nhiều
        if (mode != MODE_EXPLORE) {
            pool.addAll(terms.take(3))
        }

        // Luôn chừa fallback để không bao giờ bị cạn đề xuất
        if (pool.isEmpty() || (mode == MODE_EXPLORE && stepIndex % 3 == 2)) {
            return fallbackQueries[stepIndex % fallbackQueries.size]
        }
        return pool[stepIndex % pool.size]
    }

    private fun addWeight(map: MutableMap<String, Float>, key: String, delta: Float) {
        if (key.isBlank()) return
        val cur = map[key] ?: 0f
        val next = (cur + delta).coerceIn(-10f, 30f)
        map[key] = next
    }

    private fun loadMap(prefKey: String): MutableMap<String, Float> {
        val raw = prefs.getString(prefKey, "{}") ?: "{}"
        val obj = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
        val out = mutableMapOf<String, Float>()
        val it = obj.keys()
        while (it.hasNext()) {
            val k = it.next()
            out[k] = obj.optDouble(k, 0.0).toFloat()
        }
        return out
    }

    private fun saveMap(prefKey: String, map: Map<String, Float>, maxEntries: Int) {
        val pruned = map.entries
            .sortedByDescending { abs(it.value) }
            .take(maxEntries)
        val obj = JSONObject()
        for ((k, v) in pruned) {
            obj.put(k, v.toDouble())
        }
        prefs.edit().putString(prefKey, obj.toString()).apply()
    }

    /** Xuất gu cá nhân & trọng số đề xuất ra JSON để đồng bộ cloud. */
    fun exportJson(): JSONObject {
        return JSONObject()
            .put(KEY_PROMPT, getPrompt())
            .put(KEY_MODE, getExploreMode())
            .put(KEY_TERMS, JSONObject(prefs.getString(KEY_TERMS, "{}") ?: "{}"))
            .put(KEY_CHANNELS, JSONObject(prefs.getString(KEY_CHANNELS, "{}") ?: "{}"))
            .put(KEY_BRIDGES, JSONObject(prefs.getString(KEY_BRIDGES, "{}") ?: "{}"))
    }

    /** Gộp dữ liệu đề xuất từ cloud vào máy. */
    fun mergeFromJson(remote: JSONObject): Boolean {
        var changed = false
        val remotePrompt = remote.optString(KEY_PROMPT, "").trim()
        if (getPrompt().isBlank() && remotePrompt.isNotBlank()) {
            setPrompt(remotePrompt)
            changed = true
        }
        if (remote.has(KEY_MODE)) {
            val remoteMode = remote.optInt(KEY_MODE, MODE_BALANCED).coerceIn(MODE_FOCUSED, MODE_EXPLORE)
            if (getExploreMode() == MODE_BALANCED && remoteMode != MODE_BALANCED) {
                setExploreMode(remoteMode)
                changed = true
            }
        }
        val mapSpecs = listOf(
            Triple(KEY_TERMS, MAX_TERMS, remote.optJSONObject(KEY_TERMS)),
            Triple(KEY_CHANNELS, MAX_CHANNELS, remote.optJSONObject(KEY_CHANNELS)),
            Triple(KEY_BRIDGES, MAX_BRIDGES, remote.optJSONObject(KEY_BRIDGES))
        )
        for ((prefKey, maxEntries, remoteObj) in mapSpecs) {
            if (remoteObj == null) continue
            val localMap = loadMap(prefKey)
            val it = remoteObj.keys()
            var mapChanged = false
            while (it.hasNext()) {
                val k = it.next()
                val rv = remoteObj.optDouble(k, 0.0).toFloat()
                val lv = localMap[k]
                if (lv == null || abs(rv) > abs(lv)) {
                    localMap[k] = rv
                    mapChanged = true
                }
            }
            if (mapChanged) {
                saveMap(prefKey, localMap, maxEntries)
                changed = true
            }
        }
        return changed
    }
}
