package com.tgy.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

object YouTubeExtractor {

    private fun StreamInfoItem.toCard(): VideoCard {
        val thumb = thumbnails.lastOrNull()?.url ?: ""
        val normalizedUrl = YouTubeUrlUtils.normalizeUrl(url ?: "")
        return VideoCard(
            title = name ?: "Video",
            url = normalizedUrl,
            channel = uploaderName ?: "YouTube",
            thumbnailUrl = thumb,
            durationSec = duration,
            isLive = (streamType == StreamType.LIVE_STREAM),
            viewCount = viewCount,
            uploaded = textualUploadDate ?: "",
            channelUrl = uploaderUrl ?: ""
        )
    }

    private fun List<VideoCard>.dedupByVideoId(excludeKey: String? = null): List<VideoCard> {
        val seen = HashSet<String>()
        if (!excludeKey.isNullOrBlank()) seen.add(excludeKey)
        val out = ArrayList<VideoCard>(size)
        for (card in this) {
            if (card.url.isBlank()) continue
            val key = YouTubeUrlUtils.dedupKey(card.url)
            if (seen.add(key)) out.add(card)
        }
        return out
    }

    private fun mapSubtitleMime(format: MediaFormat?): String {
        return when (format) {
            MediaFormat.VTT -> "text/vtt"
            MediaFormat.TTML -> "application/ttml+xml"
            MediaFormat.SRT -> "application/x-subrip"
            else -> {
                val suffix = format?.suffix?.lowercase().orEmpty()
                when (suffix) {
                    "ttml" -> "application/ttml+xml"
                    "srt" -> "application/x-subrip"
                    else -> "text/vtt"
                }
            }
        }
    }

    suspend fun extract(youtubeUrl: String): Result<ExtractedStream> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = YouTubeUrlUtils.normalizeUrl(youtubeUrl)
            val info = StreamInfo.getInfo(ServiceList.YouTube, cleanUrl)
            val resolvedSourceUrl = YouTubeUrlUtils.normalizeUrl(info.url?.takeIf { it.isNotBlank() } ?: cleanUrl)
            val videoId = YouTubeUrlUtils.extractVideoId(resolvedSourceUrl)
                ?: YouTubeUrlUtils.extractVideoId(cleanUrl)

            val muxedMp4 = info.videoStreams
                .filter { !it.content.isNullOrBlank() && it.format?.suffix.equals("mp4", true) }
                .maxByOrNull { it.height }

            val anyMuxed = info.videoStreams
                .filter { !it.content.isNullOrBlank() }
                .maxByOrNull { it.height }

            val hls = info.hlsUrl?.takeIf { it.isNotBlank() }
            val isLiveStream = info.streamType == StreamType.LIVE_STREAM

            val audioOnly = info.audioStreams
                .filter { !it.content.isNullOrBlank() }
                .maxByOrNull { it.averageBitrate }

            val qualityOptions = mutableListOf<VideoQualityOption>()
            val seenQualityKeys = HashSet<String>()

            fun formatHeightLabel(h: Int, fps: Int): String {
                val base = when {
                    h >= 2160 -> "2160p (4K)"
                    h >= 1440 -> "1440p (2K)"
                    h > 0 -> "${h}p"
                    else -> "VID"
                }
                return if (fps >= 50 && h >= 720) "${base}60" else base
            }

            // Gộp cả muxed và videoOnly (chỉ dùng videoOnly khi có HLS để luôn có tiếng qua adaptive track)
            val candidateStreams = if (hls != null) {
                info.videoStreams + info.videoOnlyStreams
            } else {
                info.videoStreams
            }

