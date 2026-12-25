package com.dilink.floatinglyrics.channels

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.ContextCompat

/**
 * Channel 4: Zero-permission dynamic broadcast fallback covering standard Android,
 * BYD head unit, NetEase, Kugou, QQ Music, Kuwo, MIUI, and Ximalaya music broadcasts.
 */
class MediaBroadcastChannel(
    context: Context,
    private val callback: Callback
) {
    interface Callback {
        fun onBroadcastUpdate(
            title: String?,
            artist: String?,
            lyric: String?,
            durationMs: Long?,
            playing: Boolean?,
            positionMs: Long?,
            updatedAtMs: Long,
            action: String
        )

        fun onStatusChanged()
    }

    private val appContext = context.applicationContext
    private var registered = false

    @Volatile
    var status: String = "监听标准与车机音乐广播（零权限兜底）"
        private set

    private var lastTitle: String? = null
    private var lastArtist: String? = null
    private var lastDuration: Long = 0L
    private var lastPlaying: Boolean = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            runCatching {
                val action = intent?.action ?: return@runCatching
                val extras = runCatching { intent.extras }.getOrNull() ?: return@runCatching

                val title = firstString(
                    extras,
                    "track", "title", "song", "songName", "song_name", "music_name", "musicName", "media_title", "name"
                )
                val artist = firstString(
                    extras,
                    "artist", "singer", "singerName", "singer_name", "author", "artistName"
                )
                val lyric = firstString(
                    extras,
                    "lyric", "lrc", "current_lyric", "currentLyric", "lyrics", "lyric_text", "lyricText", "byd_lyric"
                )
                val duration = firstLong(extras, "duration", "totalTime", "total_time", "maxTime")
                val pos = firstLong(extras, "position", "currentTime", "current_time", "progress", "curTime", "playTime")
                val playing = parsePlaying(extras)

                val songChanged = !title.isNullOrBlank() && title != lastTitle
                if (!title.isNullOrBlank()) lastTitle = title
                if (!artist.isNullOrBlank()) lastArtist = artist
                if (duration != null && duration > 0L) lastDuration = duration
                if (playing != null) lastPlaying = playing
                else if (songChanged) lastPlaying = true

                if (title != null || artist != null || lyric != null || playing != null || pos != null) {
                    val displayTrack = lastTitle ?: title ?: "广播更新"
                    status = "收到广播：$displayTrack"
                    callback.onStatusChanged()
                    callback.onBroadcastUpdate(
                        title = title ?: lastTitle,
                        artist = artist ?: lastArtist,
                        lyric = lyric,
                        durationMs = duration ?: lastDuration.takeIf { it > 0L },
                        playing = playing ?: lastPlaying,
                        positionMs = pos ?: if (songChanged) 0L else null,
                        updatedAtMs = SystemClock.elapsedRealtime(),
                        action = action
                    )
                }
            }
        }
    }

    @Synchronized
    fun start() {
        if (registered) return
        val filter = IntentFilter().apply {
            SUPPORTED_ACTIONS.forEach { addAction(it) }
        }
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            registered = true
        }
    }

    @Synchronized
    fun stop() {
        if (!registered) return
        runCatching { appContext.unregisterReceiver(receiver) }
        registered = false
        status = "已停止"
        callback.onStatusChanged()
    }

    private fun parsePlaying(extras: Bundle): Boolean? {
        return runCatching {
            for (k in listOf("playing", "isPlaying", "is_playing", "playstate", "play_state", "state", "status")) {
                if (!extras.containsKey(k)) continue
                @Suppress("DEPRECATION")
                val value = extras.get(k)
                when (value) {
                    is Boolean -> return@runCatching value
                    is Int -> return@runCatching value == 1 || value == 3
                    is String -> {
                        val lower = value.lowercase()
                        if (lower == "true" || lower == "playing" || lower == "1" || lower == "start") return@runCatching true
                        if (lower == "false" || lower == "paused" || lower == "stopped" || lower == "0") return@runCatching false
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun firstString(bundle: Bundle, vararg keys: String): String? {
        for (k in keys) {
            val v = runCatching {
                bundle.getCharSequence(k)?.toString()?.trim() ?: bundle.getString(k)?.trim()
            }.getOrNull()
            if (!v.isNullOrBlank()) return v
        }
        return null
    }

    private fun firstLong(bundle: Bundle, vararg keys: String): Long? {
        return runCatching {
            for (k in keys) {
                if (!bundle.containsKey(k)) continue
                @Suppress("DEPRECATION")
                val obj = bundle.get(k)
                val parsed = when (obj) {
                    is Long -> obj
                    is Int -> obj.toLong()
                    is String -> obj.toLongOrNull()
                    else -> null
                }
                if (parsed != null && parsed >= 0L) return@runCatching parsed
            }
            null
        }.getOrNull()
    }

    companion object {
        val SUPPORTED_ACTIONS = listOf(
            // Standard Android & MIUI
            "com.android.music.metachanged",
            "com.android.music.playstatechanged",
            "com.android.music.playbackcomplete",
            "com.android.music.updateprogress",
            "com.miui.player.metachanged",
            "com.miui.player.playstatechanged",
            // BYD MediaCenter / MediaController / Music
            "com.byd.mediacenter.action.MEDIA_INFO",
            "com.byd.mediacenter.action.LYRIC_CHANGED",
            "com.byd.mediacenter.action.LYRIC",
            "com.byd.mediacenter.action.PLAY_STATE",
            "com.byd.mediacenter.action.TRACK_CHANGED",
            "com.byd.mediacenter.action.META_CHANGED",
            "com.byd.mediacenter.MUSIC_INFO",
            "com.byd.mediacontroller.action.MEDIA_INFO",
            "com.byd.mediacontroller.action.LYRIC_CHANGED",
            "com.byd.mediacontroller.action.PLAY_STATE",
            "com.byd.music.action.LYRIC",
            "com.byd.music.action.MEDIA_INFO",
            "com.byd.music.action.PLAY_STATE",
            "com.byd.media.LYRIC",
            "com.byd.intent.action.MUSIC_INFO",
            // NetEase
            "com.netease.cloudmusic.metachanged",
            "com.netease.cloudmusic.playstatechanged",
            "com.netease.cloudmusic.lyric",
            "com.netease.cloudmusic.iot.lyric",
            // Kugou
            "com.kugou.android.music.metachanged",
            "com.kugou.android.music.playstatechanged",
            "com.kugou.android.music.lyric",
            "com.kugou.android.auto.metachanged",
            "com.kugou.android.auto.playstatechanged",
            "com.kugou.android.auto.lyric",
            // QQ Music / WeCarFlow
            "com.tencent.qqmusic.metachanged",
            "com.tencent.qqmusic.playstatechanged",
            "com.tencent.qqmusiccar.action.LYRIC",
            "com.tencent.qqmusiccar.action.PLAY_STATE",
            "com.tencent.wecarflow.action.MEDIA_INFO",
            "com.tencent.wecarflow.action.LYRIC",
            // Kuwo Car
            "cn.kuwo.kwmusiccar.action.LYRIC_CHANGE",
            "cn.kuwo.kwmusiccar.action.PLAY_STATE",
            "cn.kuwo.player.action.LYRIC",
            // Ximalaya Car
            "com.ximalaya.ting.android.car.action.MEDIA_INFO",
            "com.ximalaya.ting.android.car.action.PLAY_STATE"
        )
    }
}
