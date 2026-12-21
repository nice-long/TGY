package com.tgy.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

object YouTubeExtractor {

    private fun StreamInfoItem.toCard(): VideoCard {
        val thumb = thumbnails.lastOrNull()?.url ?: ""
        return VideoCard(
            title = name ?: "Video",
            url = url ?: "",
            channel = uploaderName ?: "YouTube",
            thumbnailUrl = thumb,
            durationSec = duration
        )
    }

    suspend fun extract(youtubeUrl: String): Result<ExtractedStream> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = youtubeUrl.trim()
            val info = StreamInfo.getInfo(ServiceList.YouTube, cleanUrl)

            val muxedMp4 = info.videoStreams
                .filter { !it.content.isNullOrBlank() && it.format?.suffix.equals("mp4", true) }
                .maxByOrNull { it.height }

            val anyMuxed = info.videoStreams
                .filter { !it.content.isNullOrBlank() }
                .maxByOrNull { it.height }

            val hls = info.hlsUrl?.takeIf { it.isNotBlank() }

            val audioOnly = info.audioStreams
                .filter { !it.content.isNullOrBlank() }
                .maxByOrNull { it.averageBitrate }

            val (url, tag, isHls) = when {
                muxedMp4 != null -> Triple(muxedMp4.content, "MP4 ${muxedMp4.height}p", false)
                anyMuxed != null -> Triple(anyMuxed.content, "${anyMuxed.format?.name ?: "VID"} ${anyMuxed.height}p", false)
                hls != null -> Triple(hls, "HLS LIVE/HD", true)
                audioOnly != null -> Triple(audioOnly.content, "Audio ${audioOnly.averageBitrate}kbps", false)
                else -> error("Không có luồng phát hợp lệ")
            }

            val related = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { !it.url.isNullOrBlank() }
                .take(15)
                .map { it.toCard() }

            ExtractedStream(
                title = info.name ?: "TGY Video",
                url = url,
                channel = info.uploaderName ?: "YouTube",
                thumbnailUrl = info.thumbnails.lastOrNull()?.url ?: "",
                infoText = tag,
                isHls = isHls,
                sourceUrl = cleanUrl,
                related = related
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
                .take(25)
                .map { it.toCard() }
        }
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
                .take(25)
                .map { it.toCard() }
        }.recoverCatching {
            search("nhạc hot việt nam").getOrThrow()
        }
    }
}
