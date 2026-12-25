package com.dilink.floatinglyrics.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.dilink.floatinglyrics.data.LyricsPrefs
import com.dilink.floatinglyrics.service.FloatingLyricService
import com.dilink.floatinglyrics.service.KeepAliveManager

/**
 * Direct-Boot-safe receiver that restores floating lyrics automatically when the BYD head unit
 * boots, unlocks, wakes from ACC/quick-sleep, or finishes an in-place APK upgrade.
 */
class CarBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in RESTORE_ACTIONS) return

        // Use Device-Protected storage check so LOCKED_BOOT_COMPLETED never throws IllegalStateException
        if (LyricsPrefs.isAutoRestoreEligible(context) && Settings.canDrawOverlays(context)) {
            FloatingLyricService.start(context)
            KeepAliveManager.syncKeepAliveSchedule(context)
        }
    }

    companion object {
        private val RESTORE_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_USER_UNLOCKED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
            "com.byd.intent.action.ACC_ON"
        )
    }
}
