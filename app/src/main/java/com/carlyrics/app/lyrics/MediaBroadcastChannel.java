package com.carlyrics.app.lyrics;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;

/**
 * Legacy music broadcast fallback (zero special permissions required).
 */
public final class MediaBroadcastChannel {
    private static final String[] ACTIONS = {
            "com.android.music.metachanged",
            "com.android.music.playstatechanged",
            "com.android.music.playbackcomplete",
            "com.netease.cloudmusic.metachanged",
            "com.netease.cloudmusic.playstatechanged",
            "com.kugou.android.music.metachanged",
            "com.kugou.android.music.playstatechanged",
            "com.tencent.qqmusic.metachanged",
            "com.tencent.qqmusic.playstatechanged",
            "com.miui.player.metachanged",
            "com.miui.player.playstatechanged"
    };

    public interface Callback {
        void onBroadcastUpdate(String title, String artist, long durationMs, boolean playing, long posMs, long updatedAt);
    }

    private final Context app;
    private final Callback callback;
    private boolean registered;
    private volatile String status = "监听标准音乐广播（零权限兜底）";

    private String lastTitle;
    private String lastArtist;
    private long lastDuration;
    private boolean lastPlaying;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || callback == null) {
                return;
            }
            String title = intent.getStringExtra("track");
            if (TextUtils.isEmpty(title)) {
                title = intent.getStringExtra("title");
            }
            String artist = intent.getStringExtra("artist");
            long duration = intent.getLongExtra("duration", lastDuration);
            boolean hasPlaying = intent.hasExtra("playing");
            boolean playing = hasPlaying ? intent.getBooleanExtra("playing", true) : lastPlaying;
            long pos = intent.getLongExtra("position", -1L);

            boolean songChanged = !TextUtils.isEmpty(title) && !title.equals(lastTitle);
            if (!TextUtils.isEmpty(title)) {
                lastTitle = title;
            }
            if (artist != null) {
                lastArtist = artist;
            }
            if (duration > 0) {
                lastDuration = duration;
            }
            if (hasPlaying) {
                lastPlaying = playing;
            } else if (songChanged) {
                lastPlaying = true;
            }
            if (pos < 0) {
                pos = songChanged ? 0L : -1L;
            }
            if (!TextUtils.isEmpty(lastTitle)) {
                status = "收到广播：" + lastTitle;
                callback.onBroadcastUpdate(
                        lastTitle,
                        lastArtist,
                        lastDuration,
                        lastPlaying,
                        pos,
                        SystemClock.elapsedRealtime()
                );
            }
        }
    };

    public MediaBroadcastChannel(Context context, Callback callback) {
        this.app = context.getApplicationContext();
        this.callback = callback;
    }

    public String getStatus() {
        return status;
    }

    public synchronized void start() {
        if (registered) {
            return;
        }
        try {
            IntentFilter filter = new IntentFilter();
            for (String a : ACTIONS) {
                filter.addAction(a);
            }
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                app.registerReceiver(receiver, filter);
            }
            registered = true;
        } catch (Throwable ignored) {
        }
    }

    public synchronized void stop() {
        if (!registered) {
            return;
        }
        try {
            app.unregisterReceiver(receiver);
        } catch (Throwable ignored) {
        }
        registered = false;
    }
}
