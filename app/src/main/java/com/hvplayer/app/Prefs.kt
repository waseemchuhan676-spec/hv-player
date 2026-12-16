package com.hvplayer.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * All local state: resume positions, preferred audio/subtitle language,
 * per-file subtitle delay, favorites, hidden folders, private vault,
 * recents and player/library settings. Nothing leaves the phone.
 */
object Prefs {
    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("hv_prefs", Context.MODE_PRIVATE)

    // ---- preferred languages (dual-audio memory) ----
    var Context.preferredAudioLang: String?
        get() = prefs(this).getString("pref_audio_lang", null)
        set(v) = prefs(this).edit().putString("pref_audio_lang", v).apply()

    var Context.preferredSubtitleLang: String?
        get() = prefs(this).getString("pref_sub_lang", null)
        set(v) = prefs(this).edit().putString("pref_sub_lang", v).apply()

    var Context.sortMode: Int
        get() = prefs(this).getInt("sort_mode", 0)
        set(v) = prefs(this).edit().putInt("sort_mode", v).apply()

    // ---- library / appearance ----
    /** false = list, true = grid. */
    var Context.gridMode: Boolean
        get() = prefs(this).getBoolean("grid_mode", false)
        set(v) = prefs(this).edit().putBoolean("grid_mode", v).apply()

    /** 0 = dark, 1 = light, 2 = follow system (default light). */
    var Context.themeMode: Int
        get() = prefs(this).getInt("theme_mode", 1)
        set(v) = prefs(this).edit().putInt("theme_mode", v).apply()

    /** Epoch seconds of previous library scan; newer videos get red badge. */
    var Context.lastLibrarySeenSec: Long
        get() = prefs(this).getLong("last_library_seen_sec", 0L)
        set(v) = prefs(this).edit().putLong("last_library_seen_sec", v).apply()

    // Decoder values keep the old storage meaning (0=HW, 1=SW) so an
    // existing SW choice is not silently turned into HW+ by an update.
    // Dialog order is HW, HW+, SW; map through these constants.
    const val DECODER_HW = 0
    const val DECODER_SW = 1
    const val DECODER_HW_PLUS = 2

    /** 0 = HW, 1 = SW, 2 = HW+ (see constants above). */
    var Context.decoderMode: Int
        get() = prefs(this).getInt("decoder_mode", DECODER_HW)
        set(v) = prefs(this).edit().putInt("decoder_mode", v).apply()

    fun decoderLabel(mode: Int): String = when (mode) {
        DECODER_HW_PLUS -> "HW+"
        DECODER_SW -> "SW"
        else -> "HW"
    }

    const val AUDIO_STEREO = 0
    const val AUDIO_MONO = 1
    const val AUDIO_LEFT = 2
    const val AUDIO_RIGHT = 3

    /** 0 = Stereo (default), 1 = Mono, 2 = Left, 3 = Right. */
    var Context.audioChannelMode: Int
        get() = prefs(this).getInt("audio_channel_mode", AUDIO_STEREO)
        set(v) = prefs(this).edit().putInt("audio_channel_mode", v).apply()

    /** Back/Home while playing minimizes to PiP instead of stopping. */
    var Context.minimizeOnBack: Boolean
        get() = prefs(this).getBoolean("minimize_on_back", true)
        set(v) = prefs(this).edit().putBoolean("minimize_on_back", v).apply()

    // ---- player gestures ----
    var Context.gestureVolume: Boolean
        get() = prefs(this).getBoolean("gesture_volume", true)
        set(v) = prefs(this).edit().putBoolean("gesture_volume", v).apply()

    var Context.gestureBrightness: Boolean
        get() = prefs(this).getBoolean("gesture_brightness", true)
        set(v) = prefs(this).edit().putBoolean("gesture_brightness", v).apply()

    var Context.gestureSeek: Boolean
        get() = prefs(this).getBoolean("gesture_seek", true)
        set(v) = prefs(this).edit().putBoolean("gesture_seek", v).apply()

    /** Seconds skipped on double-tap. */
    var Context.doubleTapSec: Int
        get() = prefs(this).getInt("double_tap_sec", 10)
        set(v) = prefs(this).edit().putInt("double_tap_sec", v).apply()

    /** Playback speed while long-pressing. */
    var Context.longPressSpeed: Float
        get() = prefs(this).getFloat("long_press_speed", 2f)
        set(v) = prefs(this).edit().putFloat("long_press_speed", v).apply()

    // ---- subtitles ----
    /** Subtitle text size as a fraction of video height. */
    var Context.subtitleSize: Float
        get() = prefs(this).getFloat("subtitle_size", 0.055f)
        set(v) = prefs(this).edit().putFloat("subtitle_size", v).apply()

