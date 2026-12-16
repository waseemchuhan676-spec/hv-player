package com.hvplayer.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * All local state: resume positions, preferred audio/subtitle language,
 * per-file subtitle delay. Nothing leaves the phone.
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

    // ---- resume positions: uri -> {pos, dur, title, updated} ----
    data class Resume(val posMs: Long, val durMs: Long, val title: String, val updated: Long)

    fun saveResume(ctx: Context, uri: String, posMs: Long, durMs: Long, title: String) {
        if (durMs <= 0) return
        // Finished (or barely started) videos leave Continue Watching.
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
        return Resume(
            o.optLong("pos"), o.optLong("dur"),
            o.optString("title"), o.optLong("updated")
        )
    }

    fun allResumes(ctx: Context): Map<String, Resume> {
        val all = loadAll(ctx)
        val out = mutableMapOf<String, Resume>()
        all.keys().forEach { k ->
            val o = all.optJSONObject(k) ?: return@forEach
            out[k] = Resume(
                o.optLong("pos"), o.optLong("dur"),
                o.optString("title"), o.optLong("updated")
            )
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
        return try {
            JSONObject(raw)
        } catch (e: Exception) {
            JSONObject()
        }
    }

    // ---- per-file subtitle delay (ms), applied to external SRT/VTT ----
    fun subtitleDelayMs(ctx: Context, uri: String): Long =
        prefs(ctx).getLong("sub_delay_$uri", 0L)

    fun setSubtitleDelayMs(ctx: Context, uri: String, delayMs: Long) {
        prefs(ctx).edit().putLong("sub_delay_$uri", delayMs).apply()
    }
}
