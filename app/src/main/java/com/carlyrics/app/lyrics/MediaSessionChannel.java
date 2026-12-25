package com.carlyrics.app.lyrics;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import com.carlyrics.app.service.LyricsNotificationListener;

import java.util.ArrayList;
import java.util.List;

/**
 * Standard Android MediaSession channel backed by NotificationListenerService.
 * Works with zero BYD signature across QQ Music, NetEase, KuGou, Soda Music, Bluetooth AVRCP, etc.
 */
public final class MediaSessionChannel {
    private static final String TAG = "MediaSessionCh";

    public interface Callback {
        void onSessionUpdate(String sourcePkg, String title, String artist, long durationMs,
                             int state, long positionMs, long updatedAtMs, float speed, String embeddedLyrics);
        void onSessionCleared();
    }

    private final Context app;
    private final Callback callback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ComponentName listenerComponent;

    private MediaSessionManager sessionManager;
    private final List<MediaController> tracked = new ArrayList<>();
    private final List<MediaController.Callback> trackedCallbacks = new ArrayList<>();
    private boolean registeredListener;
    private volatile String status = "未初始化";

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener =
            new MediaSessionManager.OnActiveSessionsChangedListener() {
                @Override
                public void onActiveSessionsChanged(List<MediaController> controllers) {
                    rebindControllers(controllers);
                }
            };

    public MediaSessionChannel(Context context, Callback callback) {
        this.app = context.getApplicationContext();
        this.callback = callback;
        this.listenerComponent = new ComponentName(app, LyricsNotificationListener.class);
    }

    public static boolean isNotificationAccessGranted(Context context) {
        if (context == null) {
            return false;
        }
        try {
            String flat = new ComponentName(context, LyricsNotificationListener.class).flattenToString();
            String enabled = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
            if (enabled == null || enabled.trim().isEmpty()) {
                return false;
            }
            for (String item : enabled.split(":")) {
                if (flat.equalsIgnoreCase(item.trim())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public String getStatus() {
        return status;
    }

    public synchronized void start() {
        refreshSessions();
    }

    public synchronized void stop() {
        if (sessionManager != null && registeredListener) {
            try {
                sessionManager.removeOnActiveSessionsChangedListener(sessionsListener);
            } catch (Throwable ignored) {
            }
            registeredListener = false;
        }
        clearTracked();
        status = "已停止";
    }

    public synchronized void refreshSessions() {
        if (!isNotificationAccessGranted(app)) {
            status = "未授予「通知使用权」（点击上方按钮授权后可通吃所有音乐 App）";
            clearTracked();
            return;
        }
        try {
            if (sessionManager == null) {
                sessionManager = (MediaSessionManager) app.getSystemService(Context.MEDIA_SESSION_SERVICE);
            }
            if (sessionManager == null) {
                status = "系统 MediaSessionManager 不可用";
                return;
            }
            if (!registeredListener) {
                sessionManager.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent, mainHandler);
                registeredListener = true;
            }
            List<MediaController> active = sessionManager.getActiveSessions(listenerComponent);
            rebindControllers(active);
        } catch (SecurityException se) {
            status = "未获得通知使用权（SecurityException）";
            clearTracked();
        } catch (Throwable t) {
            status = "监听异常：" + t.getClass().getSimpleName();
            Log.w(TAG, "refreshSessions error", t);
        }
    }

    private synchronized void rebindControllers(List<MediaController> controllers) {
        clearTracked();
        if (controllers == null || controllers.isEmpty()) {
            status = "已授权（当前无活跃音乐播放）";
            if (callback != null) {
                callback.onSessionCleared();
            }
            return;
        }
        for (final MediaController mc : controllers) {
            if (mc == null || app.getPackageName().equals(mc.getPackageName())) {
                continue;
            }
            MediaController.Callback cb = new MediaController.Callback() {
                @Override
                public void onPlaybackStateChanged(PlaybackState state) {
                    emitBestController();
                }

                @Override
                public void onMetadataChanged(MediaMetadata metadata) {
                    emitBestController();
                }
            };
            try {
                mc.registerCallback(cb, mainHandler);
                tracked.add(mc);
                trackedCallbacks.add(cb);
            } catch (Throwable ignored) {
            }
        }
        emitBestController();
    }

    private synchronized void clearTracked() {
        for (int i = 0; i < tracked.size(); i++) {
            try {
                tracked.get(i).unregisterCallback(trackedCallbacks.get(i));
            } catch (Throwable ignored) {
            }
        }
        tracked.clear();
        trackedCallbacks.clear();
    }

    public synchronized void emitBestController() {
        if (tracked.isEmpty()) {
            return;
        }
        MediaController best = null;
        for (MediaController mc : tracked) {
            PlaybackState ps = mc.getPlaybackState();
            if (ps != null && isPlayingState(ps.getState())) {
                best = mc;
                break;
            }
        }
        if (best == null) {
            for (MediaController mc : tracked) {
                if (mc.getMetadata() != null) {
                    best = mc;
                    break;
                }
            }
        }
        if (best == null) {
            best = tracked.get(0);
        }
        emitController(best);
    }

    private void emitController(MediaController mc) {
        if (mc == null || callback == null) {
            return;
        }
        MediaMetadata meta = mc.getMetadata();
        PlaybackState ps = mc.getPlaybackState();
        String title = extractText(meta, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        if (title == null) {
            title = extractText(meta, MediaMetadata.METADATA_KEY_TITLE);
        }
        String artist = extractText(meta, MediaMetadata.METADATA_KEY_ARTIST);
        long duration = meta != null ? meta.getLong(MediaMetadata.METADATA_KEY_DURATION) : 0L;
        String lyrics = pickLyricFromMetadata(meta);
        if (lyrics == null && ps != null) {
            lyrics = pickLyricFromBundle(ps.getExtras());
        }
        int state = ps != null ? ps.getState() : PlaybackState.STATE_NONE;
        long pos = ps != null ? ps.getPosition() : 0L;
        long updatedAt = ps != null ? ps.getLastPositionUpdateTime() : 0L;
        float speed = ps != null && ps.getPlaybackSpeed() > 0f ? ps.getPlaybackSpeed() : 1.0f;

        status = "监听中：" + mc.getPackageName();
        callback.onSessionUpdate(mc.getPackageName(), title, artist, duration, state, pos, updatedAt, speed, lyrics);
    }

    public static String pickLyricFromMetadata(MediaMetadata meta) {
        if (meta == null) {
            return null;
        }
        try {
            for (String key : meta.keySet()) {
                if (key != null && key.toUpperCase().contains("LYRICS")) {
                    CharSequence cs = meta.getText(key);
                    if (cs != null && !cs.toString().trim().isEmpty()) {
                        return cs.toString();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static String pickLyricFromBundle(Bundle bundle) {
        if (bundle == null) {
            return null;
        }
        try {
            for (String key : bundle.keySet()) {
                if (key != null && key.toUpperCase().contains("LYRICS")) {
                    Object val = bundle.get(key);
                    if (val instanceof CharSequence) {
                        String s = val.toString();
                        if (!s.trim().isEmpty()) {
                            return s;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String extractText(MediaMetadata meta, String key) {
        if (meta == null) {
            return null;
        }
        CharSequence cs = meta.getText(key);
        return cs == null ? null : cs.toString();
    }

    private static boolean isPlayingState(int state) {
        return state == PlaybackState.STATE_PLAYING
                || state == PlaybackState.STATE_FAST_FORWARDING
                || state == PlaybackState.STATE_REWINDING;
    }
}
