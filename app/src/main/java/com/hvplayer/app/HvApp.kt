package com.hvplayer.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/** HV Player. No analytics, no tracking, no ads SDK. */
class HvApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("hv_prefs", MODE_PRIVATE)
        if (!prefs.getBoolean("english_default_applied", false)) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en"))
            prefs.edit().putBoolean("english_default_applied", true).apply()
        }
    }
}
