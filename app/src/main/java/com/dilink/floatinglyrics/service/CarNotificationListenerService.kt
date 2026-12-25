package com.dilink.floatinglyrics.service

import android.app.Notification
import android.content.Context
import android.media.session.MediaSession
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.dilink.floatinglyrics.channels.MediaSessionChannel
import com.dilink.floatinglyrics.data.LyricsPrefs
import com.dilink.floatinglyrics.media.MediaRepository

/**
 * NotificationListenerService anchor for MediaSessionChannel and status-bar ticker/lyric fallback.
 * Also wakes FloatingLyricService on reconnect when keep-alive is enabled.
 */
class CarNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        MediaRepository.onNotificationListenerChanged(this, true)
        if (LyricsPrefs.isKeepAliveActive(this) &&
            Settings.canDrawOverlays(this) &&
            !FloatingLyricService.isRunning
        ) {
            FloatingLyricService.start(this)
        }
        scanActiveNotifications()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        MediaRepository.onNotificationListenerChanged(this, false)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null || sbn.packageName == packageName) return
        runCatching { inspectNotificationForLyrics(sbn) }
    }

    private fun scanActiveNotifications() {
        runCatching {
            activeNotifications?.forEach { sbn ->
                if (sbn.packageName != packageName) {
                    runCatching { inspectNotificationForLyrics(sbn) }
                }
            }
        }
    }

    private fun inspectNotificationForLyrics(sbn: StatusBarNotification) {
        val notif = sbn.notification ?: return
        val pkg = sbn.packageName ?: return
        val extras = notif.extras ?: Bundle.EMPTY

        val hasMediaToken = extractMediaToken(extras) != null
        val isMusicPkg = pkg in MediaRepository.PREFERRED_CAR_MUSIC_PACKAGES ||
            pkg.contains("music", ignoreCase = true) ||
            pkg.contains("media", ignoreCase = true) ||
            pkg.contains("kuwo", ignoreCase = true) ||
            pkg.contains("kugou", ignoreCase = true) ||
            pkg.contains("audio", ignoreCase = true) ||
            notif.category == Notification.CATEGORY_TRANSPORT

        if (!hasMediaToken && !isMusicPkg) return

        val appLabel = MediaSessionChannel.resolveAppLabel(this, pkg)
        val notifTitle = runCatching {
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
        val notifText = runCatching {
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
        val ticker = notif.tickerText?.toString()?.trim().orEmpty()

        // 1. Standard Android / Car status-bar lyric protocol (Notification.tickerText)
        if (ticker.isNotBlank() && isLikelyLiveLyric(ticker, notifTitle, notifText)) {
            MediaRepository.updateDirectLyric(
                lyricLine = ticker,
                packageName = pkg,
                appLabel = appLabel,
                channelName = "通知栏直通歌词 ($appLabel)",
                optionalTitle = notifTitle,
                optionalArtist = notifText
            )
            return
        }

        // 2. Notification extras with explicit lyric keys
        val keys = runCatching { extras.keySet() }.getOrNull() ?: return
        for (key in keys) {
            val lower = key.lowercase()
            if (lower.contains("lyric") || lower.contains("lrc")) {
                val value = runCatching {
                    extras.getCharSequence(key)?.toString()?.trim() ?: extras.getString(key)?.trim()
                }.getOrNull()
                if (!value.isNullOrBlank()) {
                    MediaRepository.updateDirectLyric(
                        lyricLine = value,
                        packageName = pkg,
                        appLabel = appLabel,
                        channelName = "通知扩展直通歌词 ($appLabel)",
                        optionalTitle = notifTitle,
                        optionalArtist = notifText
                    )
                    return
                }
            }
        }
    }

    private fun isLikelyLiveLyric(ticker: String, title: String, text: String): Boolean {
        if (ticker.length < 2 || ticker.length > 140) return false
        if (ticker == title) return false
        if (title.isNotBlank() && text.isNotBlank() && (ticker == "$title - $text" || ticker == "$text - $title")) {
            return false
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun extractMediaToken(extras: Bundle): MediaSession.Token? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
            } else {
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION)
            }
        }.getOrNull()
    }

    companion object {
        fun isPermissionGranted(context: Context): Boolean =
            MediaSessionChannel.isNotificationAccessGranted(context)

        fun requestRebindIfPermitted(context: Context) {
            if (!isPermissionGranted(context)) return
            runCatching {
                requestRebind(android.content.ComponentName(context, CarNotificationListenerService::class.java))
            }
        }
    }
}
