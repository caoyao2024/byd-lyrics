package com.carlyrics.app.lyrics;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Discovers exported MediaBrowserService car music apps and obtains their MediaController
 * WITHOUT needing Notification Listener permission, ADB, or BYD platform signature.
 */
public final class MediaBrowserChannel {
    private static final String TAG = "MediaBrowserCh";
    private static final String ACTION_MEDIA_BROWSE = "android.media.browse.MediaBrowserService";

    public interface Callback {
        void onBrowserSessionUpdate(String sourcePkg, String title, String artist, long durationMs,
                                    int state, long positionMs, long updatedAtMs, float speed, String embeddedLyrics);
    }

    private final Context app;
    private final Callback callback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Map<String, MediaBrowser> browsers = new HashMap<>();
    private final Map<String, MediaController> controllers = new HashMap<>();
    private final Map<String, MediaController.Callback> controllerCallbacks = new HashMap<>();
    private volatile boolean started;
    private volatile int discoveredCount;
    private volatile int connectedCount;
    private volatile String status = "未启动";

    public MediaBrowserChannel(Context context, Callback callback) {
        this.app = context.getApplicationContext();
        this.callback = callback;
    }

    public String getStatus() {
        return status;
    }

    public synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                discoverAndConnect();
            }
        });
    }

    public synchronized void stop() {
        started = false;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                disconnectAll();
            }
        });
        status = "已停止";
    }

    private void discoverAndConnect() {
        if (!started) {
            return;
        }
        try {
            PackageManager pm = app.getPackageManager();
            List<ResolveInfo> list = pm.queryIntentServices(new Intent(ACTION_MEDIA_BROWSE), 0);
            if (list == null || list.isEmpty()) {
                discoveredCount = 0;
                connectedCount = 0;
                status = "未发现支持 MediaBrowser 的音乐应用";
                return;
            }
            discoveredCount = list.size();
            List<String> names = new ArrayList<>();
            for (ResolveInfo ri : list) {
                ServiceInfo si = ri.serviceInfo;
                if (si == null || !si.exported || app.getPackageName().equals(si.packageName)) {
                    continue;
                }
                final String key = si.packageName + "/" + si.name;
                if (browsers.containsKey(key)) {
                    continue;
                }
                names.add(si.packageName);
                final String pkg = si.packageName;
                final ComponentName cn = new ComponentName(si.packageName, si.name);
                try {
                    final MediaBrowser[] holder = new MediaBrowser[1];
                    MediaBrowser mb = new MediaBrowser(app, cn, new MediaBrowser.ConnectionCallback() {
                        @Override
                        public void onConnected() {
                            if (!started || holder[0] == null) {
                                return;
                            }
                            try {
                                MediaSession.Token token = holder[0].getSessionToken();
                                if (token != null) {
                                    attachController(key, pkg, token);
                                }
                            } catch (Throwable t) {
                                Log.w(TAG, "attachController failed for " + pkg + ": " + t.getMessage());
                            }
                        }

                        @Override
                        public void onConnectionFailed() {
                            Log.d(TAG, "MediaBrowser refused by " + pkg);
                            updateStatusSummary();
                        }

                        @Override
                        public void onConnectionSuspended() {
                            detachController(key);
                            updateStatusSummary();
                        }
                    }, null);
                    holder[0] = mb;
                    browsers.put(key, mb);
                    mb.connect();
                } catch (Throwable t) {
                    Log.w(TAG, "connect failed " + pkg + ": " + t.getMessage());
                }
            }
            updateStatusSummary();
        } catch (Throwable t) {
            status = "扫描异常：" + t.getClass().getSimpleName();
        }
    }

    private void attachController(final String key, final String pkg, MediaSession.Token token) {
        detachController(key);
        final MediaController mc = new MediaController(app, token);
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
        mc.registerCallback(cb, mainHandler);
        controllers.put(key, mc);
        controllerCallbacks.put(key, cb);
        connectedCount = controllers.size();
        updateStatusSummary();
        emitBestController();
    }

    private void detachController(String key) {
        MediaController mc = controllers.remove(key);
        MediaController.Callback cb = controllerCallbacks.remove(key);
        if (mc != null && cb != null) {
            try {
                mc.unregisterCallback(cb);
            } catch (Throwable ignored) {
            }
        }
        connectedCount = controllers.size();
    }

    private void disconnectAll() {
        for (String key : new ArrayList<>(controllers.keySet())) {
            detachController(key);
        }
        for (MediaBrowser mb : browsers.values()) {
            try {
                mb.disconnect();
            } catch (Throwable ignored) {
            }
        }
        browsers.clear();
        connectedCount = 0;
    }

    private void updateStatusSummary() {
        if (connectedCount > 0) {
            StringBuilder pkgs = new StringBuilder();
            for (MediaController mc : controllers.values()) {
                if (pkgs.length() > 0) pkgs.append(", ");
                pkgs.append(mc.getPackageName());
            }
            status = "已直连 " + connectedCount + "/" + discoveredCount + " 个音乐服务 (" + pkgs + ")";
        } else if (discoveredCount > 0) {
            status = "发现 " + discoveredCount + " 个音乐服务（均拒绝三方直连或未运行）";
        } else {
            status = "未发现支持 MediaBrowser 的音乐应用";
        }
    }

    public void emitBestController() {
        if (controllers.isEmpty() || callback == null) {
            return;
        }
        MediaController best = null;
        for (MediaController mc : controllers.values()) {
            PlaybackState ps = mc.getPlaybackState();
            if (ps != null && (ps.getState() == PlaybackState.STATE_PLAYING
                    || ps.getState() == PlaybackState.STATE_FAST_FORWARDING
                    || ps.getState() == PlaybackState.STATE_REWINDING)) {
                best = mc;
                break;
            }
        }
        if (best == null) {
            for (MediaController mc : controllers.values()) {
                if (mc.getMetadata() != null) {
                    best = mc;
                    break;
                }
            }
        }
        if (best == null) {
            return;
        }
        MediaMetadata meta = best.getMetadata();
        PlaybackState ps = best.getPlaybackState();
        String title = extractText(meta, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        if (title == null) {
            title = extractText(meta, MediaMetadata.METADATA_KEY_TITLE);
        }
        String artist = extractText(meta, MediaMetadata.METADATA_KEY_ARTIST);
        long duration = meta != null ? meta.getLong(MediaMetadata.METADATA_KEY_DURATION) : 0L;
        String lyrics = MediaSessionChannel.pickLyricFromMetadata(meta);
        if (lyrics == null && ps != null) {
            lyrics = MediaSessionChannel.pickLyricFromBundle(ps.getExtras());
        }
        int state = ps != null ? ps.getState() : PlaybackState.STATE_NONE;
        long pos = ps != null ? ps.getPosition() : 0L;
        long updatedAt = ps != null ? ps.getLastPositionUpdateTime() : 0L;
        float speed = ps != null && ps.getPlaybackSpeed() > 0f ? ps.getPlaybackSpeed() : 1.0f;

        callback.onBrowserSessionUpdate(best.getPackageName(), title, artist, duration, state, pos, updatedAt, speed, lyrics);
    }

    private static String extractText(MediaMetadata meta, String key) {
        if (meta == null) {
            return null;
        }
        CharSequence cs = meta.getText(key);
        return cs == null ? null : cs.toString();
    }
}