    var Context.subtitleColor: Int
        get() = prefs(this).getInt("subtitle_color", Color.WHITE)
        set(v) = prefs(this).edit().putInt("subtitle_color", v).apply()

    var Context.subtitleBg: Int
        get() = prefs(this).getInt("subtitle_bg", 0x66000000)
        set(v) = prefs(this).edit().putInt("subtitle_bg", v).apply()

    /** Bottom padding as a fraction of video height. */
    var Context.subtitleBottomPadding: Float
        get() = prefs(this).getFloat("subtitle_bottom_padding", 0.08f)
        set(v) = prefs(this).edit().putFloat("subtitle_bottom_padding", v).apply()

    // ---- audio / equalizer ----
    var Context.eqEnabled: Boolean
        get() = prefs(this).getBoolean("eq_enabled", false)
        set(v) = prefs(this).edit().putBoolean("eq_enabled", v).apply()

    var Context.eqPreset: Int
        get() = prefs(this).getInt("eq_preset", 0)
        set(v) = prefs(this).edit().putInt("eq_preset", v).apply()

    /** Volume boost in millibels. */
    var Context.volumeBoostMb: Int
        get() = prefs(this).getInt("volume_boost_mb", 0)
        set(v) = prefs(this).edit().putInt("volume_boost_mb", v).apply()

    // ---- playback behaviour ----
    var Context.resumePrompt: Boolean
        get() = prefs(this).getBoolean("resume_prompt", true)
        set(v) = prefs(this).edit().putBoolean("resume_prompt", v).apply()

    /** Check GitHub for a newer HV Player on launch (default ON). */
    var Context.autoCheckUpdates: Boolean
        get() = prefs(this).getBoolean("auto_check_updates", true)
        set(v) = prefs(this).edit().putBoolean("auto_check_updates", v).apply()

    var Context.lastUpdateCheckMs: Long
        get() = prefs(this).getLong("last_update_check_ms", 0L)
        set(v) = prefs(this).edit().putLong("last_update_check_ms", v).apply()

    var Context.autoPlayNext: Boolean
        get() = prefs(this).getBoolean("auto_play_next", true)
        set(v) = prefs(this).edit().putBoolean("auto_play_next", v).apply()

    // ---- resume positions: uri -> {pos, dur, title, updated} ----
    data class Resume(val posMs: Long, val durMs: Long, val title: String, val updated: Long)

    fun saveResume(ctx: Context, uri: String, posMs: Long, durMs: Long, title: String) {
        if (durMs <= 0) return
        if (posMs < 5_000 || posMs > durMs - 10_000) {
            clearResume(ctx, uri)
            return
        }
        val all = loadAll(ctx)
        all.put(
            uri,
            JSONObject()
                .put("pos", posMs).put("dur", durMs)
                .put("title", title).put("updated", System.currentTimeMillis())
        )
        prefs(ctx).edit().putString("resume_map", all.toString()).apply()
    }

    fun resumeFor(ctx: Context, uri: String): Resume? {
        val o = loadAll(ctx).optJSONObject(uri) ?: return null
        return Resume(o.optLong("pos"), o.optLong("dur"), o.optString("title"), o.optLong("updated"))
    }

    fun allResumes(ctx: Context): Map<String, Resume> {
        val all = loadAll(ctx)
        val out = mutableMapOf<String, Resume>()
        all.keys().forEach { k ->
            val o = all.optJSONObject(k) ?: return@forEach
            out[k] = Resume(o.optLong("pos"), o.optLong("dur"), o.optString("title"), o.optLong("updated"))
        }
        return out
    }

    fun clearResume(ctx: Context, uri: String) {
        val all = loadAll(ctx)
        all.remove(uri)
        prefs(ctx).edit().putString("resume_map", all.toString()).apply()
    }

    private fun loadAll(ctx: Context): JSONObject {
        val raw = prefs(ctx).getString("resume_map", null) ?: return JSONObject()
        return try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
    }

    // ---- per-file subtitle delay (ms) ----
    fun subtitleDelayMs(ctx: Context, uri: String): Long =
        prefs(ctx).getLong("sub_delay_$uri", 0L)

    fun setSubtitleDelayMs(ctx: Context, uri: String, delayMs: Long) {
        prefs(ctx).edit().putLong("sub_delay_$uri", delayMs).apply()
    }

    // ---- string sets (favorites / hidden folders / private) ----
    private fun getSet(ctx: Context, key: String): Set<String> =
        prefs(ctx).getStringSet(key, emptySet())?.toSet() ?: emptySet()

