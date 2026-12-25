package com.carlyrics.app.lyrics;

import android.content.Context;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import java.util.List;

/**
 * Unified multi-channel media & lyrics orchestrator.
 *
 * Media source priority:
 *   0. Built-in Demo Mode (when user enables preview)
 *   1. BYD MediaController (optional, if car firmware permits)
 *   2. Standard MediaSessionManager (via NotificationListenerService)
 *   3. Exported MediaBrowserService (zero-permission car music discovery)
 *   4. Legacy music broadcasts
 *
 * Lyrics source priority:
 *   1. Channel-embedded lyrics
 *   2. Multi-song disk LRU cache
 *   3. Local & USB .lrc library
 *   4. Online LRC fallback (api.lrc.cx)
 */
public final class LyricsController {
    private static final String TAG = "LyricsController";
    private static final long LINE_LEAD_MS = 150L;
    private static final long BYD_EXTRAPOLATE_CAP_MS = 3000L;

    public static final int SRC_NONE = 0;
    public static final int SRC_BYD = 1;
    public static final int SRC_SESSION = 2;
    public static final int SRC_BROWSER = 3;
    public static final int SRC_BROADCAST = 4;
    public static final int SRC_DEMO = 5;

    private static final String DEMO_LRC =
            "[00:00.00]欢迎使用车机悬浮歌词\n" +
            "[00:03.20]拖动悬浮窗可自由调整位置（按百分比适配旋转屏）\n" +
            "[00:06.80]开启「锁定穿透」后不会遮挡底层地图操作\n" +
            "[00:10.40]可自定义宽度、字间距、行间距与双色配色\n" +
            "[00:14.00]支持单行、双行、三行与五行丝滑滚动\n" +
            "[00:17.60]无比亚迪签名亦可借助通知使用权或 MediaBrowser 运行\n" +
            "[00:21.20]支持本地 U 盘 .lrc 歌词扫描与在线歌词自动匹配\n" +
            "[00:24.80]打开 360 全景影像时将自动隐藏避让\n" +
            "[00:28.40]祝您一路平安，音乐相伴 ♪";

    public static final class Snapshot {
        public volatile boolean hasSession;
        public volatile int activeSource = SRC_NONE;
        public volatile String activeSourceLabel = "未检测到播放";
        public volatile String lyricsSourceLabel = "无";
        public volatile String title;
        public volatile String artist;
        public volatile String metaKey;
        public volatile long durationMs;
        public volatile int state;
        public volatile long positionMs;
        public volatile long updatedAtMs;
        public volatile float speed = 1.0f;
        public volatile List<LyricsLine> lines;
        public volatile String linesKey;
    }

    private final Context app;
    private final Snapshot snapshot = new Snapshot();
    private final BydMediaChannel bydChannel;
    private final MediaSessionChannel sessionChannel;
    private final MediaBrowserChannel browserChannel;
    private final MediaBroadcastChannel broadcastChannel;

    private volatile boolean started;
    private volatile boolean demoMode;
    private volatile long demoStartedAtMs;
    private volatile List<LyricsLine> demoLines;

    private volatile String pendingLyrics;
    private volatile long lastLocalTryMs;
    private volatile String lastLocalKey;
    private volatile int localTries;
    private volatile long lastOnlineTryMs;
    private volatile String lastOnlineKey;
    private volatile int onlineTries;

