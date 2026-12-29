package com.dilink.floatinglyrics.media

import android.content.Context
import android.media.session.PlaybackState
import android.os.SystemClock
import com.dilink.floatinglyrics.channels.BydMediaChannel
import com.dilink.floatinglyrics.channels.MediaBroadcastChannel
import com.dilink.floatinglyrics.channels.MediaBrowserChannel
import com.dilink.floatinglyrics.channels.MediaSessionChannel
import com.dilink.floatinglyrics.data.LyricsConfig
import com.dilink.floatinglyrics.data.LyricsPrefs
import com.dilink.floatinglyrics.lyrics.LocalLyricsLibrary
import com.dilink.floatinglyrics.lyrics.LrcParser
import com.dilink.floatinglyrics.lyrics.LyricCandidate
import com.dilink.floatinglyrics.lyrics.LyricsFetcher
import com.dilink.floatinglyrics.lyrics.ParsedLyrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ChannelStatusSnapshot(
    val bydStatus: String = "未启动",
    val sessionStatus: String = "未启动",
    val browserStatus: String = "未启动",
    val broadcastStatus: String = "未启动",
    val activeSource: Int = MediaRepository.SRC_NONE,
    val activeSourceLabel: String = "待连接",
    val browserConnectedCount: Int = 0,
    val browserConnectedNames: String = "",
    val browserDetailedReport: String = "尚未扫描车机零权限音乐通道",
    val activeSessionSummary: String = "尚未检测到活跃媒体会话",
    val localLrcCount: Int = 0
)

data class MediaSnapshot(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val packageName: String = "",
    val appLabel: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val positionUpdateElapsedMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val directLyricLine: String = "",
    val directLyricTimestampMs: Long = 0L,
    val embeddedLrcLineCount: Int = 0,
    val embeddedPlainLineCount: Int = 0,
    val sourceChannel: String = "等待车机音乐信号",
    val sourceType: Int = MediaRepository.SRC_NONE,
    val isBluetoothLiveLyric: Boolean = false,
    val isDemoMode: Boolean = false
) {
    fun currentPositionMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        if (!isPlaying || positionUpdateElapsedMs <= 0L) return positionMs.coerceAtLeast(0L)
        var rawDelta = (nowElapsedMs - positionUpdateElapsedMs).coerceAtLeast(0L)
        // BYD MediaController pushes periodic positions; cap extrapolation to avoid drift on stalls.
        if (sourceType == MediaRepository.SRC_BYD && rawDelta > MediaRepository.BYD_EXTRAPOLATE_CAP_MS) {
            rawDelta = MediaRepository.BYD_EXTRAPOLATE_CAP_MS
        }
        val delta = (rawDelta * playbackSpeed).toLong()
        val interpolated = (positionMs + delta).coerceAtLeast(0L)
        return if (durationMs > 0L) interpolated.coerceAtMost(durationMs) else interpolated
    }

    val trackKey: String get() = "${title.trim()}|${artist.trim()}"
}

data class LyricSourceOption(
    val id: String,
    val label: String,
    val active: Boolean
)

data class LyricDisplayState(
    val songHeader: String = "",
    val primaryLine: String = "等待车机音乐播放…",
    val secondaryLine: String = "",
    val upcomingLines: List<String> = emptyList(),
    val karaokeProgress: Float = -1f,
    val isWordTimedKaraoke: Boolean = false,
    val sourceLabel: String = "待机中",
    val isPlaying: Boolean = false,
    val hasActiveTrack: Boolean = false,
    val candidateCount: Int = 0,
    val candidateIndex: Int = 0
)

object MediaRepository {
    const val SRC_NONE = 0
    const val SRC_BYD = 1
    const val SRC_SESSION = 2
    const val SRC_BROWSER = 3
    const val SRC_BROADCAST = 4
    const val SRC_DEMO = 5
    const val BYD_EXTRAPOLATE_CAP_MS = 3_000L

