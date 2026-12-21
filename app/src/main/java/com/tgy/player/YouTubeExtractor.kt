package com.tgy.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

data class ExtractedStream(
    val title: String,
    val url: String
)

object YouTubeExtractor {
    suspend fun extract(youtubeUrl: String): Result<ExtractedStream> = withContext(Dispatchers.IO) {
        runCatching {
            val info = StreamInfo.getInfo(ServiceList.YouTube, youtubeUrl.trim())
            val bestVideo = info.videoStreams
                .filter { !it.url.isNullOrBlank() }
                .maxByOrNull { it.height }
            val fallbackAudio = info.audioStreams
                .filter { !it.url.isNullOrBlank() }
                .maxByOrNull { it.averageBitrate }
            val streamUrl = bestVideo?.url ?: fallbackAudio?.url
                ?: error("Không tìm thấy luồng phát hợp lệ")
            ExtractedStream(
                title = info.name ?: "TGY Video",
                url = streamUrl
            )
        }
    }
}
