package com.dilink.floatinglyrics

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.dilink.floatinglyrics.data.LyricsConfig
import com.dilink.floatinglyrics.data.LyricsPrefs
import com.dilink.floatinglyrics.media.MediaRepository
import com.dilink.floatinglyrics.util.CrashLogger

class LyricsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        LyricsPrefs.init(this)
        MediaRepository.init(this)
        applyNightMode(LyricsPrefs.config.value.themeMode)
    }

    companion object {
        fun applyNightMode(themeMode: Int) {
            val mode = when (themeMode) {
                LyricsConfig.THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
                LyricsConfig.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            AppCompatDelegate.setDefaultNightMode(mode)
        }
    }
}
