package com.tgy.player

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object YouTubeUrlUtils {

    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    private val URL_IN_TEXT_REGEX = Regex("""https?://[^\s<>"]+""")

    private val YOUTUBE_HOSTS = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
        "youtube-nocookie.com",
        "www.youtube-nocookie.com"
    )

    private val SHORT_HOSTS = setOf(
        "youtu.be",
        "www.youtu.be"
    )

    private val PATH_PREFIXES = listOf("/shorts/", "/live/", "/embed/", "/v/", "/e/")

    fun extractVideoId(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null

        val candidate = if (text.startsWith("http://", true) || text.startsWith("https://", true)) {
            text
        } else if (
            text.contains("youtube.com", true) ||
            text.contains("youtu.be", true) ||
            text.contains("youtube-nocookie.com", true)
        ) {
            "https://$text"
        } else {
            return null
        }

        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath.orEmpty()

        if (host in SHORT_HOSTS) {
            val seg = path.trimStart('/').substringBefore('/').substringBefore('?').substringBefore('#')
            return seg.takeIf { VIDEO_ID_REGEX.matches(it) }
        }

        if (host in YOUTUBE_HOSTS) {
            // /watch?v=ID (kể cả khi v= không nằm ở đầu query)
            if (path.equals("/watch", ignoreCase = true) || path.startsWith("/watch/", ignoreCase = true)) {
                val query = uri.rawQuery.orEmpty()
                if (query.isNotEmpty()) {
                    for (pair in query.split('&')) {
                        val idx = pair.indexOf('=')
                        if (idx <= 0) continue
                        val key = pair.substring(0, idx)
                        if (key == "v") {
                            val value = runCatching {
                                URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                            }.getOrDefault(pair.substring(idx + 1))
                            val cleaned = value.trim()
                            if (VIDEO_ID_REGEX.matches(cleaned)) return cleaned
                        }
                    }
                }
            }

            for (prefix in PATH_PREFIXES) {
                if (path.startsWith(prefix, ignoreCase = true)) {
                    val seg = path.substring(prefix.length)
                        .substringBefore('/')
                        .substringBefore('?')
                        .substringBefore('#')
                    if (VIDEO_ID_REGEX.matches(seg)) return seg
                }
            }
        }

        return null
    }

    fun extractFirstYouTubeUrl(text: String?): String? {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return null

        // Kiểm tra trường hợp toàn bộ chuỗi là link
        extractVideoId(raw)?.let { return canonicalUrl(it) }

        // Trường hợp text chia sẻ kèm tiêu đề: "Tên video https://youtu.be/abc123?si=..."
        for (match in URL_IN_TEXT_REGEX.findAll(raw)) {
            val token = match.value.trimEnd('.', ',', ';', ')', ']', '!')
            val id = extractVideoId(token)
            if (id != null) return canonicalUrl(id)
        }
        return null
    }

    fun isYouTubeUrl(text: String?): Boolean = extractVideoId(text) != null

    fun canonicalUrl(videoId: String): String = "https://www.youtube.com/watch?v=$videoId"

    fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        val id = extractVideoId(trimmed)
        return if (id != null) canonicalUrl(id) else trimmed
    }

    fun dedupKey(url: String): String {
        val trimmed = url.trim()
        return extractVideoId(trimmed) ?: trimmed
    }
}
