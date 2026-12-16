package com.hvplayer.app

import android.content.Context
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * External subtitle handling — the Urdu differentiator.
 *
 * Legacy Urdu/Arabic .srt files are usually Windows-1256 encoded; players
 * that assume UTF-8 show boxes/garbled text. We detect: BOM -> UTF-8/16,
 * strict UTF-8 decode -> UTF-8, otherwise Windows-1256. The result is
 * written as a UTF-8 temp file ExoPlayer can read, with the per-file
 * delay applied by shifting SRT/VTT timestamps.
 */
object SubtitleUtils {

    data class Prepared(val file: File, val mimeType: String, val hasArabicScript: Boolean)

    fun prepare(
        ctx: Context,
        source: Uri,
        displayName: String,
        delayMs: Long
    ): Prepared? {
        val bytes = try {
            ctx.contentResolver.openInputStream(source)?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        } ?: return null
        if (bytes.isEmpty() || bytes.size > 8 * 1024 * 1024) return null

        var text = decode(bytes)
        val arabic = text.any { it in '\u0600'..'\u06FF' }
        val isVtt = displayName.endsWith(".vtt", true) ||
            text.trimStart().startsWith("WEBVTT")
        if (delayMs != 0L) text = shiftTimestamps(text, delayMs)

        // Clean old temp subtitle files so cache does not grow forever.
        try {
            ctx.cacheDir.listFiles { f -> f.name.startsWith("hv_sub_") }
                ?.forEach { it.delete() }
        } catch (e: Exception) { }
        val ext = if (isVtt) "vtt" else "srt"
        val out = File(ctx.cacheDir, "hv_sub_${System.currentTimeMillis()}.$ext")
        out.writeText(text, StandardCharsets.UTF_8)
        val mime = if (isVtt) "text/vtt" else "application/x-subrip"
        return Prepared(out, mime, arabic)
    }

    internal fun decode(bytes: ByteArray): String {
        // BOMs first.
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, StandardCharsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, StandardCharsets.UTF_16BE)
        }
        // Strict UTF-8? If it decodes cleanly, it is UTF-8.
        return try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: Exception) {
            // Legacy Urdu/Arabic subtitle encoding.
            String(bytes, Charset.forName("windows-1256"))
        }
    }

    private val timeRegex =
        Regex("""(?:(\d{1,2}):)?(\d{2}):(\d{2})([,.])(\d{1,3})""")

    internal fun shiftTimestamps(text: String, delayMs: Long): String =
        timeRegex.replace(text) { m ->
            val h = m.groupValues[1].toLongOrNull() ?: 0L
            val min = m.groupValues[2].toLong()
            val sec = m.groupValues[3].toLong()
            val sep = m.groupValues[4] // keep '.' for VTT, ',' for SRT
            val msPart = m.groupValues[5].padEnd(3, '0').toLong()
            var total = ((h * 60 + min) * 60 + sec) * 1000 + msPart + delayMs
            if (total < 0) total = 0
            val nh = total / 3_600_000
            val nm = (total % 3_600_000) / 60_000
            val ns = (total % 60_000) / 1000
            val nms = total % 1000
            "%02d:%02d:%02d%s%03d".format(nh, nm, ns, sep, nms)
        }
}