    private fun putSet(ctx: Context, key: String, value: Set<String>) {
        prefs(ctx).edit().putStringSet(key, value.toSet()).apply()
    }

    private fun toggleInSet(ctx: Context, key: String, item: String): Boolean {
        val set = getSet(ctx, key).toMutableSet()
        val nowIn = if (set.contains(item)) { set.remove(item); false }
                    else { set.add(item); true }
        putSet(ctx, key, set)
        return nowIn
    }

    // ---- favorites ----
    /** Returns true if [uri] is a favorite after the toggle. */
    fun toggleFavorite(ctx: Context, uri: String): Boolean = toggleInSet(ctx, "favorites", uri)
    fun isFavorite(ctx: Context, uri: String): Boolean = getSet(ctx, "favorites").contains(uri)
    fun favoriteUris(ctx: Context): Set<String> = getSet(ctx, "favorites")

    // ---- hidden folders (by folder/bucket name) ----
    fun hideFolder(ctx: Context, name: String) =
        putSet(ctx, "hidden_folders", getSet(ctx, "hidden_folders") + name)
    fun unhideFolder(ctx: Context, name: String) =
        putSet(ctx, "hidden_folders", getSet(ctx, "hidden_folders") - name)
    fun hiddenFolders(ctx: Context): Set<String> = getSet(ctx, "hidden_folders")

    // ---- private vault (PIN stored as SHA-256 hash only) ----
    fun setPrivatePin(ctx: Context, pin: String?) {
        val edit = prefs(ctx).edit()
        if (pin.isNullOrEmpty()) edit.remove("private_pin_hash")
        else edit.putString("private_pin_hash", sha256(pin))
        edit.apply()
    }

    fun hasPrivatePin(ctx: Context): Boolean =
        prefs(ctx).getString("private_pin_hash", null) != null

    fun checkPrivatePin(ctx: Context, pin: String): Boolean {
        val stored = prefs(ctx).getString("private_pin_hash", null) ?: return false
        return stored == sha256(pin)
    }

    /** Returns true if [uri] is private after the toggle. */
    fun togglePrivate(ctx: Context, uri: String): Boolean = toggleInSet(ctx, "private_uris", uri)
    fun isPrivate(ctx: Context, uri: String): Boolean = getSet(ctx, "private_uris").contains(uri)
    fun privateUris(ctx: Context): Set<String> = getSet(ctx, "private_uris")

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    // ---- last music queue (for mini bar / reopening player) ----
    data class AudioQueue(
        val uris: List<String>, val titles: List<String>,
        val artists: List<String>, val albums: List<String>, val index: Int
    )

    fun saveAudioQueue(
        ctx: Context, uris: List<String>, titles: List<String>,
        artists: List<String>, albums: List<String>, index: Int
    ) {
        fun arr(values: List<String>) = JSONArray().apply { values.forEach { put(it) } }
        val obj = JSONObject()
            .put("uris", arr(uris)).put("titles", arr(titles))
            .put("artists", arr(artists)).put("albums", arr(albums))
            .put("index", index)
        prefs(ctx).edit().putString("audio_queue", obj.toString()).apply()
    }

    fun loadAudioQueue(ctx: Context): AudioQueue? {
        val raw = prefs(ctx).getString("audio_queue", null) ?: return null
        return try {
            val obj = JSONObject(raw)
            fun list(key: String): List<String> {
                val a = obj.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).map { a.optString(it) }
            }
            val uris = list("uris")
            if (uris.isEmpty()) null else AudioQueue(
                uris, list("titles"), list("artists"), list("albums"),
                obj.optInt("index", 0).coerceIn(0, uris.lastIndex)
            )
        } catch (e: Exception) {
            null
        }
    }

    fun clearAudioQueue(ctx: Context) =
        prefs(ctx).edit().remove("audio_queue").apply()

    // ---- recent (newest first, max 50) ----
    fun recordRecent(ctx: Context, uri: String, title: String) {
        val list = loadRecent(ctx).filter { it.first != uri }.toMutableList()
        list.add(0, uri to title)
        val arr = JSONArray()
        list.take(50).forEach { (u, t) -> arr.put(JSONObject().put("uri", u).put("title", t)) }
        prefs(ctx).edit().putString("recent_list", arr.toString()).apply()
    }

    fun recentUris(ctx: Context): List<String> = loadRecent(ctx).map { it.first }

    private fun loadRecent(ctx: Context): List<Pair<String, String>> {
        val raw = prefs(ctx).getString("recent_list", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val uri = o.optString("uri")
                if (uri.isEmpty()) null else uri to o.optString("title")
            }
        } catch (e: Exception) { emptyList() }
    }
}
