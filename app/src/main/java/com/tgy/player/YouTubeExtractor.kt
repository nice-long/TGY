package com.tgy.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo

data class ExtractedStream(
    val title: String,
    val url: String,
    val infoText: String
)

object YouTubeExtractor {
    suspend fun extract(youtubeUrl: String): Result<ExtractedStream> = withContext(Dispatchers.IO) {
        runCatching {
            val info = StreamInfo.getInfo(ServiceList.YouTube, youtubeUrl.trim())

            val muxedMp4 = info.videoStreams
                .filter { !it.content.isNullOrBlank() && it.format?.suffix.equals("mp4", true) }
                .maxByOrNull { it.height }

            val anyMuxed = info.videoStreams
                .filter { !it.content.isNullOrBlank() }
                .maxByOrNull { it.height }

            val audioOnly = info.audioStreams
                .filter { !it.content.isNullOrBlank() }
                .maxByOrNull { it.averageBitrate }

            val (url, tag) = when {
                muxedMp4 != null -> muxedMp4.content to "MP4 ${muxedMp4.height}p"
                anyMuxed != null -> anyMuxed.content to "${anyMuxed.format?.name ?: "VID"} ${anyMuxed.height}p"
                audioOnly != null -> audioOnly.content to "Audio ${audioOnly.averageBitrate}kbps"
                else -> error("Không có luồng phát hợp lệ (videoStreams rỗng)")
            }

            ExtractedStream(
                title = info.name ?: "TGY Video",
                url = url,
                infoText = tag
            )
        }
    }
}
