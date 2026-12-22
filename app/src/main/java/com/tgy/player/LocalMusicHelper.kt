package com.tgy.player

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Quét nhạc offline trên thiết bị bằng MediaStore (không cần thư viện ngoài).
 * Trả về danh sách VideoCard có url dạng content:// để phát trực tiếp qua ExoPlayer.
 */
object LocalMusicHelper {
    fun requiredPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    fun hasPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, requiredPermission()) ==
            PackageManager.PERMISSION_GRANTED
    }

    suspend fun scanAudio(context: Context): List<VideoCard> = withContext(Dispatchers.IO) {
        if (!hasPermission(context)) return@withContext emptyList()
        val result = ArrayList<VideoCard>()
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED
        )
        val selection = "${MediaStore.Audio.Media.DURATION} >= 5000"
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(uri, projection, selection, null, sortOrder)?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)

                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val title = c.getString(titleCol).orEmpty().ifBlank { "Nhạc trên máy" }
                    val artistRaw = c.getString(artistCol).orEmpty()
                    val artist = if (artistRaw.isBlank() || artistRaw == "<unknown>") "Local Music" else artistRaw
                    val durSec = (c.getLong(durCol) / 1000L).coerceAtLeast(0L)
                    val dateAddedMs = c.getLong(dateCol) * 1000L
                    val contentUri = ContentUris.withAppendedId(uri, id).toString()

                    result.add(
                        VideoCard(
                            title = title,
                            url = contentUri,
                            channel = artist,
                            thumbnailUrl = "",
                            durationSec = durSec,
                            lastWatchedAt = dateAddedMs,
                            isLive = false
                        )
                    )
                }
            }
        }
        result
    }
}
