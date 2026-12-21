package com.tgy.player

data class VideoCard(
    val title: String,
    val url: String,
    val channel: String,
    val thumbnailUrl: String = "",
    val durationSec: Long = -1L
)

data class ExtractedStream(
    val title: String,
    val url: String,
    val channel: String,
    val thumbnailUrl: String,
    val infoText: String,
    val isHls: Boolean,
    val sourceUrl: String,
    val related: List<VideoCard>
)