            candidateStreams
                .filter { !it.content.isNullOrBlank() && it.height > 0 }
                .sortedWith(
                    compareBy<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }
                        .thenBy { if (it.fps >= 50) 1 else 0 }
                        .thenByDescending { it.format?.suffix.equals("mp4", true) }
                )
                .forEach { vs ->
                    val fpsBucket = if (vs.fps >= 50 && vs.height >= 720) 60 else 30
                    val key = "${vs.height}-$fpsBucket"
                    if (seenQualityKeys.add(key)) {
                        val label = formatHeightLabel(vs.height, vs.fps)
                        // Nếu có HLS: dùng HLS + khóa độ phân giải max ở ExoPlayer để luôn có âm thanh đầy đủ (720p60/1080p/2K/4K)
                        val isAdaptive = hls != null && info.videoStreams.none { it.content == vs.content }
                        val optUrl = if (isAdaptive) hls!! else vs.content
                        qualityOptions.add(
                            VideoQualityOption(
                                label = label,
                                url = optUrl,
                                isHls = isAdaptive,
                                height = vs.height
                            )
                        )
                    }
                }

            if (hls != null) {
                qualityOptions.add(VideoQualityOption("Tự động", hls, isHls = true, height = 0))
            }
            if (audioOnly != null && qualityOptions.isEmpty()) {
                qualityOptions.add(VideoQualityOption("Audio ${audioOnly.averageBitrate}kbps", audioOnly.content, isHls = false, height = 0))
            }

            val (url, tag, isHls) = when {
                isLiveStream && hls != null -> Triple(hls, "LIVE • HLS", true)
                muxedMp4 != null -> Triple(muxedMp4.content, "MP4 ${muxedMp4.height}p", false)
                anyMuxed != null -> Triple(anyMuxed.content, "${anyMuxed.format?.name ?: "VID"} ${anyMuxed.height}p", false)
                hls != null -> Triple(hls, if (isLiveStream) "LIVE • HLS" else "HLS HD", true)
                audioOnly != null -> Triple(audioOnly.content, "Audio ${audioOnly.averageBitrate}kbps", false)
                else -> error("Không có luồng phát hợp lệ")
            }

            val subtitles = info.subtitles
                .filter { !it.content.isNullOrBlank() }
                .map { sub ->
                    val lang = sub.languageTag.orEmpty().ifBlank { "und" }
                    val baseLabel = sub.displayLanguageName.orEmpty().ifBlank { lang }
                    val label = if (sub.isAutoGenerated) "$baseLabel (tự động)" else baseLabel
                    SubtitleOption(
                        url = sub.content,
                        languageTag = lang,
                        label = label,
                        mimeType = mapSubtitleMime(sub.format),
                        isAutoGenerated = sub.isAutoGenerated
                    )
                }
                .distinctBy { "${it.languageTag}|${it.isAutoGenerated}|${it.mimeType}" }
                .sortedWith(
                    compareBy<SubtitleOption>(
                        { !it.languageTag.startsWith("vi", ignoreCase = true) },
                        { !it.languageTag.startsWith("en", ignoreCase = true) },
                        { it.isAutoGenerated },
                        { it.label }
                    )
                )

            val chapters = info.streamSegments
                .filter { it.startTimeSeconds >= 0 && !it.title.isNullOrBlank() }
                .map { seg ->
                    VideoChapter(
                        title = seg.title.trim(),
                        startTimeSec = seg.startTimeSeconds.toLong()
                    )
                }
                .sortedBy { it.startTimeSec }

            val currentKey = videoId ?: YouTubeUrlUtils.dedupKey(resolvedSourceUrl)
            val related = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { !it.url.isNullOrBlank() }
                .map { it.toCard() }
                .dedupByVideoId(excludeKey = currentKey)
                .take(20)

            val previewFrameset = runCatching {
                info.previewFrames
                    .filter { fs ->
                        fs.urls.isNotEmpty() &&
                            fs.frameWidth > 0 &&
                            fs.frameHeight > 0 &&
                            fs.totalCount > 0 &&
                            fs.durationPerFrame > 0 &&
                            fs.framesPerPageX > 0 &&
                            fs.framesPerPageY > 0
                    }
                    .sortedByDescending { if (it.frameWidth in 120..320) 1_000_000 + it.frameWidth else it.frameWidth }
                    .firstOrNull()
                    ?.let { fs ->
                        StoryboardFrameset(
                            urls = fs.urls,
                            frameWidth = fs.frameWidth,
                            frameHeight = fs.frameHeight,
                            totalCount = fs.totalCount,
                            durationPerFrameMs = fs.durationPerFrame,
                            framesPerPageX = fs.framesPerPageX,
                            framesPerPageY = fs.framesPerPageY
                        )
                    }
            }.getOrNull()

            ExtractedStream(
                title = info.name ?: "TGY Video",
                url = url,
                channel = info.uploaderName ?: "YouTube",
                thumbnailUrl = info.thumbnails.lastOrNull()?.url ?: "",
                infoText = tag,
                isHls = isHls,
                sourceUrl = resolvedSourceUrl,
                related = related,
                durationSec = info.duration,
                videoId = videoId,
                subtitles = subtitles,
                chapters = chapters,
                qualityOptions = qualityOptions,
                isLive = isLiveStream,
                hdVideoUrl = info.videoOnlyStreams
                    .filter { !it.content.isNullOrBlank() && it.format?.suffix.equals("mp4", true) && it.height in 480..1080 }
                    .maxByOrNull { it.height }?.content ?: "",
                hdAudioUrl = audioOnly?.content ?: "",
                viewCount = info.viewCount,
                likeCount = info.likeCount,
                channelUrl = info.uploaderUrl ?: "",
                channelAvatarUrl = info.uploaderAvatars.lastOrNull()?.url ?: "",
                previewFrameset = previewFrameset
            )
        }
    }

    suspend fun search(query: String): Result<List<VideoCard>> = withContext(Dispatchers.IO) {
        runCatching {
            val handler = ServiceList.YouTube.searchQHFactory.fromQuery(query.trim())
            val info = SearchInfo.getInfo(ServiceList.YouTube, handler)
            info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { !it.url.isNullOrBlank() }
                .map { it.toCard() }
                .dedupByVideoId()
                .take(25)
        }
    }

    suspend fun channelVideos(channelUrl: String): Result<ChannelPage> = withContext(Dispatchers.IO) {
        runCatching {
            val info = ChannelInfo.getInfo(ServiceList.YouTube, channelUrl)
            val tab = info.tabs.first { it.contentFilters.contains(ChannelTabs.VIDEOS) }
            val videos = ChannelTabInfo.getInfo(ServiceList.YouTube, tab).relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { !it.url.isNullOrBlank() }
                .map { it.toCard().copy(channel = info.name, channelUrl = channelUrl) }
                .dedupByVideoId()
            ChannelPage(info.name, videos, info.avatars.lastOrNull()?.url ?: "")
        }
    }

    /** Bảng xu hướng theo loại: "live", "trending_music", "trending_gaming". Lỗi thì trả rỗng. */
    suspend fun kiosk(id: String): List<VideoCard> = withContext(Dispatchers.IO) {
        runCatching {
            val extractor = ServiceList.YouTube.kioskList.getExtractorById(id, null)
            KioskInfo.getInfo(ServiceList.YouTube, extractor.url).relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { !it.url.isNullOrBlank() }
                .map { it.toCard() }
        }.getOrDefault(emptyList())
    }

    suspend fun suggestions(query: String): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            ServiceList.YouTube.suggestionExtractor.suggestionList(query.trim())
        }
    }

    suspend fun trending(): Result<List<VideoCard>> = withContext(Dispatchers.IO) {
        runCatching {
            val kioskList = ServiceList.YouTube.kioskList
            val extractor = kioskList.defaultKioskExtractor
            val info = KioskInfo.getInfo(ServiceList.YouTube, extractor.url)
            info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { !it.url.isNullOrBlank() }
                .map { it.toCard() }
                .dedupByVideoId()
                .take(30)
        }.recoverCatching {
            search("nhạc hot việt nam").getOrThrow()
        }
    }
}
