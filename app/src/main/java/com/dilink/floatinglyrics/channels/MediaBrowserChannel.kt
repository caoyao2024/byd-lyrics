package com.dilink.floatinglyrics.channels

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.media.MediaBrowserService

/**
 * Channel 3: Zero-permission MediaBrowserService discovery & controller monitor.
 * Connects directly to exported car music services (Bluetooth AVRCP, BYD MediaCenter,
 * Kuwo/QQ/Kugou/NetEase car editions, etc.) without Notification Access or ADB.
 */
class MediaBrowserChannel(
    context: Context,
    private val preferredPackages: Set<String>,
    private val callback: Callback
) {
    interface Callback {
        fun onBrowserSessionUpdate(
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

        fun onBrowserSessionEvent(
            sourcePkg: String,
            appLabel: String,
            eventName: String,
            lyric: String?,
            title: String,
            artist: String
        )

        fun onStatusChanged()
    }

    private data class BrowserEntry(
        val component: ComponentName,
        val appLabel: String,
        var browser: MediaBrowser,
        var controller: MediaController? = null,
        var callback: MediaController.Callback? = null,
        var connected: Boolean = false,
        var retriedWithHints: Boolean = false,
        var retryCount: Int = 0,
        var lastRetryElapsedMs: Long = 0L,
        var statusText: String = "连接中",
        var rootId: String = "",
        var lastEventSummary: String = ""
    )

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val entries = LinkedHashMap<String, BrowserEntry>()
    private var discoveredStaticLines: List<String> = emptyList()
    private var discoveredCount = 0

    @Volatile
    private var started = false

    @Volatile
    var status: String = "未启动"
        private set

    @Volatile
    var connectedCount: Int = 0
        private set

    @Volatile
    var connectedNames: String = ""
        private set

    @Volatile
    var detailedReport: String = "尚未扫描车机零权限音乐通道"
        private set

    @Synchronized
    fun start() {
        if (started) return
        started = true
        mainHandler.post { discoverAndConnect() }
    }

    @Synchronized
    fun stop() {
        started = false
        mainHandler.post {
            disconnectAll()
            status = "已停止"
            callback.onStatusChanged()
        }
    }

    @Synchronized
    fun rescan() {
        started = true
        mainHandler.post {
            disconnectAll()
            discoverAndConnect()
        }
    }

    fun retryDisconnected() {
        if (!started) return
        mainHandler.post {
            if (entries.isEmpty()) {
                discoverAndConnect()
                return@post
            }
            val now = SystemClock.elapsedRealtime()
            for (entry in entries.values) {
                if (entry.connected || entry.browser.isConnected) continue
                if (entry.retryCount >= MAX_AUTO_RETRIES) continue
                val cooldownMs = RETRY_BASE_INTERVAL_MS * (entry.retryCount + 1)
                if (now - entry.lastRetryElapsedMs < cooldownMs) continue
                entry.retryCount++
                entry.lastRetryElapsedMs = now
                runCatching { entry.browser.connect() }
            }
        }
    }

    private fun isExcludedNonMusicPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        if (pkg in preferredPackages) return false
        if (lower.contains("bluetooth") || lower.contains("localmediaplayer")) return false
        return NON_MUSIC_KEYWORDS.any { lower.contains(it) }
    }

    private fun discoverAndConnect() {
        if (!started) return
        val pm = appContext.packageManager
        val intent = Intent(MediaBrowserService.SERVICE_INTERFACE)
        val resolved = runCatching {
            pm.queryIntentServices(intent, PackageManager.MATCH_ALL)
        }.getOrElse { emptyList() }

        val candidates = resolved
            .mapNotNull { it.serviceInfo }
            .filter { it.packageName != appContext.packageName }
            .sortedByDescending { scorePackage(it.packageName) }

        discoveredCount = candidates.size
        val staticNotes = mutableListOf<String>()

        for (info in candidates) {
            val comp = ComponentName(info.packageName, info.name)
            val label = MediaSessionChannel.resolveAppLabel(appContext, info.packageName)
            val allowedPerm = info.permission.isNullOrBlank() || info.permission == PERM_LUNA_BROWSE
            val shortName = "${info.packageName}/${info.name.substringAfterLast('.')}"
            if (!info.exported || !allowedPerm) {
                staticNotes.add("$label ($shortName) [受限: exported=${info.exported}, perm=${info.permission}]")
                continue
            }
            if (isExcludedNonMusicPackage(info.packageName)) {
                staticNotes.add("$label ($shortName) [已忽略非音乐服务]")
                continue
            }
            if (entries.size >= 8) continue
            if (entries.containsKey(comp.flattenToShortString())) continue
            connectComponent(comp, label, useAutomotiveHints = false)
        }

        // Also record Jetpack Media3 services for diagnostics visibility
        for (m3Action in listOf(
            "androidx.media3.session.MediaSessionService",
            "androidx.media3.session.MediaLibraryService"
        )) {
            val m3List = runCatching {
                pm.queryIntentServices(Intent(m3Action), PackageManager.MATCH_ALL)
            }.getOrElse { emptyList() }
            for (ri in m3List) {
                val si = ri.serviceInfo ?: continue
                if (si.packageName == appContext.packageName) continue
                val label = MediaSessionChannel.resolveAppLabel(appContext, si.packageName)
                staticNotes.add("$label (${si.packageName}/${si.name.substringAfterLast('.')}) [Media3]")
            }
        }

        discoveredStaticLines = staticNotes
        updateStatusAndReport()
    }

    private fun connectComponent(comp: ComponentName, label: String, useAutomotiveHints: Boolean) {
        val key = comp.flattenToShortString()
        lateinit var entry: BrowserEntry

        val connCallback = object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                if (!started) return
                entry.connected = true
                entry.statusText = "已直连"
                runCatching {
                    val root = runCatching { entry.browser.root }.getOrDefault("")
                    entry.rootId = root
                    if (root.isNotBlank()) {
                        runCatching {
                            entry.browser.subscribe(
                                root,
                                object : MediaBrowser.SubscriptionCallback() {
                                    override fun onChildrenLoaded(
                                        parentId: String,
                                        children: MutableList<MediaBrowser.MediaItem>
                                    ) {
                                        entry.lastEventSummary = "root='$parentId' 子项=${children.size}"
                                        updateStatusAndReport()
                                        emitBestController()
                                    }

                                    override fun onError(parentId: String) {
                                        entry.lastEventSummary = "subscribe($parentId) 失败"
                                        updateStatusAndReport()
                                    }
                                }
                            )
                        }
                    }
                    val token = entry.browser.sessionToken
                    attachController(entry, token)
                }.onFailure { e ->
                    entry.statusText = "会话异常: ${e.message}"
                }
                updateStatusAndReport()
                emitBestController()
            }

            override fun onConnectionSuspended() {
                detachController(entry)
                entry.connected = false
                entry.statusText = "连接挂起"
                updateStatusAndReport()
            }

            override fun onConnectionFailed() {
                entry.connected = false
                if (!entry.retriedWithHints && !useAutomotiveHints) {
                    entry.retriedWithHints = true
                    entry.statusText = "重试车机参数中"
                    connectComponent(comp, label, useAutomotiveHints = true)
                    return
                }
                entry.statusText = "拒绝连接/未运行"
                updateStatusAndReport()
            }
        }

        val hints = if (useAutomotiveHints) {
            Bundle().apply {
                putBoolean("android.service.media.extra.RECENT", true)
                putBoolean("android.service.media.extra.SUGGESTED", true)
                putInt("android.media.browse.CONTENT_STYLE_SUPPORTED", 1)
            }
        } else {
            null
        }

        runCatching {
            val browser = MediaBrowser(appContext, comp, connCallback, hints)
            val existing = entries[key]
            if (existing != null) {
                runCatching { if (existing.browser.isConnected) existing.browser.disconnect() }
                existing.browser = browser
                existing.retriedWithHints = existing.retriedWithHints || useAutomotiveHints
                entry = existing
            } else {
                entry = BrowserEntry(
                    component = comp,
                    appLabel = label,
                    browser = browser,
                    retriedWithHints = useAutomotiveHints
                )
                entries[key] = entry
            }
            browser.connect()
        }
    }

    private fun attachController(entry: BrowserEntry, token: MediaSession.Token) {
        detachController(entry)
        val mc = MediaController(appContext, token)
        val cb = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                runCatching {
                    updateStatusAndReport()
                    emitBestController()
                }
            }

            override fun onMetadataChanged(metadata: MediaMetadata?) {
                runCatching {
                    updateStatusAndReport()
                    emitBestController()
                }
            }

            override fun onExtrasChanged(extras: Bundle?) {
                runCatching {
                    updateStatusAndReport()
                    emitBestController()
                }
            }

            override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) {
                runCatching {
                    updateStatusAndReport()
                    emitBestController()
                }
            }

            override fun onSessionEvent(event: String, extras: Bundle?) {
                runCatching {
                    val keys = runCatching { extras?.keySet()?.take(8)?.joinToString(",") }.getOrNull() ?: "-"
                    entry.lastEventSummary = "event=$event keys=[$keys]"
                    val lyric = MediaSessionChannel.pickLyricFromBundle(extras)
                    val title = extractStringFromBundle(extras, TITLE_KEYS)
                    val artist = extractStringFromBundle(extras, ARTIST_KEYS)
                    callback.onBrowserSessionEvent(
                        sourcePkg = entry.component.packageName,
                        appLabel = entry.appLabel,
                        eventName = event,
                        lyric = lyric,
                        title = title,
                        artist = artist
                    )
                    updateStatusAndReport()
                }
            }
        }
        mc.registerCallback(cb, mainHandler)
        entry.controller = mc
        entry.callback = cb
    }

    private fun detachController(entry: BrowserEntry) {
        val cb = entry.callback
        if (cb != null) {
            runCatching { entry.controller?.unregisterCallback(cb) }
        }
        entry.controller = null
        entry.callback = null
    }

    private fun disconnectAll() {
        for (entry in entries.values) {
            detachController(entry)
            runCatching {
                if (entry.browser.isConnected) entry.browser.disconnect()
            }
        }
        entries.clear()
        connectedCount = 0
        connectedNames = ""
    }

    fun emitBestController() {
        runCatching {
            val active = entries.values
                .filter { it.connected && it.controller != null }
                .map { it to it.controller!! }
            if (active.isEmpty()) return@runCatching

            val (bestEntry, best) = active.maxByOrNull { (entry, controller) ->
                runCatching {
                    var score = scorePackage(entry.component.packageName)
                    when (controller.playbackState?.state) {
                        PlaybackState.STATE_PLAYING,
                        PlaybackState.STATE_FAST_FORWARDING,
                        PlaybackState.STATE_REWINDING -> score += 200
                        PlaybackState.STATE_BUFFERING -> score += 160
                        PlaybackState.STATE_PAUSED -> score += 40
                    }
                    if (extractTitle(controller.metadata, controller.extras, controller.playbackState?.extras, controller.queue).isNotBlank()) {
                        score += 20
                    }
                    score
                }.getOrDefault(0)
            } ?: return@runCatching

            val meta = runCatching { best.metadata }.getOrNull()
            val ps = runCatching { best.playbackState }.getOrNull()
            val bestExtras = runCatching { best.extras }.getOrNull()
            val psExtras = runCatching { ps?.extras }.getOrNull()
            val queue = runCatching { best.queue }.getOrNull()
            val pkg = bestEntry.component.packageName
            val title = extractTitle(meta, bestExtras, psExtras, queue)
            val artist = extractArtist(meta, bestExtras, psExtras, queue)
            val album = runCatching { meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty() }.getOrDefault("")
            val duration = runCatching {
                meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
            }.getOrDefault(0L)
            val lyrics = MediaSessionChannel.pickLyricFromMetadata(meta)
                ?: MediaSessionChannel.pickLyricFromBundle(psExtras)
                ?: MediaSessionChannel.pickLyricFromBundle(bestExtras)
            val state = ps?.state ?: PlaybackState.STATE_NONE
            val pos = ps?.position?.coerceAtLeast(0L) ?: 0L
            val updatedAt = ps?.lastPositionUpdateTime?.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
            val speed = ps?.playbackSpeed?.takeIf { it > 0f } ?: 1.0f

            if (title.isNotBlank() || !lyrics.isNullOrBlank()) {
                callback.onBrowserSessionUpdate(
                    sourcePkg = pkg,
                    appLabel = bestEntry.appLabel,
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

    private fun updateStatusAndReport() {
        runCatching {
            val connectedEntries = entries.values.filter { it.connected && it.controller != null }
            connectedCount = connectedEntries.size
            val names = connectedEntries.map { it.appLabel }.distinct()
            connectedNames = names.joinToString("、")

            status = when {
                connectedCount > 0 -> "已直连 $connectedCount/$discoveredCount 个音乐服务 ($connectedNames)"
                discoveredCount > 0 -> "发现 $discoveredCount 个音乐服务（均拒绝直连或未运行）"
                else -> "未发现支持 MediaBrowser 的音乐应用"
            }

            val lines = mutableListOf<String>()
            for (entry in entries.values) {
                val shortComp = "${entry.component.packageName}/${entry.component.className.substringAfterLast('.')}"
                val ctrl = entry.controller
                if (entry.connected && ctrl != null) {
                    val ps = runCatching { ctrl.playbackState }.getOrNull()
                    val meta = runCatching { ctrl.metadata }.getOrNull()
                    val extras = runCatching { ctrl.extras }.getOrNull()
                    val queue = runCatching { ctrl.queue }.getOrNull()
                    val stateLabel = MediaSessionChannel.playbackStateLabel(ps?.state)
                    val title = extractTitle(meta, extras, runCatching { ps?.extras }.getOrNull(), queue)
                    val posSec = (ps?.position ?: 0L) / 1000L
                    val metaCount = runCatching { meta?.keySet()?.size ?: 0 }.getOrDefault(0)
                    val extraKeys = runCatching { extras?.keySet()?.take(8)?.joinToString(",") }.getOrNull().orEmpty()
                    val extraCount = runCatching { extras?.keySet()?.size ?: 0 }.getOrDefault(0)
                    lines.add(
                        buildString {
                            append("${entry.appLabel} ($shortComp) [${entry.statusText} · $stateLabel]")
                            append("\n    歌名=${title.ifBlank { "(空)" }} | 进度=${posSec}s | meta=$metaCount | extras=$extraCount")
                            if (extraKeys.isNotBlank()) append(" [$extraKeys]")
                            if (entry.rootId.isNotBlank()) append(" | root=${entry.rootId}")
                            if (entry.lastEventSummary.isNotBlank()) append("\n    事件: ${entry.lastEventSummary}")
                        }
                    )
                } else {
                    lines.add("${entry.appLabel} ($shortComp) [${entry.statusText}]")
                }
            }
            lines.addAll(discoveredStaticLines)
            detailedReport = if (lines.isEmpty()) "未扫描到可公开直连的 MediaBrowserService" else lines.joinToString("\n")
            callback.onStatusChanged()
        }
    }

    private fun scorePackage(pkg: String): Int {
        var score = 0
        if (pkg in preferredPackages) score += 40
        if (pkg.contains("byd", ignoreCase = true)) score += 30
        if (pkg.contains("kuwo", ignoreCase = true) ||
            pkg.contains("kugou", ignoreCase = true) ||
            pkg.contains("qqmusic", ignoreCase = true) ||
            pkg.contains("netease", ignoreCase = true)
        ) score += 20
        return score
    }

    private fun extractTitle(
        meta: MediaMetadata?,
        sessionExtras: Bundle?,
        stateExtras: Bundle?,
        queue: List<MediaSession.QueueItem>?
    ): String {
        val fromMeta = MediaSessionChannel.extractTitle(meta)
        if (fromMeta.isNotBlank()) return fromMeta
        val fromExtras = extractStringFromBundle(sessionExtras, TITLE_KEYS)
            .ifBlank { extractStringFromBundle(stateExtras, TITLE_KEYS) }
        if (fromExtras.isNotBlank()) return fromExtras
        return queue?.firstOrNull()?.description?.title?.toString()?.trim().orEmpty()
    }

    private fun extractArtist(
        meta: MediaMetadata?,
        sessionExtras: Bundle?,
        stateExtras: Bundle?,
        queue: List<MediaSession.QueueItem>?
    ): String {
        val fromMeta = MediaSessionChannel.extractArtist(meta)
        if (fromMeta.isNotBlank()) return fromMeta
        val fromExtras = extractStringFromBundle(sessionExtras, ARTIST_KEYS)
            .ifBlank { extractStringFromBundle(stateExtras, ARTIST_KEYS) }
        if (fromExtras.isNotBlank()) return fromExtras
        return queue?.firstOrNull()?.description?.subtitle?.toString()?.trim().orEmpty()
    }

    private fun extractStringFromBundle(bundle: Bundle?, keys: List<String>): String {
        if (bundle == null) return ""
        for (k in keys) {
            val v = runCatching {
                bundle.getCharSequence(k)?.toString()?.trim() ?: bundle.getString(k)?.trim()
            }.getOrNull()
            if (!v.isNullOrBlank()) return v
        }
        return ""
    }

    companion object {
        private const val PERM_LUNA_BROWSE = "com.luna.player.permission.MEDIA_BROWSE"
        private const val MAX_AUTO_RETRIES = 2
        private const val RETRY_BASE_INTERVAL_MS = 45_000L
        private val NON_MUSIC_KEYWORDS = listOf(
            "video", "qqlive", "youku", "iqiyi", "bilibili", "douyin", "aweme", "kuaishou",
            "telegram", "tencent.mm", "whatsapp", "wechat", "welink", "huawei.works",
            "browser", "emmx", "chrome", "firefox", "taobao", "tmall", "etao", "jd.app",
            "cmbchina", "alipay", "gallery", "mediaviewer", "trim.app", "qtl"
        )
        private val TITLE_KEYS = listOf("title", "songName", "song_name", "track", "music_name", "musicName", "name")
        private val ARTIST_KEYS = listOf("artist", "singer", "singerName", "singer_name", "author", "artistName")
    }
}
