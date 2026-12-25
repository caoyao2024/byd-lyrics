package com.dilink.floatinglyrics.service

import android.app.job.JobParameters
import android.app.job.JobService
import android.provider.Settings
import com.dilink.floatinglyrics.data.LyricsPrefs

/**
 * Periodic 15-minute keep-alive check persisted across reboots.
 * Gently restarts FloatingLyricService only if the user has kept both overlay and keep-alive enabled.
 */
class KeepAliveJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        if (LyricsPrefs.isKeepAliveActive(this) &&
            Settings.canDrawOverlays(this) &&
            !FloatingLyricService.isRunning
        ) {
            FloatingLyricService.start(this)
        }
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
