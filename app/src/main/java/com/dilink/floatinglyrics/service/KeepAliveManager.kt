package com.dilink.floatinglyrics.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import com.dilink.floatinglyrics.data.LyricsPrefs
import com.dilink.floatinglyrics.receiver.KeepAliveReceiver

/**
 * Coordinates compliant multi-layer auto-start and keep-alive on BYD DiLink head units:
 * 1. Periodic JobScheduler guard (15m, persisted across reboots).
 * 2. Non-exact AlarmManager delayed wake-up after task swipe / process eviction (no special alarm permission required).
 * 3. Direct shortcuts to BYD AppStartManagement ("禁止后台启动") and battery optimization exemption.
 */
object KeepAliveManager {
    const val JOB_ID = 20261
    const val ACTION_KEEP_ALIVE_RESTART = "com.dilink.floatinglyrics.ACTION_KEEP_ALIVE_RESTART"
    private const val PERIODIC_INTERVAL_MS = 15 * 60 * 1000L

    fun syncKeepAliveSchedule(context: Context) {
        val appCtx = context.applicationContext
        val scheduler = appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        if (!LyricsPrefs.isKeepAliveActive(appCtx)) {
            runCatching { scheduler.cancel(JOB_ID) }
            cancelPendingRestart(appCtx)
            return
        }
        runCatching {
            val component = ComponentName(appCtx, KeepAliveJobService::class.java)
            val info = JobInfo.Builder(JOB_ID, component)
                .setPeriodic(PERIODIC_INTERVAL_MS)
                .setPersisted(true)
                .build()
            scheduler.schedule(info)
        }
    }

    fun isKeepAliveJobScheduled(context: Context): Boolean {
        val scheduler = context.applicationContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            ?: return false
        return runCatching {
            scheduler.allPendingJobs.any { it.id == JOB_ID }
        }.getOrDefault(false)
    }

    fun scheduleImmediateRestart(context: Context, delayMs: Long = 1500L) {
        val appCtx = context.applicationContext
        if (!LyricsPrefs.isKeepAliveActive(appCtx)) return
        runCatching {
            val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = buildRestartPendingIntent(appCtx)
            val triggerAt = SystemClock.elapsedRealtime() + delayMs
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
        }
    }

    private fun cancelPendingRestart(context: Context) {
        runCatching {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, KeepAliveReceiver::class.java).apply {
                action = ACTION_KEEP_ALIVE_RESTART
            }
            val pi = PendingIntent.getBroadcast(
                context,
                JOB_ID,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: return
            am.cancel(pi)
            pi.cancel()
        }
    }

    private fun buildRestartPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, KeepAliveReceiver::class.java).apply {
            action = ACTION_KEEP_ALIVE_RESTART
        }
        return PendingIntent.getBroadcast(
            context,
            JOB_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@runCatching false
            pm.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false)
    }

    /**
     * Opens BYD's native AppStartManagement ("禁止后台启动") UI with safe fallbacks.
     */
    fun openBydAutoStartSettings(context: Context): String? {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val candidates = listOf(
            Intent().setComponent(
                ComponentName(
                    "com.byd.appstartmanagement",
                    "com.byd.appstartmanagement.frame.AppStartManagement"
                )
            ),
            Intent().setComponent(
                ComponentName(
                    "com.byd.carsettings",
                    "com.byd.systemsettings.applications2.view.ApplicationDetailActivity"
                )
            ).apply { data = pkgUri },
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = context.packageManager.resolveActivity(intent, 0) ?: continue
            val ok = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) {
                return "${resolved.activityInfo.packageName}/${resolved.activityInfo.name.substringAfterLast('.')}"
            }
        }
        return null
    }

    fun openBatteryOptimizationSettings(context: Context): Boolean {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val candidates = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }
}