    private val scopeErrorHandler = CoroutineExceptionHandler { _, throwable ->
        addLog("协程异常已拦截: ${throwable.javaClass.simpleName}: ${throwable.message}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + scopeErrorHandler)
    private val btLyricDetector = BluetoothAvrcpLyricDetector()
    private var appContext: Context? = null
    private var fetcher: LyricsFetcher? = null
    private var fetchJob: Job? = null

    private var bydChannel: BydMediaChannel? = null
    private var sessionChannel: MediaSessionChannel? = null
    private var browserChannel: MediaBrowserChannel? = null
    private var broadcastChannel: MediaBroadcastChannel? = null
    private var channelsStarted = false

    private val _snapshot = MutableStateFlow(MediaSnapshot())
    val snapshot: StateFlow<MediaSnapshot> = _snapshot.asStateFlow()

    private val _displayState = MutableStateFlow(LyricDisplayState())
    val displayState: StateFlow<LyricDisplayState> = _displayState.asStateFlow()

    private val _channelStatus = MutableStateFlow(ChannelStatusSnapshot())
    val channelStatus: StateFlow<ChannelStatusSnapshot> = _channelStatus.asStateFlow()

    private val _diagnosticLogs = MutableStateFlow<List<String>>(emptyList())
    val diagnosticLogs: StateFlow<List<String>> = _diagnosticLogs.asStateFlow()

    private val _listenerConnected = MutableStateFlow(false)
    val listenerConnected: StateFlow<Boolean> = _listenerConnected.asStateFlow()

    private var currentTrackKey: String = ""
    private var candidates: List<LyricCandidate> = emptyList()
    private var candidateIndex: Int = 0

    // Priority 1 (timed): LRC directly embedded by player/relay
    private var directParsedLyrics: ParsedLyrics = ParsedLyrics(emptyList())
    private var cachedEmbeddedLrc: ParsedLyrics = ParsedLyrics(emptyList())
    private var lastDirectLrcHash: Int = 0

    // Priority 2 (timed): Cached, local/USB .lrc, or online-matched LRC
    private var matchedParsedLyrics: ParsedLyrics = ParsedLyrics(emptyList())

    // Priority 3 (fallback): Unsynced multi-line plain lyrics embedded by a player
    private var plainFallbackLines: List<String> = emptyList()

    private var isFetchingLyrics: Boolean = false
    private var activeSourceType: Int = SRC_NONE
    private var activeSourceLabel: String = "待连接"
    private var pendingBydLyrics: String? = null

    private val demoLyrics: ParsedLyrics by lazy {
        LrcParser.parse(
            """
            [00:00.00]正在体验比亚迪 DiLink 车机悬浮歌词 v2.0
            [00:04.00]四通道智能切换：比亚迪中继 / 通知 / 直连 / 广播
            [00:08.50]手指按住歌词条，可在车机平板上自由拖动位置
            [00:13.00]位置调好后点击「锁定」，开启触摸穿透不挡导航
            [00:17.50]打开 360 全景影像自动隐藏，倒车视野更清晰
            [00:22.00]支持 U 盘本地 .lrc 歌词扫描与在线多源补全
            [00:26.50]通电自启动 + 多重后台守护，上车放歌即刻同步
            """.trimIndent(),
            sourceName = "模拟演示"
        )
    }

    private val demoDurationMs = 31_000L
    private var demoStartElapsedMs = 0L

    val PREFERRED_CAR_MUSIC_PACKAGES = setOf(
        "com.byd.mediacenter",
        "com.byd.automultimedia",
        "com.byd.musicwidget",
        "com.byd.mediacontroller",
        "cn.kuwo.kwmusiccar",
        "cn.kuwo.player",
        "com.tencent.qqmusiccar",
        "com.tencent.qqmusic",
        "com.kugou.android.auto",
        "com.kugou.android",
        "com.netease.cloudmusic.iot",
        "com.netease.cloudmusic",
        "com.vivid.music.byd",
        "com.ximalaya.ting.android.car"
    )

    fun init(context: Context) {
        val ctx = context.applicationContext
        if (appContext == null) {
            appContext = ctx
        }
        if (fetcher == null) {
            fetcher = LyricsFetcher(ctx)
        }
        ensureChannels(ctx)
    }

    private fun ensureChannels(ctx: Context) {
        if (bydChannel == null) {
            bydChannel = BydMediaChannel(ctx, object : BydMediaChannel.Callback {
                override fun onMetadata(
                    title: String?,
                    artist: String?,
                    durationMs: Long,
                    embeddedLyrics: String?
                ) {
                    if (_snapshot.value.isDemoMode) return
                    if (title.isNullOrBlank() && artist.isNullOrBlank() && embeddedLyrics.isNullOrBlank()) return
                    val cur = _snapshot.value
                    val resolvedTitle = title?.takeIf { it.isNotBlank() } ?: cur.title
                    val resolvedArtist = artist?.takeIf { it.isNotBlank() } ?: cur.artist
                    val resolvedDur = if (durationMs > 0L) durationMs else cur.durationMs
                    val lyricPayload = embeddedLyrics ?: pendingBydLyrics.also { pendingBydLyrics = null }
                    activeSourceType = SRC_BYD
                    activeSourceLabel = "比亚迪媒体中继"
                    updateFromMediaSession(
                        title = resolvedTitle,
                        artist = resolvedArtist,
                        album = cur.album,
                        packageName = BydMediaChannel.PKG,
                        appLabel = "比亚迪媒体中继",
                        isPlaying = cur.isPlaying,
                        positionMs = cur.positionMs,
                        durationMs = resolvedDur,
                        playbackSpeed = cur.playbackSpeed,
                        positionUpdateElapsedMs = cur.positionUpdateElapsedMs,
                        directLyric = lyricPayload,
                        sourceType = SRC_BYD,
                        channelLabel = "比亚迪媒体中继"
                    )
                    publishChannelStatus()
                }

                override fun onPlaybackState(
                    state: Int,
                    positionMs: Long,
                    updatedAtMs: Long,
                    speed: Float,
                    embeddedLyrics: String?
                ) {
                    if (_snapshot.value.isDemoMode) return
                    val cur = _snapshot.value
                    val wasPlaying = cur.isPlaying
                    val isPlaying = isPlayingState(state)
                    if (!embeddedLyrics.isNullOrBlank() && cur.title.isBlank()) {
                        pendingBydLyrics = embeddedLyrics
                    }
                    activeSourceType = SRC_BYD
                    activeSourceLabel = "比亚迪媒体中继"
                    updateFromMediaSession(
                        title = cur.title,
                        artist = cur.artist,
                        album = cur.album,
                        packageName = BydMediaChannel.PKG,
                        appLabel = "比亚迪媒体中继",
                        isPlaying = isPlaying,
                        positionMs = positionMs,
                        durationMs = cur.durationMs,
                        playbackSpeed = if (speed > 0.1f) speed else 1f,
                        positionUpdateElapsedMs = updatedAtMs,
                        directLyric = embeddedLyrics,
                        sourceType = SRC_BYD,
                        channelLabel = "比亚迪媒体中继"
                    )
                    if (isPlaying && !wasPlaying && needsLyrics()) {
                        bydChannel?.requestHardRefresh()
                    }
                    publishChannelStatus()
                }
            })
        }

        if (sessionChannel == null) {
            sessionChannel = MediaSessionChannel(ctx, PREFERRED_CAR_MUSIC_PACKAGES, object : MediaSessionChannel.Callback {
                override fun onSessionUpdate(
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
                ) {
                    if (_snapshot.value.isDemoMode) return
                    val cur = _snapshot.value
                    // Priority 1: BYD relay wins when connected; only donate embedded lyrics if missing
                    if (bydChannel?.isConnected() == true && cur.sourceType == SRC_BYD && cur.title.isNotBlank()) {
                        if (!embeddedLyrics.isNullOrBlank() && needsLyrics()) {
                            updateDirectLyric(
                                lyricLine = embeddedLyrics,
                                packageName = sourcePkg,
                                appLabel = appLabel,
                                channelName = "MediaSession内嵌"
                            )
                        }
                        publishChannelStatus()
                        return
                    }
                    activeSourceType = SRC_SESSION
                    activeSourceLabel = "MediaSession ($appLabel)"
                    updateFromMediaSession(
                        title = title,
                        artist = artist,
                        album = album,
                        packageName = sourcePkg,
                        appLabel = appLabel,
                        isPlaying = isPlayingState(state),
                        positionMs = positionMs,
                        durationMs = durationMs,
                        playbackSpeed = speed,
                        positionUpdateElapsedMs = updatedAtMs,
                        directLyric = embeddedLyrics,
                        sourceType = SRC_SESSION,
                        channelLabel = "MediaSession ($appLabel)"
                    )
                    publishChannelStatus()
                }

                override fun onSessionCleared() {
                    if (!_snapshot.value.isDemoMode && _snapshot.value.sourceType == SRC_SESSION) {
                        clearActiveTrackState()
                        browserChannel?.emitBestController()
                    }
                    publishChannelStatus()
                }

                override fun onStatusChanged() {
                    publishChannelStatus()
                }
            })
        }

        if (browserChannel == null) {
            browserChannel = MediaBrowserChannel(ctx, PREFERRED_CAR_MUSIC_PACKAGES, object : MediaBrowserChannel.Callback {
                override fun onBrowserSessionUpdate(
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
                ) {
                    if (_snapshot.value.isDemoMode) return
                    val cur = _snapshot.value
                    val hasHigherPriority = cur.title.isNotBlank() &&
                        (cur.sourceType == SRC_BYD || cur.sourceType == SRC_SESSION)
                    if (hasHigherPriority) {
                        if (!embeddedLyrics.isNullOrBlank() && needsLyrics()) {
                            updateDirectLyric(
                                lyricLine = embeddedLyrics,
                                packageName = sourcePkg,
                                appLabel = appLabel,
                                channelName = "MediaBrowser内嵌"
                            )
                        }
                        return
                    }
                    activeSourceType = SRC_BROWSER
                    activeSourceLabel = "MediaBrowser ($appLabel)"
                    updateFromMediaSession(
                        title = title,
                        artist = artist,
                        album = album,
                        packageName = sourcePkg,
                        appLabel = "$appLabel(直连)",
                        isPlaying = isPlayingState(state),
                        positionMs = positionMs,
                        durationMs = durationMs,
                        playbackSpeed = speed,
                        positionUpdateElapsedMs = updatedAtMs,
                        directLyric = embeddedLyrics,
                        sourceType = SRC_BROWSER,
                        channelLabel = "MediaBrowser ($appLabel)"
                    )
                    publishChannelStatus()
                }

                override fun onBrowserSessionEvent(
                    sourcePkg: String,
                    appLabel: String,
                    eventName: String,
                    lyric: String?,
                    title: String,
                    artist: String
                ) {
                    addLog("MediaBrowser事件($appLabel): $eventName")
                    if (!lyric.isNullOrBlank()) {
                        updateDirectLyric(
                            lyricLine = lyric,
                            packageName = sourcePkg,
                            appLabel = "$appLabel(事件)",
                            channelName = "MediaBrowser事件",
                            optionalTitle = title,
                            optionalArtist = artist
                        )
                    }
                    publishChannelStatus()
                }

                override fun onStatusChanged() {
                    publishChannelStatus()
                }
            })
        }

        if (broadcastChannel == null) {
            broadcastChannel = MediaBroadcastChannel(ctx, object : MediaBroadcastChannel.Callback {
                override fun onBroadcastUpdate(
                    title: String?,
                    artist: String?,
                    lyric: String?,
                    durationMs: Long?,
                    playing: Boolean?,
                    positionMs: Long?,
                    updatedAtMs: Long,
                    action: String
                ) {
                    if (_snapshot.value.isDemoMode) return
                    val cur = _snapshot.value
                    if (cur.title.isNotBlank() &&
                        cur.sourceType != SRC_NONE &&
                        cur.sourceType != SRC_BROADCAST
                    ) {
                        return
                    }
                    activeSourceType = SRC_BROADCAST
                    activeSourceLabel = "系统音乐广播"
                    updateFromBroadcast(
                        title = title,
                        artist = artist,
                        lyric = lyric,
                        isPlaying = playing,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        updatedAtMs = updatedAtMs,
                        action = action
                    )
                    publishChannelStatus()
                }

                override fun onStatusChanged() {
                    publishChannelStatus()
                }
            })
        }
    }

    fun startChannels(context: Context) {
        init(context)
        if (!channelsStarted) {
            channelsStarted = true
            bydChannel?.start()
            sessionChannel?.start()
            browserChannel?.start()
            broadcastChannel?.start()
            addLog("已启动四通道监听：比亚迪中继 / MediaSession / MediaBrowser / 音乐广播")
        }
        publishChannelStatus()
    }

    fun stopChannels() {
        channelsStarted = false
        bydChannel?.stop()
        sessionChannel?.stop()
        browserChannel?.stop()
        broadcastChannel?.stop()
        publishChannelStatus()
    }

    fun rescanChannels(context: Context) {
        init(context)
        channelsStarted = true
        bydChannel?.rescan()
        sessionChannel?.refreshSessions(forceRebind = true)
        browserChannel?.rescan()
        broadcastChannel?.start()
        addLog("已手动触发四通道重新扫描与连接")
        publishChannelStatus()
    }

    fun tickWatchdog(context: Context) {
        init(context)
        if (!channelsStarted) {
            startChannels(context)
            return
        }
        if (_snapshot.value.isDemoMode) return
        bydChannel?.retryIfNeeded()
        sessionChannel?.refreshSessions(forceRebind = false)
        if (_snapshot.value.sourceType == SRC_NONE || !_snapshot.value.isPlaying) {
            browserChannel?.retryDisconnected()
        }
        if (needsLyrics() && !isFetchingLyrics && _snapshot.value.title.isNotBlank()) {
            triggerLyricLookup(_snapshot.value)
        }
        publishChannelStatus()
    }

    fun onNotificationListenerChanged(context: Context, connected: Boolean) {
        init(context)
        _listenerConnected.value = connected
        addLog(if (connected) "通知监听服务已连接，已接管全车 MediaSession" else "通知监听服务已断开")
        if (connected) {
            sessionChannel?.refreshSessions(forceRebind = true)
        }
        publishChannelStatus()
    }

    fun onLocalLibraryUpdated(context: Context) {
        init(context)
        publishChannelStatus()
        val snap = _snapshot.value
        if (!snap.isDemoMode && snap.title.isNotBlank() && needsLyrics()) {
            triggerLyricLookup(snap)
        }
    }

    fun setDemoMode(enabled: Boolean) {
        if (enabled) {
            demoStartElapsedMs = SystemClock.elapsedRealtime()
            _snapshot.value = MediaSnapshot(
                title = "迪韵演示曲",
                artist = "比亚迪 DiLink v2.0",
                packageName = "demo",
                appLabel = "模拟预览",
                isPlaying = true,
                positionMs = 0L,
                durationMs = demoDurationMs,
                positionUpdateElapsedMs = demoStartElapsedMs,
                playbackSpeed = 1f,
                sourceChannel = "模拟预览模式",
                sourceType = SRC_DEMO,
                isDemoMode = true
            )
            addLog("已开启模拟歌词预览模式")
            refreshDisplayState()
        } else if (_snapshot.value.isDemoMode) {
            clearActiveTrackState()
            addLog("已关闭模拟歌词预览模式")
            sessionChannel?.emitBestController()
            browserChannel?.emitBestController()
            refreshDisplayState()
        }
        publishChannelStatus()
    }

    fun updateFromMediaSession(
        title: String,
        artist: String,
        album: String,
        packageName: String,
        appLabel: String,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        playbackSpeed: Float,
        positionUpdateElapsedMs: Long = SystemClock.elapsedRealtime(),
        directLyric: String? = null,
        sourceType: Int = SRC_SESSION,
        channelLabel: String = "车机 MediaSession"
    ) {
        val current = _snapshot.value
        val now = SystemClock.elapsedRealtime()

        val resolvedTitle = title.ifBlank { if (current.packageName == packageName) current.title else "" }
        val resolvedArtist = artist.ifBlank { if (current.packageName == packageName) current.artist else "" }

        // Detect Bluetooth AVRCP live-lyrics mode where phone player pushes each lyric line into TITLE
        val btLive = if (directLyric.isNullOrBlank()) {
            btLyricDetector.inspect(
                packageName = packageName,
                title = resolvedTitle,
                artist = resolvedArtist,
                album = album,
                positionMs = positionMs,
                durationMs = durationMs,
                nowElapsedMs = now
            )
        } else {
            null
        }

        val isSameActiveTrack = resolvedTitle.isNotBlank() &&
            "${resolvedTitle.trim()}|${resolvedArtist.trim()}" == currentTrackKey
        val safeUpdateElapsed = when {
            positionUpdateElapsedMs > 0L && positionUpdateElapsedMs <= now + 5_000L -> positionUpdateElapsedMs
            isSameActiveTrack && isPlaying && current.isPlaying &&
                positionMs == current.positionMs && current.positionUpdateElapsedMs > 0L -> current.positionUpdateElapsedMs
            else -> now
        }

        if (btLive != null) {
            val isNewBtSong = btLive.trackIdentityKey != currentTrackKey
            if (isNewBtSong) {
                resetTrackLyrics(btLive.trackIdentityKey)
                addLog("蓝牙实时歌词模式: ${btLive.songHeaderText.ifBlank { resolvedArtist }}（已隐藏冗余第二行防抖动）")
            }
            val liveTs = if (!isNewBtSong && btLive.liveLyricLine == current.directLyricLine && current.directLyricTimestampMs > 0L) {
                current.directLyricTimestampMs
            } else {
                now
            }
            val next = MediaSnapshot(
                title = btLive.songHeaderText,
                artist = "",
                album = album,
                packageName = packageName,
                appLabel = appLabel.ifBlank { packageName },
                isPlaying = isPlaying,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                positionUpdateElapsedMs = safeUpdateElapsed,
                playbackSpeed = if (playbackSpeed > 0f) playbackSpeed else 1f,
                directLyricLine = btLive.liveLyricLine,
                directLyricTimestampMs = liveTs,
                embeddedLrcLineCount = 0,
                embeddedPlainLineCount = 0,
                sourceChannel = "蓝牙实时歌词",
                sourceType = sourceType,
                isBluetoothLiveLyric = true,
                isDemoMode = false
            )
            applySnapshot(next, isTrackChanged = false)
            return
        }

        val newTrackKey = "${resolvedTitle.trim()}|${resolvedArtist.trim()}"
        val isSameTrack = newTrackKey == currentTrackKey && resolvedTitle.isNotBlank()

        if (!isSameTrack && resolvedTitle.isNotBlank()) {
            resetTrackLyrics(newTrackKey)
            bydChannel?.resetTrackRefresh()
        }

        var singleLiveLine = ""
        var liveLineTs = 0L
        var channel = channelLabel

        if (!directLyric.isNullOrBlank()) {
            when (val kind = classifyDirectLyric(directLyric)) {
                is DirectLyricKind.Ignored -> { /* Ignore empty JSON "[]" / noise placeholders */ }
                is DirectLyricKind.TimedLrc -> {
                    ingestDirectTimedLrc(
                        rawLrc = directLyric,
                        parsed = kind.parsed,
                        title = resolvedTitle,
                        artist = resolvedArtist,
                        durationMs = durationMs,
                        sourceLabel = "$channelLabel 直通LRC (${kind.parsed.lines.size}行)"
                    )
                    channel = "$channelLabel 直通LRC"
                }
                is DirectLyricKind.MultiLinePlain -> {
                    if (plainFallbackLines != kind.lines) {
                        plainFallbackLines = kind.lines
                        addLog("检测到播放器附带无时间戳全文歌词(${kind.lines.size}行)，自动匹配时间轴")
                    }
                }
                is DirectLyricKind.SingleLiveLine -> {
                    singleLiveLine = kind.line
                    liveLineTs = if (isSameTrack && kind.line == current.directLyricLine && current.directLyricTimestampMs > 0L) {
                        current.directLyricTimestampMs
                    } else {
                        now
                    }
                    channel = "$channelLabel 逐句歌词"
                }
            }
        } else if (isSameTrack && now - current.directLyricTimestampMs < 15_000L && current.directLyricLine.isNotBlank()) {
            singleLiveLine = current.directLyricLine
            liveLineTs = current.directLyricTimestampMs
            channel = current.sourceChannel
        } else if (!directParsedLyrics.isEmpty) {
            channel = "$channelLabel 直通LRC"
        }

        val next = MediaSnapshot(
            title = resolvedTitle,
            artist = resolvedArtist,
            album = album,
            packageName = packageName,
            appLabel = appLabel.ifBlank { packageName },
            isPlaying = isPlaying,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            positionUpdateElapsedMs = safeUpdateElapsed,
            playbackSpeed = if (playbackSpeed > 0f) playbackSpeed else 1f,
            directLyricLine = singleLiveLine,
            directLyricTimestampMs = liveLineTs,
            embeddedLrcLineCount = directParsedLyrics.lines.size,
            embeddedPlainLineCount = plainFallbackLines.size,
            sourceChannel = channel,
            sourceType = sourceType,
            isBluetoothLiveLyric = false,
            isDemoMode = false
        )

        applySnapshot(next, isTrackChanged = !isSameTrack && resolvedTitle.isNotBlank())
    }

    fun updateDirectLyric(
        lyricLine: String,
        packageName: String,
        appLabel: String,
        channelName: String,
        optionalTitle: String = "",
        optionalArtist: String = ""
    ) {
        val cleanRaw = lyricLine.trim()
        if (LrcParser.isEmptyOrNoisePlaceholder(cleanRaw)) return
        val current = _snapshot.value
        if (current.isDemoMode) return

        val resolvedTitle = optionalTitle.ifBlank { current.title }
        val resolvedArtist = optionalArtist.ifBlank { current.artist }
        val newTrackKey = "${resolvedTitle.trim()}|${resolvedArtist.trim()}"
        val trackChanged = newTrackKey != currentTrackKey && resolvedTitle.isNotBlank()
        if (trackChanged) {
            resetTrackLyrics(newTrackKey)
        }

        val now = SystemClock.elapsedRealtime()
        var singleLiveLine = current.directLyricLine
        var liveTs = current.directLyricTimestampMs
        var resolvedChannel = channelName

        when (val kind = classifyDirectLyric(cleanRaw)) {
            is DirectLyricKind.Ignored -> return
            is DirectLyricKind.TimedLrc -> {
                ingestDirectTimedLrc(
                    rawLrc = cleanRaw,
                    parsed = kind.parsed,
                    title = resolvedTitle,
                    artist = resolvedArtist,
                    durationMs = current.durationMs,
                    sourceLabel = "$channelName (${kind.parsed.lines.size}行)"
                )
                singleLiveLine = ""
                liveTs = 0L
                resolvedChannel = "$channelName LRC"
            }
            is DirectLyricKind.MultiLinePlain -> {
                plainFallbackLines = kind.lines
                singleLiveLine = ""
                liveTs = 0L
            }
            is DirectLyricKind.SingleLiveLine -> {
                singleLiveLine = kind.line
                liveTs = if (!trackChanged && kind.line == current.directLyricLine && current.directLyricTimestampMs > 0L) {
                    current.directLyricTimestampMs
                } else {
                    now
                }
            }
        }

        val next = current.copy(
            title = resolvedTitle,
            artist = resolvedArtist,
            packageName = packageName.ifBlank { current.packageName },
            appLabel = appLabel.ifBlank { current.appLabel.ifBlank { packageName } },
            isPlaying = true,
            directLyricLine = singleLiveLine,
            directLyricTimestampMs = liveTs,
            embeddedLrcLineCount = directParsedLyrics.lines.size,
            embeddedPlainLineCount = plainFallbackLines.size,
            sourceChannel = resolvedChannel
        )
        applySnapshot(next, isTrackChanged = trackChanged)
    }

    private fun updateFromBroadcast(
        title: String?,
        artist: String?,
        lyric: String?,
        isPlaying: Boolean?,
        positionMs: Long?,
        durationMs: Long?,
        updatedAtMs: Long,
        action: String
    ) {
        val current = _snapshot.value
        val nextTitle = title?.takeIf { it.isNotBlank() } ?: current.title
        val nextArtist = artist?.takeIf { it.isNotBlank() } ?: current.artist

        // Detect players like Kugou pushing live lyrics into TITLE and "歌手-歌名" into ARTIST via metachanged
        val broadcastLive = if (lyric.isNullOrBlank() && nextTitle.isNotBlank() && nextArtist.isNotBlank()) {
            btLyricDetector.inspect(
                packageName = "broadcast:$action",
                title = nextTitle,
                artist = nextArtist,
                album = "",
                positionMs = positionMs ?: current.positionMs,
                durationMs = durationMs ?: current.durationMs,
                nowElapsedMs = updatedAtMs,
                forceInspect = true
            )
        } else {
            null
        }

        if (broadcastLive != null) {
            val isNewSong = broadcastLive.trackIdentityKey != currentTrackKey
            if (isNewSong) {
                resetTrackLyrics(broadcastLive.trackIdentityKey)
                addLog("广播实时歌词模式: ${broadcastLive.songHeaderText}（已移至歌名行，隐藏冗余第二行）")
            }
            val liveTs = if (!isNewSong && broadcastLive.liveLyricLine == current.directLyricLine && current.directLyricTimestampMs > 0L) {
                current.directLyricTimestampMs
            } else {
                updatedAtMs
            }
            val next = current.copy(
                title = broadcastLive.songHeaderText,
                artist = "",
                isPlaying = isPlaying ?: true,
                positionMs = positionMs ?: current.positionMs,
                durationMs = durationMs ?: current.durationMs,
                positionUpdateElapsedMs = if (positionMs != null) updatedAtMs else current.positionUpdateElapsedMs,
                directLyricLine = broadcastLive.liveLyricLine,
                directLyricTimestampMs = liveTs,
                embeddedLrcLineCount = 0,
                embeddedPlainLineCount = 0,
                sourceChannel = "广播实时歌词",
                sourceType = SRC_BROADCAST,
                isBluetoothLiveLyric = true,
                isDemoMode = false
            )
            applySnapshot(next, isTrackChanged = false)
            return
        }

        val newTrackKey = "${nextTitle.trim()}|${nextArtist.trim()}"
        val trackChanged = newTrackKey != currentTrackKey && nextTitle.isNotBlank()
        if (trackChanged) {
            resetTrackLyrics(newTrackKey)
        }

        var singleLiveLine = if (!trackChanged) current.directLyricLine else ""
        var liveTs = if (!trackChanged) current.directLyricTimestampMs else 0L

        if (!lyric.isNullOrBlank()) {
            when (val kind = classifyDirectLyric(lyric)) {
                is DirectLyricKind.Ignored -> { /* Ignore empty JSON "[]" / noise placeholders */ }
                is DirectLyricKind.TimedLrc -> {
                    ingestDirectTimedLrc(
                        rawLrc = lyric,
                        parsed = kind.parsed,
                        title = nextTitle,
                        artist = nextArtist,
                        durationMs = durationMs ?: current.durationMs,
                        sourceLabel = "广播直通LRC (${kind.parsed.lines.size}行)"
                    )
                    singleLiveLine = ""
                    liveTs = 0L
                }
                is DirectLyricKind.MultiLinePlain -> {
                    plainFallbackLines = kind.lines
                    singleLiveLine = ""
                    liveTs = 0L
                }
                is DirectLyricKind.SingleLiveLine -> {
                    singleLiveLine = kind.line
                    liveTs = if (!trackChanged && kind.line == current.directLyricLine && current.directLyricTimestampMs > 0L) {
                        current.directLyricTimestampMs
                    } else {
                        updatedAtMs
                    }
                }
            }
        }

        val next = current.copy(
            title = nextTitle,
            artist = nextArtist,
            isPlaying = isPlaying ?: current.isPlaying,
            positionMs = positionMs ?: current.positionMs,
            durationMs = durationMs ?: current.durationMs,
            positionUpdateElapsedMs = if (positionMs != null) updatedAtMs else current.positionUpdateElapsedMs,
            directLyricLine = singleLiveLine,
            directLyricTimestampMs = liveTs,
            embeddedLrcLineCount = directParsedLyrics.lines.size,
            embeddedPlainLineCount = plainFallbackLines.size,
            sourceChannel = if (!directParsedLyrics.isEmpty) "广播直通LRC" else "系统音乐广播",
            sourceType = SRC_BROADCAST
        )
        addLog("收到音乐广播: ${action.substringAfterLast('.')} | $nextTitle")
        applySnapshot(next, isTrackChanged = trackChanged)
    }

    private fun clearActiveTrackState() {
        currentTrackKey = ""
        activeSourceType = SRC_NONE
        activeSourceLabel = "待连接"
        directParsedLyrics = ParsedLyrics(emptyList())
        lastDirectLrcHash = 0
        matchedParsedLyrics = ParsedLyrics(emptyList())
        plainFallbackLines = emptyList()
        candidates = emptyList()
        candidateIndex = 0
        fetchJob?.cancel()
        isFetchingLyrics = false
        _snapshot.value = MediaSnapshot()
        refreshDisplayState()
    }

    private fun needsLyrics(): Boolean {
        val snap = _snapshot.value
        return !snap.isBluetoothLiveLyric &&
            snap.title.isNotBlank() &&
            directParsedLyrics.isEmpty &&
            matchedParsedLyrics.isEmpty
    }

    private fun isPlayingState(state: Int): Boolean =
        state == PlaybackState.STATE_PLAYING ||
            state == PlaybackState.STATE_BUFFERING ||
            state == PlaybackState.STATE_FAST_FORWARDING ||
            state == PlaybackState.STATE_REWINDING

    private sealed class DirectLyricKind {
        data object Ignored : DirectLyricKind()
        data class TimedLrc(val parsed: ParsedLyrics) : DirectLyricKind()
        data class MultiLinePlain(val lines: List<String>) : DirectLyricKind()
        data class SingleLiveLine(val line: String) : DirectLyricKind()
    }

    private fun classifyDirectLyric(raw: String): DirectLyricKind {
        val trimmed = raw.trim()
        if (LrcParser.isEmptyOrNoisePlaceholder(trimmed)) {
            return DirectLyricKind.Ignored
        }
        if (LrcParser.isTimedLrc(trimmed)) {
            val parsed = LrcParser.parse(trimmed, "播放器直通LRC")
            if (parsed.lines.isNotEmpty()) {
                return DirectLyricKind.TimedLrc(parsed)
            }
        }
        val normalized = trimmed
            .replace("\\r\\n", "\n")
            .replace("\\n", "\n")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val nonEmptyLines = normalized.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("[") && !LrcParser.isEmptyOrNoisePlaceholder(it) }
            .toList()
        if (nonEmptyLines.isEmpty()) {
            return DirectLyricKind.Ignored
        }
        if (nonEmptyLines.size >= 3 || (nonEmptyLines.size >= 2 && normalized.length > 60)) {
            return DirectLyricKind.MultiLinePlain(nonEmptyLines)
        }
        return DirectLyricKind.SingleLiveLine(nonEmptyLines.first())
    }

    private fun ingestDirectTimedLrc(
        rawLrc: String,
        parsed: ParsedLyrics,
        title: String,
        artist: String,
        durationMs: Long,
        sourceLabel: String
    ) {
        if (!LrcParser.isQualityAcceptable(parsed.lines, title, durationMs, checkDuration = false)) {
            addLog("已拦截乱码或异常内嵌歌词: $title")
            return
        }
        val hash = rawLrc.hashCode()
        if (hash == lastDirectLrcHash && !directParsedLyrics.isEmpty) return
        lastDirectLrcHash = hash
        val tagged = parsed.copy(sourceName = sourceLabel)
        directParsedLyrics = tagged
        cachedEmbeddedLrc = tagged
        val cfg = LyricsPrefs.config.value
        val shouldKeepOnlineLookup = (cfg.preferredLyricSource != LyricsConfig.SOURCE_AUTO &&
            cfg.preferredLyricSource != LyricsConfig.SOURCE_EMBEDDED) ||
            (cfg.preferredLyricSource == LyricsConfig.SOURCE_AUTO && cfg.karaokeEnabled && !parsed.hasWordTimings)
        if (!shouldKeepOnlineLookup) {
            fetchJob?.cancel()
            isFetchingLyrics = false
        }
        if (title.isNotBlank()) {
            fetcher?.savePreferredToCache(title, artist, rawLrc)
        }
        addLog("已解析直通完整 LRC：共 ${parsed.lines.size} 行")
    }

    private fun resetTrackLyrics(newTrackKey: String) {
        currentTrackKey = newTrackKey
        candidates = emptyList()
        candidateIndex = 0
        directParsedLyrics = ParsedLyrics(emptyList())
        cachedEmbeddedLrc = ParsedLyrics(emptyList())
        lastDirectLrcHash = 0
        matchedParsedLyrics = ParsedLyrics(emptyList())
        plainFallbackLines = emptyList()
        fetchJob?.cancel()
        isFetchingLyrics = false
    }

    private fun applySnapshot(next: MediaSnapshot, isTrackChanged: Boolean) {
        _snapshot.value = next
        if (isTrackChanged) {
            addLog("切歌检测: ${next.title} - ${next.artist} [${next.appLabel}]")
            val cfg = LyricsPrefs.config.value
            val preferExternal = cfg.preferredLyricSource != LyricsConfig.SOURCE_AUTO &&
                cfg.preferredLyricSource != LyricsConfig.SOURCE_EMBEDDED
            val needWordTimedInAuto = cfg.preferredLyricSource == LyricsConfig.SOURCE_AUTO &&
                cfg.karaokeEnabled && !directParsedLyrics.hasWordTimings
            if (directParsedLyrics.isEmpty || preferExternal || needWordTimedInAuto) {
                triggerLyricLookup(next)
            }
        }
        refreshDisplayState()
    }

    fun retryLyricLookup(forceRefresh: Boolean = true) {
        val snap = _snapshot.value
        if (snap.isDemoMode || snap.title.isBlank()) return
        triggerLyricLookup(snap, forceRefresh = forceRefresh)
    }

    fun getAvailableSourceOptions(): List<LyricSourceOption> {
        val options = mutableListOf<LyricSourceOption>()
        val usingEmbedded = !directParsedLyrics.isEmpty
        if (!cachedEmbeddedLrc.isEmpty) {
            options.add(
                LyricSourceOption(
                    id = "embedded",
                    label = cachedEmbeddedLrc.sourceName.ifBlank { "车机内嵌LRC" },
                    active = usingEmbedded
                )
            )
        }
        candidates.forEachIndexed { idx, c ->
            val titlePart = if (c.matchedTitle.isNotBlank()) " - ${c.matchedTitle}" else ""
            options.add(
                LyricSourceOption(
                    id = "candidate:$idx",
                    label = "${c.source}$titlePart",
                    active = !usingEmbedded && !matchedParsedLyrics.isEmpty && idx == candidateIndex
                )
            )
        }
        return options
    }

    fun selectEmbeddedLyrics() {
        if (cachedEmbeddedLrc.isEmpty) return
        directParsedLyrics = cachedEmbeddedLrc
        addLog("切换回内嵌歌词: ${cachedEmbeddedLrc.sourceName}")
        refreshDisplayState()
    }

    fun selectCandidate(index: Int) {
        if (index !in candidates.indices) return
        candidateIndex = index
        val chosen = candidates[index]
        matchedParsedLyrics = LrcParser.parse(chosen.rawLrc, chosen.source)
        directParsedLyrics = ParsedLyrics(emptyList())
        fetcher?.savePreferredToCache(_snapshot.value.title, _snapshot.value.artist, chosen.rawLrc)
        addLog("切换歌词源 (${index + 1}/${candidates.size}): ${chosen.source} - ${chosen.matchedTitle}")
        refreshDisplayState()
    }

    fun switchToNextCandidate() {
        if (candidates.size <= 1) return
        selectCandidate((candidateIndex + 1) % candidates.size)
    }

    fun applyPreferredSource(sourceMode: Int) {
        val snap = _snapshot.value
        val cfg = LyricsPrefs.config.value
        addLog("切换首选歌词源: ${LyricsConfig.sourceFullLabel(sourceMode)}")
        when (sourceMode) {
            LyricsConfig.SOURCE_EMBEDDED -> {
                if (!cachedEmbeddedLrc.isEmpty) {
                    directParsedLyrics = cachedEmbeddedLrc
                }
                refreshDisplayState()
            }
            LyricsConfig.SOURCE_AUTO -> {
                if (!cachedEmbeddedLrc.isEmpty) {
                    directParsedLyrics = cachedEmbeddedLrc
                }
                val needFetch = directParsedLyrics.isEmpty ||
                    (cfg.karaokeEnabled && !directParsedLyrics.hasWordTimings)
                if (!snap.isDemoMode && snap.title.isNotBlank() && needFetch) {
                    triggerLyricLookup(snap, LyricsConfig.SOURCE_AUTO, forceRefresh = false)
                } else {
                    refreshDisplayState()
                }
            }
            else -> {
                // User explicitly picked a specific local or online API source
                if (!snap.isDemoMode && snap.title.isNotBlank()) {
                    matchedParsedLyrics = ParsedLyrics(emptyList())
                    triggerLyricLookup(snap, sourceMode, forceRefresh = false)
                }
                refreshDisplayState()
            }
        }
    }

    private fun triggerLyricLookup(
        snap: MediaSnapshot,
        preferredSource: Int = LyricsPrefs.config.value.preferredLyricSource,
        forceRefresh: Boolean = false
    ) {
        fetchJob?.cancel()
        val currentFetcher = fetcher ?: return
        val cfg = LyricsPrefs.config.value
        val allowOnline = cfg.onlineLyricsEnabled
        val preferWordTimed = cfg.karaokeEnabled
        isFetchingLyrics = true
        fetchJob = scope.launch {
            try {
                // Support compact CJK "歌手-歌名" from broadcast live-lyric headers when querying specific APIs
                var queryTitle = snap.title
                var queryArtist = snap.artist
                if (queryArtist.isBlank() && queryTitle.contains('-') && !queryTitle.contains(" - ")) {
                    val idx = queryTitle.indexOf('-')
                    if (idx >= 2 && idx + 1 < queryTitle.length) {
                        queryArtist = queryTitle.substring(0, idx).trim()
                        queryTitle = queryTitle.substring(idx + 1).trim()
                    }
                }
                val found = currentFetcher.fetchCandidates(
                    rawTitle = queryTitle,
                    rawArtist = queryArtist,
                    durationMs = snap.durationMs,
                    allowOnline = allowOnline,
                    preferredSource = preferredSource,
                    preferWordTimed = preferWordTimed,
                    forceRefresh = forceRefresh,
                    onLog = { msg -> addLog(msg) }
                )
                isFetchingLyrics = false
                if (_snapshot.value.trackKey != snap.trackKey) return@launch
                candidates = found
                candidateIndex = 0
                matchedParsedLyrics = found.firstOrNull()?.let {
                    LrcParser.parse(it.rawLrc, it.source)
                } ?: ParsedLyrics(emptyList())
                refreshDisplayState()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                isFetchingLyrics = false
                addLog("歌词匹配异常: ${t.javaClass.simpleName}: ${t.message}")
                runCatching { refreshDisplayState() }
            }
        }
    }

    private fun publishChannelStatus() {
        val ctx = appContext
        val localCount = if (ctx != null) LocalLyricsLibrary.count(ctx) else 0
        val bc = browserChannel
        val sc = sessionChannel
        val byd = bydChannel
        val br = broadcastChannel

        _channelStatus.value = ChannelStatusSnapshot(
            bydStatus = byd?.status ?: "未启动",
            sessionStatus = sc?.status ?: "未启动",
            browserStatus = bc?.status ?: "未启动",
            broadcastStatus = br?.status ?: "未启动",
            activeSource = activeSourceType,
            activeSourceLabel = activeSourceLabel,
            browserConnectedCount = bc?.connectedCount ?: 0,
            browserConnectedNames = bc?.connectedNames.orEmpty(),
            browserDetailedReport = bc?.detailedReport ?: "尚未扫描车机零权限音乐通道",
            activeSessionSummary = sc?.activeSessionsSummary ?: "尚未检测到活跃媒体会话",
            localLrcCount = localCount
        )
    }

    fun refreshDisplayState() {
        val snap = _snapshot.value
        val cfg = LyricsPrefs.config.value
        val now = SystemClock.elapsedRealtime()
        val ch = _channelStatus.value

        if (snap.isDemoMode) {
            val elapsed = (now - demoStartElapsedMs) % demoDurationMs
            val win = demoLyrics.getDisplayWindow(elapsed, 0L, 0L, maxLines = LyricsConfig.MAX_LYRIC_LINES)
            val line1 = win.firstOrNull().orEmpty()
            val upcoming = if (win.size > 1) win.drop(1) else emptyList()
            val (kProg, kWordTimed) = demoLyrics.computeKaraokeProgress(elapsed, 0L)
            _displayState.value = LyricDisplayState(
                songHeader = "♪ ${snap.title} · ${snap.artist}",
                primaryLine = line1,
                secondaryLine = upcoming.firstOrNull().orEmpty(),
                upcomingLines = upcoming,
                karaokeProgress = kProg,
                isWordTimedKaraoke = kWordTimed,
                sourceLabel = "模拟预览",
                isPlaying = true,
                hasActiveTrack = true
            )
            return
        }

        if (snap.title.isBlank() && snap.directLyricLine.isBlank() && directParsedLyrics.isEmpty) {
            val browserReady = ch.browserConnectedCount > 0
            val bydReady = bydChannel?.isConnected() == true
            val standbyHint = when {
                bydReady -> "比亚迪媒体中继已连接 · 放歌即可同步"
                _listenerConnected.value -> "通知使用权已就绪 · 请播放车机音乐"
                browserReady -> "零权限直连已就绪(${ch.browserConnectedNames}) · 放歌即可同步"
                else -> "四通道后台监听中 · 播放音乐或点「开启模拟预览」"
            }
            _displayState.value = LyricDisplayState(
                songHeader = "",
                primaryLine = "等待车机音乐播放…",
                secondaryLine = standbyHint,
                upcomingLines = listOf(standbyHint),
                sourceLabel = when {
                    bydReady -> "比亚迪中继"
                    _listenerConnected.value -> "MediaSession"
                    browserReady -> "MediaBrowser"
                    else -> "四通道待机"
                },
                isPlaying = false,
                hasActiveTrack = false
            )
            return
        }

        val header = buildString {
            if (snap.title.isNotBlank()) {
                append("♪ ").append(snap.title)
                if (snap.artist.isNotBlank()) {
                    append(" · ").append(snap.artist)
                }
            }
        }

        val preferExplicitExternal = cfg.preferredLyricSource != LyricsConfig.SOURCE_AUTO &&
            cfg.preferredLyricSource != LyricsConfig.SOURCE_EMBEDDED
        val preferAutoWordTimed = cfg.preferredLyricSource == LyricsConfig.SOURCE_AUTO &&
            cfg.karaokeEnabled &&
            matchedParsedLyrics.hasWordTimings &&
            !directParsedLyrics.hasWordTimings

        // Honor explicit online/local selection OR word-timed KRC/YRC in Auto+KTV mode first
        if ((preferExplicitExternal || preferAutoWordTimed) && !matchedParsedLyrics.isEmpty) {
            val posMs = snap.currentPositionMs(now)
            val win = matchedParsedLyrics.getDisplayWindow(posMs, cfg.lyricOffsetMs, 0L, maxLines = LyricsConfig.MAX_LYRIC_LINES)
            val line1 = win.firstOrNull().orEmpty()
            val upcoming = if (win.size > 1) win.drop(1) else emptyList()
            val (kProg, kWordTimed) = matchedParsedLyrics.computeKaraokeProgress(posMs, cfg.lyricOffsetMs)
            _displayState.value = LyricDisplayState(
                songHeader = header,
                primaryLine = line1.ifBlank { snap.title },
                secondaryLine = upcoming.firstOrNull().orEmpty(),
                upcomingLines = upcoming,
                karaokeProgress = if (line1.isNotBlank()) kProg else -1f,
                isWordTimedKaraoke = kWordTimed,
                sourceLabel = matchedParsedLyrics.sourceName.ifBlank { LyricsConfig.sourceShortLabel(cfg.preferredLyricSource) },
                isPlaying = snap.isPlaying,
                hasActiveTrack = true,
                candidateCount = candidates.size,
                candidateIndex = candidateIndex
            )
            return
        }

        // Priority 1 (or offline backup when explicit online source hasn't matched): embedded timed LRC
        if (!directParsedLyrics.isEmpty) {
            val posMs = snap.currentPositionMs(now)
            val win = directParsedLyrics.getDisplayWindow(posMs, cfg.lyricOffsetMs, 0L, maxLines = LyricsConfig.MAX_LYRIC_LINES)
            val line1 = win.firstOrNull().orEmpty()
            val upcoming = if (win.size > 1) win.drop(1) else emptyList()
            val (kProg, kWordTimed) = directParsedLyrics.computeKaraokeProgress(posMs, cfg.lyricOffsetMs)
            val baseLabel = directParsedLyrics.sourceName.ifBlank { "车机内嵌LRC" }
            val label = if (preferExplicitExternal) "$baseLabel(备选)" else baseLabel
            _displayState.value = LyricDisplayState(
                songHeader = header,
                primaryLine = line1.ifBlank { snap.title },
                secondaryLine = upcoming.firstOrNull().orEmpty(),
                upcomingLines = upcoming,
                karaokeProgress = if (line1.isNotBlank()) kProg else -1f,
                isWordTimedKaraoke = kWordTimed,
                sourceLabel = label,
                isPlaying = snap.isPlaying,
                hasActiveTrack = true,
                candidateCount = candidates.size,
                candidateIndex = candidateIndex
            )
            return
        }

        // Priority 2: Live single-line direct lyric (Bluetooth AVRCP / Broadcast / StatusBar ticker)
        val hasFreshSingleDirectLyric = !LrcParser.isEmptyOrNoisePlaceholder(snap.directLyricLine) &&
            (snap.isBluetoothLiveLyric || (now - snap.directLyricTimestampMs) < 15_000L)

        if (hasFreshSingleDirectLyric) {
            val elapsedMs = (now - snap.directLyricTimestampMs).coerceAtLeast(0L)
            val estLineDurMs = maxOf(3_200L, snap.directLyricLine.length * 440L).coerceIn(2_800L, 8_000L)
            val liveKaraokeProgress = if (snap.isPlaying) {
                (elapsedMs.toFloat() / estLineDurMs.toFloat()).coerceIn(0f, 1f)
            } else {
                1f
            }
            _displayState.value = LyricDisplayState(
                songHeader = header,
                primaryLine = snap.directLyricLine,
                secondaryLine = "",
                upcomingLines = emptyList(),
                karaokeProgress = liveKaraokeProgress,
                isWordTimedKaraoke = false,
                sourceLabel = snap.sourceChannel,
                isPlaying = snap.isPlaying,
                hasActiveTrack = true,
                candidateCount = candidates.size,
                candidateIndex = candidateIndex
            )
            return
        }

        // Priority 3: Local cache / USB .lrc / online matched LRC
        if (!matchedParsedLyrics.isEmpty) {
            val posMs = snap.currentPositionMs(now)
            val win = matchedParsedLyrics.getDisplayWindow(posMs, cfg.lyricOffsetMs, 0L, maxLines = LyricsConfig.MAX_LYRIC_LINES)
            val line1 = win.firstOrNull().orEmpty()
            val upcoming = if (win.size > 1) win.drop(1) else emptyList()
            val (kProg, kWordTimed) = matchedParsedLyrics.computeKaraokeProgress(posMs, cfg.lyricOffsetMs)
            _displayState.value = LyricDisplayState(
                songHeader = header,
                primaryLine = line1.ifBlank { snap.title },
                secondaryLine = upcoming.firstOrNull().orEmpty(),
                upcomingLines = upcoming,
                karaokeProgress = if (line1.isNotBlank()) kProg else -1f,
                isWordTimedKaraoke = kWordTimed,
                sourceLabel = matchedParsedLyrics.sourceName.ifBlank { snap.sourceChannel },
                isPlaying = snap.isPlaying,
                hasActiveTrack = true,
                candidateCount = candidates.size,
                candidateIndex = candidateIndex
            )
            return
        }

        // Priority 4: Unsynced multi-line plain lyrics fallback
        if (!isFetchingLyrics && plainFallbackLines.isNotEmpty() && snap.durationMs > 5_000L) {
            val posMs = (snap.currentPositionMs(now) + cfg.lyricOffsetMs).coerceIn(0L, snap.durationMs)
            val ratio = posMs.toFloat() / snap.durationMs.toFloat()
            val idx = (ratio * plainFallbackLines.size).toInt().coerceIn(0, plainFallbackLines.lastIndex)
            val upcoming = (1 until LyricsConfig.MAX_LYRIC_LINES).mapNotNull { off ->
                plainFallbackLines.getOrNull(idx + off)
            }
            _displayState.value = LyricDisplayState(
                songHeader = header,
                primaryLine = plainFallbackLines[idx],
                secondaryLine = upcoming.firstOrNull().orEmpty(),
                upcomingLines = upcoming,
                sourceLabel = "纯文本进度估算",
                isPlaying = snap.isPlaying,
                hasActiveTrack = true,
                candidateCount = candidates.size,
                candidateIndex = candidateIndex
            )
            return
        }

        // Priority 5: Song title & artist fallback (suppress transient secondary-line flicker on Bluetooth)
        val isBtSource = snap.packageName.contains("bluetooth", ignoreCase = true)
        val fallbackSecond = when {
            isBtSource -> ""
            isFetchingLyrics -> "正在匹配同步歌词…"
            snap.artist.isNotBlank() -> snap.artist
            else -> ""
        }
        _displayState.value = LyricDisplayState(
            songHeader = if (isBtSource && snap.artist.isNotBlank()) "♪ ${snap.artist}" else snap.appLabel,
            primaryLine = snap.title.ifBlank { "正在播放音乐" },
            secondaryLine = fallbackSecond,
            upcomingLines = if (fallbackSecond.isNotBlank()) listOf(fallbackSecond) else emptyList(),
            sourceLabel = snap.sourceChannel,
            isPlaying = snap.isPlaying,
            hasActiveTrack = true,
            candidateCount = candidates.size,
            candidateIndex = candidateIndex
        )
    }

    fun addLog(message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val line = "[$time] $message"
        _diagnosticLogs.value = (listOf(line) + _diagnosticLogs.value).take(40)
    }
}