    public LyricsController(Context context) {
        this.app = context.getApplicationContext();
        this.demoLines = LyricsParser.parse(DEMO_LRC);

        this.bydChannel = new BydMediaChannel(app, new BydMediaChannel.Callback() {
            @Override
            public void onMetadata(String title, String artist, long durationMs, String embeddedLyrics) {
                if (demoMode) return;
                onChannelMetadata(SRC_BYD, "比亚迪媒体中心", title, artist, durationMs, embeddedLyrics);
            }

            @Override
            public void onPlaybackState(int state, long positionMs, long updatedAtMs, float speed, String embeddedLyrics) {
                if (demoMode) return;
                onChannelPlayback(SRC_BYD, "比亚迪媒体中心", state, positionMs, updatedAtMs, speed, embeddedLyrics);
            }
        });

        this.sessionChannel = new MediaSessionChannel(app, new MediaSessionChannel.Callback() {
            @Override
            public void onSessionUpdate(String sourcePkg, String title, String artist, long durationMs,
                                        int state, long positionMs, long updatedAtMs, float speed, String embeddedLyrics) {
                if (demoMode) return;
                if (bydChannel.isConnected() && snapshot.activeSource == SRC_BYD && snapshot.hasSession) {
                    // BYD primary channel active: only borrow embedded lyrics if BYD lacked them
                    if (embeddedLyrics != null && needsLyrics()) {
                        applyLyrics(embeddedLyrics, snapshot.metaKey, "MediaSession内嵌", true);
                    }
                    return;
                }
                String label = "MediaSession (" + shortPkg(sourcePkg) + ")";
                onChannelMetadata(SRC_SESSION, label, title, artist, durationMs, embeddedLyrics);
                onChannelPlayback(SRC_SESSION, label, state, positionMs, updatedAtMs, speed, embeddedLyrics);
            }

            @Override
            public void onSessionCleared() {
                if (!demoMode && snapshot.activeSource == SRC_SESSION) {
                    clearSession();
                }
            }
        });

        this.browserChannel = new MediaBrowserChannel(app, new MediaBrowserChannel.Callback() {
            @Override
            public void onBrowserSessionUpdate(String sourcePkg, String title, String artist, long durationMs,
                                               int state, long positionMs, long updatedAtMs, float speed, String embeddedLyrics) {
                if (demoMode) return;
                if (snapshot.hasSession && (snapshot.activeSource == SRC_BYD || snapshot.activeSource == SRC_SESSION)) {
                    if (embeddedLyrics != null && needsLyrics()) {
                        applyLyrics(embeddedLyrics, snapshot.metaKey, "MediaBrowser内嵌", true);
                    }
                    return;
                }
                String label = "MediaBrowser (" + shortPkg(sourcePkg) + ")";
                onChannelMetadata(SRC_BROWSER, label, title, artist, durationMs, embeddedLyrics);
                onChannelPlayback(SRC_BROWSER, label, state, positionMs, updatedAtMs, speed, embeddedLyrics);
            }
        });

        this.broadcastChannel = new MediaBroadcastChannel(app, new MediaBroadcastChannel.Callback() {
            @Override
            public void onBroadcastUpdate(String title, String artist, long durationMs, boolean playing, long posMs, long updatedAt) {
                if (demoMode) return;
                if (snapshot.hasSession && snapshot.activeSource != SRC_NONE && snapshot.activeSource != SRC_BROADCAST) {
                    return;
                }
                onChannelMetadata(SRC_BROADCAST, "系统音乐广播", title, artist, durationMs, null);
                long effectivePos = posMs >= 0 ? posMs : (snapshot.metaKey != null ? snapshot.positionMs : 0L);
                onChannelPlayback(SRC_BROADCAST, "系统音乐广播",
                        playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        effectivePos, updatedAt, 1.0f, null);
            }
        });
    }

    public Snapshot getSnapshot() {
        if (demoMode) {
            updateDemoSnapshot();
        }
        return snapshot;
    }

