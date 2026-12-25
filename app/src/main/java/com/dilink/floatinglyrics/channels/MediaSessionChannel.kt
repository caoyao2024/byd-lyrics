package com.dilink.floatinglyrics.channels

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.dilink.floatinglyrics.service.CarNotificationListenerService

/**
 * Channel 2: Standard Android MediaSession listener backed by CarNotificationListenerService.
 * Captures all active music apps (built-in or third-party) once Notification Access is granted.
 */
class MediaSessionChannel(
    context: Context,
    private val preferredPackages: Set<String>,
    private val callback: Callback
) {
    interface Callback {
        fun onSessionUpdate(
            sourcePkg: String,
            appLabel: String,
            title: String,
            artist: String,
            album: String,
            durationMs: Long,
            state: Int,
            positionMs: Long,
            updatedAtMs: Long,
            speed: Float,
            embeddedLyrics: String?
        )

        fun onSessionCleared()
        fun onStatusChanged()
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listenerComponent = ComponentName(appContext, CarNotificationListenerService::class.java)

    private var sessionManager: MediaSessionManager? = null
    private var listenerRegistered = false
    private val tracked = mutableListOf<Pair<MediaController, MediaController.Callback>>()

    @Volatile
    var status: String = "未启动"
        private set

    @Volatile
    var activeSessionsSummary: String = "尚未检测到活跃媒体会话"
        private set

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        rebindControllers(controllers.orEmpty())
    }

    @Synchronized
    fun start() {
        refreshSessions()
    }

    @Synchronized
    fun stop() {
        if (listenerRegistered) {
            runCatching { sessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener) }
            listenerRegistered = false
        }
        clearTracked()
        status = "已停止"
        callback.onStatusChanged()
    }

    @Synchronized
    fun refreshSessions(forceRebind: Boolean = false) {
        if (!isNotificationAccessGranted(appContext)) {
            status = "未授予「通知使用权」（授权后可通吃所有车机音乐 App）"
            activeSessionsSummary = "未授予通知使用权"
            clearTracked()
            callback.onStatusChanged()
            return
        }
        if (!forceRebind && listenerRegistered && tracked.isNotEmpty()) {
            return
        }
        try {
            val mgr = sessionManager ?: (appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager)
                ?.also { sessionManager = it }
            if (mgr == null) {
                status = "系统 MediaSessionManager 不可用"
                callback.onStatusChanged()
                return
            }
            if (!listenerRegistered) {
                mgr.addOnActiveSessionsChangedListener(sessionsChangedListener, listenerComponent, mainHandler)
                listenerRegistered = true
            }
            rebindControllers(mgr.getActiveSessions(listenerComponent))
        } catch (_: SecurityException) {
            status = "未获得通知使用权（SecurityException）"
            clearTracked()
            callback.onStatusChanged()
        } catch (t: Throwable) {
            status = "监听异常：${t.javaClass.simpleName}"
            callback.onStatusChanged()
        }
    }

    @Synchronized
    private fun rebindControllers(controllers: List<MediaController>) {
        clearTracked()
        val filtered = controllers.filter { it.packageName != appContext.packageName }
        if (filtered.isEmpty()) {
            status = "已授权（当前无活跃音乐会话）"
            activeSessionsSummary = "已授权通知使用权，当前无活跃 MediaSession"
            callback.onSessionCleared()
            callback.onStatusChanged()
            return
        }

        val lines = mutableListOf<String>()
        for (mc in filtered) {
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    runCatching { emitBestController() }
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    runCatching { emitBestController() }
                }

                override fun onExtrasChanged(extras: Bundle?) {
                    runCatching { emitBestController() }
                }
            }
            runCatching {
                mc.registerCallback(cb, mainHandler)
                tracked.add(mc to cb)
            }
            val pkg = mc.packageName.orEmpty()
            val title = runCatching { extractTitle(mc.metadata) }.getOrDefault("")
            val stateLabel = runCatching { playbackStateLabel(mc.playbackState?.state) }.getOrDefault("无状态")
            lines.add("${resolveAppLabel(appContext, pkg)} ($pkg) [$stateLabel] ${title.ifBlank { "-" }}")
        }
        activeSessionsSummary = lines.joinToString("\n")
        runCatching { emitBestController() }
    }

    @Synchronized
    private fun clearTracked() {
        for ((mc, cb) in tracked) {
            runCatching { mc.unregisterCallback(cb) }
        }
        tracked.clear()
    }

    @Synchronized
    fun emitBestController() {
        runCatching {
            if (tracked.isEmpty()) return@runCatching
            val best = tracked.map { it.first }.maxByOrNull { runCatching { scoreController(it) }.getOrDefault(0) }
                ?: return@runCatching
            val meta = runCatching { best.metadata }.getOrNull()
            val ps = runCatching { best.playbackState }.getOrNull()
            val pkg = best.packageName.orEmpty()
            val appLabel = resolveAppLabel(appContext, pkg)
            val title = extractTitle(meta)
            val artist = extractArtist(meta)
            val album = runCatching { meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty() }.getOrDefault("")
            val duration = runCatching {
                meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
            }.getOrDefault(0L)
            val lyrics = pickLyricFromMetadata(meta)
                ?: pickLyricFromBundle(runCatching { ps?.extras }.getOrNull())
                ?: pickLyricFromBundle(runCatching { best.extras }.getOrNull())
            val state = ps?.state ?: PlaybackState.STATE_NONE
            val pos = ps?.position?.coerceAtLeast(0L) ?: 0L
            val updatedAt = ps?.lastPositionUpdateTime?.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
            val speed = ps?.playbackSpeed?.takeIf { it > 0f } ?: 1.0f

            status = "监听中：$appLabel ($pkg)"
            callback.onStatusChanged()
            if (title.isNotBlank() || !lyrics.isNullOrBlank()) {
                callback.onSessionUpdate(
                    sourcePkg = pkg,
                    appLabel = appLabel,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = duration,
                    state = state,
                    positionMs = pos,
                    updatedAtMs = updatedAt,
                    speed = speed,
                    embeddedLyrics = lyrics
                )
            }
        }
    }

    private fun scoreController(mc: MediaController): Int {
        var score = 0
        when (mc.playbackState?.state) {
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_FAST_FORWARDING,
            PlaybackState.STATE_REWINDING -> score += 120
            PlaybackState.STATE_BUFFERING -> score += 90
            PlaybackState.STATE_PAUSED -> score += 25
        }
        val pkg = mc.packageName.orEmpty()
        if (pkg in preferredPackages) score += 35
        if (pkg.contains("byd", ignoreCase = true) || pkg.contains("kuwo", ignoreCase = true)) score += 15
        if (extractTitle(mc.metadata).isNotBlank()) score += 10
        return score
    }

    companion object {
        fun isNotificationAccessGranted(context: Context): Boolean {
            return runCatching {
                val component = ComponentName(context, CarNotificationListenerService::class.java)
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners"
                ) ?: return@runCatching false
                enabled.split(':').any { item ->
                    val trimmed = item.trim()
                    trimmed.equals(component.flattenToString(), ignoreCase = true) ||
                        trimmed.equals(component.flattenToShortString(), ignoreCase = true)
                }
            }.getOrDefault(false)
        }

        fun extractTitle(meta: MediaMetadata?): String {
            if (meta == null) return ""
            return meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.takeIf { it.isNotBlank() }
                ?: meta.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                ?: ""
        }

        fun extractArtist(meta: MediaMetadata?): String {
            if (meta == null) return ""
            return meta.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
                ?: meta.getString(MediaMetadata.METADATA_KEY_AUTHOR)?.takeIf { it.isNotBlank() }
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.takeIf { it.isNotBlank() }
                ?: ""
        }

        fun pickLyricFromMetadata(meta: MediaMetadata?): String? {
            if (meta == null) return null
            return runCatching {
                for (key in meta.keySet()) {
                    val lower = key.lowercase()
                    if (lower.contains("lyric") || lower.contains("lrc")) {
                        val cs = meta.getText(key)
                        if (!cs.isNullOrBlank()) return@runCatching cs.toString()
                    }
                }
                null
            }.getOrNull()
        }

        fun pickLyricFromBundle(bundle: Bundle?): String? {
            if (bundle == null) return null
            return runCatching {
                for (key in bundle.keySet()) {
                    val lower = key.lowercase()
                    if (lower.contains("lyric") || lower.contains("lrc")) {
                        val v = bundle.getCharSequence(key)?.toString() ?: bundle.getString(key)
                        if (!v.isNullOrBlank()) return@runCatching v
                    }
                }
                null
            }.getOrNull()
        }

        fun resolveAppLabel(context: Context, pkg: String): String = when (pkg) {
            "com.byd.mediacenter" -> "比亚迪多媒体"
            "com.byd.automultimedia" -> "比亚迪车机音乐"
            "com.byd.mediacontroller" -> "比亚迪媒体控制器"
            "cn.kuwo.kwmusiccar" -> "酷我音乐车机版"
            "com.tencent.qqmusiccar" -> "QQ音乐车机版"
            "com.kugou.android.auto" -> "酷狗音乐车机版"
            "com.netease.cloudmusic.iot" -> "网易云音乐车机版"
            "com.vivid.music.byd" -> "Spotify (BYD)"
            else -> runCatching {
                val info = context.packageManager.getApplicationInfo(pkg, 0)
                context.packageManager.getApplicationLabel(info).toString()
            }.getOrDefault(pkg)
        }

        fun playbackStateLabel(state: Int?): String = when (state) {
            PlaybackState.STATE_PLAYING -> "播放中"
            PlaybackState.STATE_PAUSED -> "已暂停"
            PlaybackState.STATE_BUFFERING -> "缓冲中"
            PlaybackState.STATE_STOPPED -> "已停止"
            PlaybackState.STATE_NONE -> "空闲"
            null -> "无状态"
            else -> "状态($state)"
        }
    }
}
