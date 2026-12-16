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
    val artist: String = "",
    val album: String = "",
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

    private val videoExts = listOf(
        "mp4","mkv","avi","mov","webm","3gp","3gpp","m4v","ts","m2ts","mts",
        "flv","wmv","rmvb","rm","mpg","mpeg","vob","asf","f4v","ogv","divx"
    )

    private fun volumes(ctx: Context): List<String> =
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                MediaStore.getExternalVolumeNames(ctx).toList()
                    .ifEmpty { listOf(MediaStore.VOLUME_EXTERNAL) }
            } catch (e: Exception) { listOf(MediaStore.VOLUME_EXTERNAL) }
        } else listOf(MediaStore.VOLUME_EXTERNAL)

    private fun folderOf(rel: String?, data: String?, bucket: String?): Pair<String,String> {
        val relClean = rel?.trim('/')?.takeIf { it.isNotEmpty() }
        val dataDir = data?.substringBeforeLast('/', "")?.takeIf { it.isNotEmpty() }
        val key = relClean ?: dataDir ?: bucket ?: "Videos"
        val name = key.substringAfterLast('/').takeIf { it.isNotBlank() }
            ?: bucket ?: "Videos"
        return name to key
    }

    /**
     * One READ_MEDIA_VIDEO permission, maximum detection Android allows:
     * every external volume (phone + SD card), Video collection plus
     * Files collection filtered by video extensions (catches MKV/AVI/etc
     * that Android did not classify as video). No All Files Access.
     * Folders Android hides (.nomedia, other apps' private folders)
     * cannot be seen with this permission — by Android design.
     */
    fun loadVideos(ctx: Context): List<VideoItem> {
        val byKey = LinkedHashMap<String, VideoItem>()
        fun add(item: VideoItem) {
            val key = item.path.lowercase().takeIf { it.isNotEmpty() }
                ?: item.uri.toString()
            val old = byKey[key]
            // Prefer the richer Video-collection row (duration/dimensions).
            if (old == null || (old.durationMs <= 0 && item.durationMs > 0)) {
                byKey[key] = item
            }
        }
        for (volume in volumes(ctx)) {
            // 1) Video collection for this volume
            try {
                val collection = if (Build.VERSION.SDK_INT >= 29)
                    MediaStore.Video.Media.getContentUri(volume)
                else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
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
                ctx.contentResolver.query(
                    collection, projection, null, null,
                    MediaStore.Video.Media.DATE_ADDED + " DESC"
                )?.use { c ->
                    val idI = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val nameI = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                    val durI = c.getColumnIndex(MediaStore.Video.Media.DURATION)
                    val sizeI = c.getColumnIndex(MediaStore.Video.Media.SIZE)
                    val dateI = c.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
                    val bucketI = c.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                    val widthI = c.getColumnIndex(MediaStore.Video.Media.WIDTH)
                    val heightI = c.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                    @Suppress("DEPRECATION")
                    val dataI = c.getColumnIndex(MediaStore.Video.Media.DATA)
                    val relI = if (Build.VERSION.SDK_INT >= 29)
                        c.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH) else -1
                    while (c.moveToNext()) {
                        val id = c.getLong(idI)
                        val name = (if (nameI>=0) c.getString(nameI) else null) ?: "Video"
                        val rel = if (relI>=0) c.getString(relI) else null
                        val data = if (dataI>=0) c.getString(dataI) else null
                        val (folder, folderKey) = folderOf(rel, data,
                            if (bucketI>=0) c.getString(bucketI) else null)
                        add(VideoItem(
                            id = id,
                            uri = ContentUris.withAppendedId(collection, id),
                            title = name,
                            durationMs = if (durI>=0) c.getLong(durI) else 0L,
                            sizeBytes = if (sizeI>=0) c.getLong(sizeI) else 0L,
                            dateAddedSec = if (dateI>=0) c.getLong(dateI) else 0L,
                            folder = folder,
                            path = data?.takeIf { it.isNotEmpty() }
                                ?: ((rel?.trim('/')?.plus("/") ?: "") + name),
                            width = if (widthI>=0) c.getInt(widthI) else 0,
                            height = if (heightI>=0) c.getInt(heightI) else 0,
                            folderKey = folderKey
                        ))
                    }
                }
            } catch (e: Exception) { /* volume unavailable */ }

            // 2) Files collection by extension — unclassified video files
            try {
                val files = if (Build.VERSION.SDK_INT >= 29)
                    MediaStore.Files.getContentUri(volume)
                else MediaStore.Files.getContentUri("external")
                val cols = mutableListOf(
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.DISPLAY_NAME,
                    MediaStore.Files.FileColumns.SIZE,
                    MediaStore.Files.FileColumns.DATE_ADDED,
                    MediaStore.Files.FileColumns.MIME_TYPE,
                    @Suppress("DEPRECATION") MediaStore.Files.FileColumns.DATA
                )
                if (Build.VERSION.SDK_INT >= 29) {
                    cols.add(MediaStore.Files.FileColumns.RELATIVE_PATH)
                    cols.add(MediaStore.Files.FileColumns.DURATION)
                    cols.add(MediaStore.Files.FileColumns.WIDTH)
                    cols.add(MediaStore.Files.FileColumns.HEIGHT)
                }
                val extSel = videoExts.joinToString(" OR ") {
                    "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?"
                }
                val sel = "(${MediaStore.Files.FileColumns.MEDIA_TYPE} = " +
                    "${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO} OR $extSel)"
                val args = videoExts.map { "%.$it" }.toTypedArray()
                ctx.contentResolver.query(
                    files, cols.toTypedArray(), sel, args,
                    MediaStore.Files.FileColumns.DATE_ADDED + " DESC"
                )?.use { c ->
                    val idI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                    val nameI = c.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                    val sizeI = c.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                    val dateI = c.getColumnIndex(MediaStore.Files.FileColumns.DATE_ADDED)
                    @Suppress("DEPRECATION")
                    val dataI = c.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                    val relI = if (Build.VERSION.SDK_INT >= 29)
                        c.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH) else -1
                    val durI = if (Build.VERSION.SDK_INT >= 29)
                        c.getColumnIndex(MediaStore.Files.FileColumns.DURATION) else -1
                    val widthI = if (Build.VERSION.SDK_INT >= 29)
                        c.getColumnIndex(MediaStore.Files.FileColumns.WIDTH) else -1
                    val heightI = if (Build.VERSION.SDK_INT >= 29)
                        c.getColumnIndex(MediaStore.Files.FileColumns.HEIGHT) else -1
                    while (c.moveToNext()) {
                        val name = (if (nameI>=0) c.getString(nameI) else null) ?: continue
                        val ext = name.substringAfterLast('.', "").lowercase()
                        if (ext !in videoExts) continue
                        val size = if (sizeI>=0) c.getLong(sizeI) else 0L
                        if (size in 1..1023) continue // empty/corrupt stubs
                        val id = c.getLong(idI)
                        val rel = if (relI>=0) c.getString(relI) else null
                        val data = if (dataI>=0) c.getString(dataI) else null
                        val (folder, folderKey) = folderOf(rel, data, null)
                        add(VideoItem(
                            id = id,
                            uri = ContentUris.withAppendedId(files, id),
                            title = name,
                            durationMs = if (durI>=0) c.getLong(durI) else 0L,
                            sizeBytes = size,
                            dateAddedSec = if (dateI>=0) c.getLong(dateI) else 0L,
                            folder = folder,
                            path = data?.takeIf { it.isNotEmpty() }
                                ?: ((rel?.trim('/')?.plus("/") ?: "") + name),
                            width = if (widthI>=0) c.getInt(widthI) else 0,
                            height = if (heightI>=0) c.getInt(heightI) else 0,
                            folderKey = folderKey
                        ))
                    }
                }
            } catch (e: Exception) { /* Files query restricted on some OEMs */ }
        }
        return byKey.values.sortedByDescending { it.dateAddedSec }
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
                        artist = artist?.takeIf { it.isNotBlank() } ?: "",
                        album = album?.takeIf { it.isNotBlank() } ?: "",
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