    public synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        setDemoMode(LyricsPrefs.load(app).demoMode);
        bydChannel.start();
        sessionChannel.start();
        browserChannel.start();
        broadcastChannel.start();
    }

    public synchronized void stop() {
        started = false;
        bydChannel.stop();
        sessionChannel.stop();
        browserChannel.stop();
        broadcastChannel.stop();
        clearSession();
    }

    public synchronized void setDemoMode(boolean enable) {
        if (this.demoMode == enable) {
            return;
        }
        this.demoMode = enable;
        if (enable) {
            demoStartedAtMs = SystemClock.elapsedRealtime();
            updateDemoSnapshot();
        } else {
            clearSession();
            sessionChannel.emitBestController();
            browserChannel.emitBestController();
        }
    }

    public boolean isDemoMode() {
        return demoMode;
    }

    public void tickWatchdog() {
        if (!started) {
            return;
        }
        boolean wantDemo = LyricsPrefs.load(app).demoMode;
        if (wantDemo != demoMode) {
            setDemoMode(wantDemo);
        }
        if (demoMode) {
            return;
        }
        bydChannel.retryIfNeeded();
        sessionChannel.refreshSessions();
        if (needsLyrics()) {
            pullLocalLyrics();
            pullOnlineLyrics();
        }
    }

    public synchronized void resetLocalSearch() {
        lastLocalKey = null;
        localTries = 0;
        lastLocalTryMs = 0L;
    }

    public String getBydStatus() {
        return bydChannel.getStatus();
    }

    public String getSessionStatus() {
        return sessionChannel.getStatus();
    }

    public String getBrowserStatus() {
        return browserChannel.getStatus();
    }

    public String getBroadcastStatus() {
        return broadcastChannel.getStatus();
    }

    public boolean isPlaying() {
        if (demoMode) {
            return true;
        }
        int st = snapshot.state;
        return st == PlaybackState.STATE_PLAYING
                || st == PlaybackState.STATE_FAST_FORWARDING
                || st == PlaybackState.STATE_REWINDING;
    }

    public long currentPositionMs() {
        if (demoMode) {
            long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - demoStartedAtMs);
            return elapsed % 32_000L;
        }
        long base = snapshot.positionMs;
        if (base < 0) {
            base = 0L;
        }
        if (!isPlaying() || snapshot.updatedAtMs <= 0L) {
            return base;
        }
        long delta = SystemClock.elapsedRealtime() - snapshot.updatedAtMs;
        if (delta < 0) {
            delta = 0;
        }
        // BYD MediaController pushes periodic positions; cap extrapolation to avoid drift on stalls.
        // Standard MediaSession/MediaBrowser may only emit once on play/seek, so allow continuous extrapolation.
        if (snapshot.activeSource == SRC_BYD && delta > BYD_EXTRAPOLATE_CAP_MS) {
            delta = BYD_EXTRAPOLATE_CAP_MS;
        }
        float spd = snapshot.speed > 0.1f ? snapshot.speed : 1.0f;
        long pos = base + Math.round(delta * spd);
        if (snapshot.durationMs > 0 && pos > snapshot.durationMs) {
            pos = snapshot.durationMs;
        }
        return Math.max(0L, pos);
    }

    public int currentLineIndex() {
        Snapshot s = getSnapshot();
        List<LyricsLine> list = s.lines;
        if (list == null || list.isEmpty()) {
            return -1;
        }
        if (!demoMode && (s.linesKey == null || !s.linesKey.equals(s.metaKey))) {
            return -1;
        }
        long target = currentPositionMs() + LINE_LEAD_MS;
        int lo = 0;
        int hi = list.size() - 1;
        int ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (list.get(mid).timeMs <= target) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    /**
     * Progress (0..1) through the given line, based on the next line's start time.
     * Used by the karaoke fill effect.
     */
    public float lineProgress(int idx) {
        Snapshot s = getSnapshot();
        List<LyricsLine> list = s.lines;
        if (list == null || idx < 0 || idx >= list.size()) {
            return 0f;
        }
        long start = list.get(idx).timeMs;
        long end;
        if (idx + 1 < list.size()) {
            end = list.get(idx + 1).timeMs;
        } else if (s.durationMs > start) {
            end = Math.min(s.durationMs, start + 6000L);
        } else {
            end = start + 4000L;
        }
        if (demoMode && idx + 1 >= list.size()) {
            end = 32_000L;
        }
        long span = Math.max(300L, end - start);
        long pos = currentPositionMs() + LINE_LEAD_MS;
        float p = (pos - start) / (float) span;
        return Math.max(0f, Math.min(1f, p));
    }

    private void updateDemoSnapshot() {
        snapshot.hasSession = true;
        snapshot.activeSource = SRC_DEMO;
        snapshot.activeSourceLabel = "内置演示模式";
        snapshot.lyricsSourceLabel = "演示歌词";
        snapshot.title = "演示预览模式";
        snapshot.artist = "车机悬浮歌词";
        snapshot.metaKey = "__DEMO__";
        snapshot.durationMs = 32_000L;
        snapshot.state = PlaybackState.STATE_PLAYING;
        snapshot.lines = demoLines;
        snapshot.linesKey = "__DEMO__";
    }

    private synchronized void clearSession() {
        snapshot.hasSession = false;
        snapshot.activeSource = SRC_NONE;
        snapshot.activeSourceLabel = "未检测到播放";
        snapshot.lyricsSourceLabel = "无";
        snapshot.title = null;
        snapshot.artist = null;
        snapshot.metaKey = null;
        snapshot.lines = null;
        snapshot.linesKey = null;
        snapshot.state = PlaybackState.STATE_NONE;
        pendingLyrics = null;
    }

    private synchronized void onChannelMetadata(int src, String label, String title, String artist,
                                                long durationMs, String embeddedLyrics) {
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(artist)) {
            return;
        }
        snapshot.hasSession = true;
        snapshot.activeSource = src;
        snapshot.activeSourceLabel = label;
        snapshot.title = title;
        snapshot.artist = artist;
        if (durationMs > 0) {
            snapshot.durationMs = durationMs;
        }
        String newKey = safe(title) + "|" + safe(artist);
        boolean changed = !newKey.equals(snapshot.metaKey);
        if (changed) {
            snapshot.metaKey = newKey;
            snapshot.lines = null;
            snapshot.linesKey = null;
            snapshot.lyricsSourceLabel = "匹配中…";
            bydChannel.resetTrackRefresh();
        }
        if (!TextUtils.isEmpty(embeddedLyrics)) {
            pendingLyrics = null;
            applyLyrics(embeddedLyrics, newKey, label + "内嵌", false);
        } else if (pendingLyrics != null && changed) {
            String p = pendingLyrics;
            pendingLyrics = null;
            applyLyrics(p, newKey, label + "内嵌", true);
        }
        if (needsLyrics()) {
            String cached = LyricsCache.get(app, newKey);
            if (cached != null) {
                applyLyrics(cached, newKey, "本地缓存", true);
            }
        }
        if (needsLyrics()) {
            pullLocalLyrics();
            pullOnlineLyrics();
        }
    }

    private synchronized void onChannelPlayback(int src, String label, int state, long posMs,
                                                long updatedAtMs, float speed, String embeddedLyrics) {
        int prevState = snapshot.state;
        snapshot.hasSession = true;
        snapshot.activeSource = src;
        snapshot.activeSourceLabel = label;
        snapshot.state = state;
        snapshot.positionMs = posMs;
        snapshot.updatedAtMs = updatedAtMs > 0 ? updatedAtMs : SystemClock.elapsedRealtime();
        snapshot.speed = speed > 0.1f ? speed : 1.0f;

        if (!TextUtils.isEmpty(embeddedLyrics)) {
            if (TextUtils.isEmpty(snapshot.title)) {
                pendingLyrics = embeddedLyrics;
            } else {
                applyLyrics(embeddedLyrics, snapshot.metaKey, label + "内嵌", true);
            }
        }
        if (src == SRC_BYD && state == PlaybackState.STATE_PLAYING && prevState != PlaybackState.STATE_PLAYING && needsLyrics()) {
            bydChannel.requestHardRefresh();
        }
    }

    private boolean needsLyrics() {
        return snapshot.hasSession
                && snapshot.metaKey != null
                && !"|".equals(snapshot.metaKey)
                && (snapshot.lines == null || !snapshot.metaKey.equals(snapshot.linesKey));
    }

    private synchronized void applyLyrics(String raw, String forKey, String sourceLabel, boolean strictCheck) {
        if (forKey == null || raw == null || raw.trim().isEmpty()) {
            return;
        }
        List<LyricsLine> parsed = LyricsParser.parse(raw);
        if (parsed == null || parsed.isEmpty()) {
            return;
        }
        if (!LyricsParser.isQualityAcceptable(parsed, snapshot.title, snapshot.durationMs, strictCheck)) {
            Log.d(TAG, "discard low quality lyrics for " + forKey);
            return;
        }
        if (forKey.equals(snapshot.metaKey)) {
            snapshot.lines = parsed;
            snapshot.linesKey = forKey;
            snapshot.lyricsSourceLabel = sourceLabel;
            final String saveKey = forKey;
            final String saveRaw = raw;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    LyricsCache.put(app, saveKey, saveRaw);
                }
            }, "lyrics-cache-save").start();
        }
    }

    private synchronized void pullLocalLyrics() {
        if (!needsLyrics() || LocalLyricsLibrary.count(app) <= 0) {
            return;
        }
        final String key = snapshot.metaKey;
        if (!key.equals(lastLocalKey)) {
            lastLocalKey = key;
            localTries = 0;
        }
        if (localTries >= 2) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastLocalTryMs < 6000L) {
            return;
        }
        lastLocalTryMs = now;
        localTries++;
        final String t = snapshot.title;
        final String a = snapshot.artist;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String lrc = LocalLyricsLibrary.find(app, t, a);
                if (lrc != null) {
                    applyLyrics(lrc, key, "本地 .lrc 库", true);
                }
            }
        }, "lyrics-local-find").start();
    }

    private synchronized void pullOnlineLyrics() {
        if (!needsLyrics()) {
            return;
        }
        final String key = snapshot.metaKey;
        if (!key.equals(lastOnlineKey)) {
            lastOnlineKey = key;
            onlineTries = 0;
        }
        if (onlineTries >= 2) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastOnlineTryMs < 15_000L) {
            return;
        }
        lastOnlineTryMs = now;
        onlineTries++;
        final String t = snapshot.title;
        final String a = snapshot.artist;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String lrc = OnlineLyricsFetcher.fetch(t, a);
                if (lrc != null) {
                    applyLyrics(lrc, key, "在线歌词", true);
                }
            }
        }, "lyrics-online-fetch").start();
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static String shortPkg(String pkg) {
        if (pkg == null) return "";
        int dot = pkg.lastIndexOf('.');
        return dot >= 0 && dot < pkg.length() - 1 ? pkg.substring(dot + 1) : pkg;
    }
}
