package com.dilink.floatinglyrics.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.dilink.floatinglyrics.data.LyricsPrefs
import com.dilink.floatinglyrics.service.FloatingLyricService
import com.dilink.floatinglyrics.service.KeepAliveManager

/**
 * Receives delayed non-exact restart alarms after task swipe or process eviction.
 */
class KeepAliveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != KeepAliveManager.ACTION_KEEP_ALIVE_RESTART) return
        if (LyricsPrefs.isKeepAliveActive(context) &&
            Settings.canDrawOverlays(context) &&
            !FloatingLyricService.isRunning
        ) {
            FloatingLyricService.start(context)
        }
    }
}
