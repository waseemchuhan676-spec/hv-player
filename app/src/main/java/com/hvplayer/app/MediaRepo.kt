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
    val path: String,
    val width: Int = 0,
    val height: Int = 0,
    val isAudio: Boolean = false,
    /** Unique folder identity (relative path) — two folders can share a
     *  display name, e.g. WhatsApp Video in two locations. */
    val folderKey: String = folder
) {
    val isWhatsApp: Boolean
        get() = path.contains("WhatsApp", ignoreCase = true) ||
            folderKey.contains("WhatsApp", ignoreCase = true)
}

/** MediaStore scan — only READ_MEDIA_VIDEO/AUDIO, no All Files Access. */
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
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            @Suppress("DEPRECATION") MediaStore.Video.Media.DATA
        ) + if (Build.VERSION.SDK_INT >= 29)
            arrayOf(MediaStore.Video.Media.RELATIVE_PATH) else emptyArray()
        val out = mutableListOf<VideoItem>()
        try {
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
                val widthI = c.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val heightI = c.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                @Suppress("DEPRECATION")
                val dataI = c.getColumnIndex(MediaStore.Video.Media.DATA)
                val relI = if (Build.VERSION.SDK_INT >= 29)
                    c.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH) else -1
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
                        path = if (dataI >= 0) c.getString(dataI) ?: "" else "",
                        width = if (widthI >= 0) c.getInt(widthI) else 0,
                        height = if (heightI >= 0) c.getInt(heightI) else 0,
                        folderKey = (if (relI >= 0) c.getString(relI) else null)
                            ?.trim('/')?.takeIf { it.isNotEmpty() }
                            ?: (if (dataI >= 0) c.getString(dataI) else null)
                                ?.substringBeforeLast('/', "")
                                ?.takeIf { it.isNotEmpty() }
                            ?: (c.getString(bucketI) ?: "Videos")
                    )
                }
            }
        } catch (e: Exception) {
            // Permission revoked mid-scan etc. — return what we have.
        }
        return out
    }

    fun loadAudio(ctx: Context): List<VideoItem> {
        val collection = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val cols = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ARTIST,
            @Suppress("DEPRECATION") MediaStore.Audio.Media.DATA
        )
        // DURATION column exists on API 29+ only.
        if (Build.VERSION.SDK_INT >= 29) {
            cols.add(MediaStore.Audio.Media.DURATION)
            cols.add(MediaStore.Audio.Media.RELATIVE_PATH)
        }
        val out = mutableListOf<VideoItem>()
        try {
            ctx.contentResolver.query(
                collection, cols.toTypedArray(),
                MediaStore.Audio.Media.IS_MUSIC + " != 0", null,
                MediaStore.Audio.Media.DATE_ADDED + " DESC"
            )?.use { c ->
                val idI = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameI = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val titleI = c.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val sizeI = c.getColumnIndex(MediaStore.Audio.Media.SIZE)
                val dateI = c.getColumnIndex(MediaStore.Audio.Media.DATE_ADDED)
                val albumI = c.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val artistI = c.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val durI = if (Build.VERSION.SDK_INT >= 29)
                    c.getColumnIndex(MediaStore.Audio.Media.DURATION) else -1
                @Suppress("DEPRECATION")
                val dataI = c.getColumnIndex(MediaStore.Audio.Media.DATA)
                val relI = if (Build.VERSION.SDK_INT >= 29)
                    c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH) else -1
                while (c.moveToNext()) {
                    val id = c.getLong(idI)
                    val dur = if (durI >= 0) c.getLong(durI) else 0L
                    if (dur in 1..999) continue
                    val album = if (albumI >= 0) c.getString(albumI) else null
                    val artist = if (artistI >= 0) c.getString(artistI) else null
                    val title = (if (titleI >= 0) c.getString(titleI) else null)
                        ?: (if (nameI >= 0) c.getString(nameI) else null)
                        ?: "Audio"
                    out += VideoItem(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id),
                        title = title,
                        durationMs = dur,
                        sizeBytes = if (sizeI >= 0) c.getLong(sizeI) else 0L,
                        dateAddedSec = if (dateI >= 0) c.getLong(dateI) else 0L,
                        folder = album?.takeIf { it.isNotBlank() }
                            ?: artist?.takeIf { it.isNotBlank() } ?: "Audio",
                        path = if (dataI >= 0) c.getString(dataI) ?: "" else "",
                        isAudio = true,
                        folderKey = (if (relI >= 0) c.getString(relI) else null)
                            ?.trim('/')?.takeIf { it.isNotEmpty() } ?: "Audio"
                    )
                }
            }
        } catch (e: Exception) {
            // No audio permission yet etc. — empty list, caller prompts.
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
