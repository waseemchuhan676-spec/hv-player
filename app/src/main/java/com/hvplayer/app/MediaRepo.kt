package com.hvplayer.app

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

data class VideoItem(
    val id: Long,
    val uri: Uri,
    val title: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val folder: String,
    val path: String
) {
    val isWhatsApp: Boolean
        get() = path.contains("WhatsApp", ignoreCase = true)
}

/** MediaStore scan — only READ_MEDIA_VIDEO, no All Files Access. */
object MediaRepo {

    fun loadVideos(ctx: Context): List<VideoItem> {
        val collection = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            @Suppress("DEPRECATION") MediaStore.Video.Media.DATA
        )
        val out = mutableListOf<VideoItem>()
        ctx.contentResolver.query(
            collection, projection, null, null,
            MediaStore.Video.Media.DATE_ADDED + " DESC"
        )?.use { c ->
            val idI = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameI = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val durI = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val sizeI = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val dateI = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val bucketI = c.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            @Suppress("DEPRECATION")
            val dataI = c.getColumnIndex(MediaStore.Video.Media.DATA)
            while (c.moveToNext()) {
                val id = c.getLong(idI)
                val dur = c.getLong(durI)
                if (dur in 1..999) continue // skip broken/1s clips
                out += VideoItem(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    title = c.getString(nameI) ?: "Video",
                    durationMs = dur,
                    sizeBytes = c.getLong(sizeI),
                    dateAddedSec = c.getLong(dateI),
                    folder = c.getString(bucketI) ?: "Videos",
                    path = if (dataI >= 0) c.getString(dataI) ?: "" else ""
                )
            }
        }
        return out
    }
}

fun formatDuration(ms: Long): String {
    if (ms <= 0) return "--:--"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.0f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "%.0f KB".format(bytes / 1e3)
    else -> "$bytes B"
}
