package com.carlyrics.app.lyrics;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;

/**
 * Optional BYD DiLink MediaController channel (com.byd.mediacontroller).
 * Attempts raw Binder IPC binding; if blocked by firmware signature/whitelist, gracefully
 * reports status and lets standard Android MediaSession/MediaBrowser channels take over.
 */
public final class BydMediaChannel {
    private static final String TAG = "BydMediaChannel";
    private static final String PKG = "com.byd.mediacontroller";
    private static final String ACTION = "com.byd.mediacontroller.thirdapp.controller";
    private static final String IFACE = "com.byd.mediacontroller.sdk.IMediaControllerSdkInterface";
    private static final String LISTENER_IFACE = "com.byd.mediacontroller.sdk.IMediaControllerSdkListener";
    private static final int INTERFACE_TRANSACTION = 1598968902;

    private static final String K_TITLE = "android.media.metadata.DISPLAY_TITLE";
    private static final String K_TITLE_FALLBACK = "android.media.metadata.TITLE";
    private static final String K_ARTIST = "android.media.metadata.ARTIST";
    private static final String K_DURATION = "android.media.metadata.DURATION";
    private static final String K_LYRICS = "com.byd.mediacenter.metadata.LYRICS";
    private static final String K_LYRICS_STD = "android.media.metadata.LYRICS";

    private static final long BIND_RETRY_MS = 15_000L;

    public interface Callback {
        void onMetadata(String title, String artist, long durationMs, String embeddedLyrics);
        void onPlaybackState(int state, long positionMs, long updatedAtMs, float speed, String embeddedLyrics);
    }

    private final Context app;
    private final Callback callback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile boolean started;
    private volatile boolean bound;
    private volatile boolean listened;
    private volatile boolean blockedByNullBinding;
    private volatile String status = "未启动";
    private volatile long lastBindTryMs;
    private volatile long lastRefreshMs;
    private volatile int refreshCount;

    private ServiceConnection conn;
    private IBinder remote;

    private final IBinder listenerBinder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) {
                reply.writeString(LISTENER_IFACE);
                return true;
            }
            try {
                if (alignArgs(data) < 0) {
                    reply.writeNoException();
                    return true;
                }
                if (code == 3) {
                    handlePlaybackState(data);
                } else if (code == 4) {
                    handleMetadata(data);
                }
                reply.writeNoException();
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "onTransact code=" + code + " err=" + t.getMessage());
                try {
                    reply.writeNoException();
                } catch (Throwable ignored) {
                }
                return true;
            }
        }
    };

    public BydMediaChannel(Context context, Callback callback) {
        this.app = context.getApplicationContext();
        this.callback = callback;
    }

    public boolean isConnected() {
        return bound && listened;
    }

    public String getStatus() {
        return status;
    }

    public synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        blockedByNullBinding = false;
        refreshCount = 0;
        bindOnce();
    }

    public synchronized void stop() {
        started = false;
        unbindQuietly();
        status = "已停止";
    }

    public synchronized void retryIfNeeded() {
        if (!started || blockedByNullBinding) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastBindTryMs < BIND_RETRY_MS) {
            return;
        }
        if (!bound) {
            unbindQuietly();
            bindOnce();
        } else if (!listened && remote != null) {
            lastBindTryMs = now;
            final IBinder target = remote;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    registerListener(target);
                }
            }, "byd-mc-reg").start();
        }
    }

    /**
     * Triggers a rebind to prompt BYD MediaController to re-push lyrics for the current track.
     */
    public synchronized void requestHardRefresh() {
        if (!started || !bound || blockedByNullBinding) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastRefreshMs < 4000L || refreshCount >= 2) {
            return;
        }
        lastRefreshMs = now;
        refreshCount++;
        unbindQuietly();
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                synchronized (BydMediaChannel.this) {
                    if (started && !blockedByNullBinding) {
                        bindOnce();
                    }
                }
            }
        }, 400L);
    }

    public void resetTrackRefresh() {
        refreshCount = 0;
    }

    private void bindOnce() {
        lastBindTryMs = SystemClock.uptimeMillis();
        conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, final IBinder service) {
                remote = service;
                bound = true;
                listened = false;
                status = "已连接服务，注册监听中…";
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        registerListener(service);
                    }
                }, "byd-mc-reg").start();
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                remote = null;
                bound = false;
                listened = false;
                status = "连接断开，等待重连";
            }

            @Override
            public void onBindingDied(ComponentName name) {
                remote = null;
                bound = false;
                listened = false;
                status = "连接失效，等待重连";
            }

            @Override
            public void onNullBinding(ComponentName name) {
                remote = null;
                bound = false;
                listened = false;
                blockedByNullBinding = true;
                status = "固件限制（无比亚迪签名被拒，已自动切换通用通道）";
            }
        };
        try {
            Intent intent = new Intent(ACTION).setPackage(PKG);
            boolean ok = app.bindService(intent, conn, Context.BIND_AUTO_CREATE);
            if (!ok) {
                conn = null;
                bound = false;
                status = "未检测到比亚迪媒体服务（非比亚迪车机或未开放）";
            }
        } catch (SecurityException se) {
            conn = null;
            bound = false;
            blockedByNullBinding = true;
            status = "无权绑定（需比亚迪签名，已切换通用通道）";
        } catch (Throwable t) {
            conn = null;
            bound = false;
            status = "绑定异常：" + t.getClass().getSimpleName();
        }
    }

    private void unbindQuietly() {
        try {
            if (conn != null) {
                app.unbindService(conn);
            }
        } catch (Throwable ignored) {
        }
        conn = null;
        remote = null;
        bound = false;
        listened = false;
    }

    private void registerListener(IBinder service) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(IFACE);
            data.writeString(app.getPackageName());
            data.writeStrongBinder(listenerBinder);
            service.transact(1, data, reply, 0);
            reply.readException();
            listened = true;
            status = "已连接（比亚迪媒体中继活跃）";
        } catch (Throwable t) {
            status = "注册监听失败：" + t.getClass().getSimpleName();
            Log.w(TAG, "registerListener failed: " + t.getMessage());
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private void handlePlaybackState(Parcel parcel) {
        PlaybackState ps = parcel.readInt() != 0 ? PlaybackState.CREATOR.createFromParcel(parcel) : null;
        if (ps == null || callback == null) {
            return;
        }
        String lyrics = null;
        Bundle extras = ps.getExtras();
        if (extras != null) {
            lyrics = readCharSeq(extras, K_LYRICS);
            if (lyrics == null) {
                lyrics = readCharSeq(extras, K_LYRICS_STD);
            }
        }
        callback.onPlaybackState(
                ps.getState(),
                ps.getPosition(),
                ps.getLastPositionUpdateTime(),
                ps.getPlaybackSpeed(),
                lyrics
        );
    }

    private void handleMetadata(Parcel parcel) {
        Bundle b = parcel.readInt() != 0 ? parcel.readBundle(BydMediaChannel.class.getClassLoader()) : null;
        if (b == null || callback == null) {
            return;
        }
        String title = readCharSeq(b, K_TITLE);
        if (title == null) {
            title = readCharSeq(b, K_TITLE_FALLBACK);
        }
        String artist = readCharSeq(b, K_ARTIST);
        long duration = b.getLong(K_DURATION, 0L);
        String lyrics = readCharSeq(b, K_LYRICS);
        if (lyrics == null) {
            lyrics = readCharSeq(b, K_LYRICS_STD);
        }
        callback.onMetadata(title, artist, duration, lyrics);
    }

    private int alignArgs(Parcel parcel) {
        int[] offsets = {12, 16, 8, 0, 20, 24, 4};
        for (int off : offsets) {
            try {
                parcel.setDataPosition(off);
                if (LISTENER_IFACE.equals(parcel.readString())) {
                    return off;
                }
            } catch (Throwable ignored) {
            }
        }
        return -1;
    }

    private static String readCharSeq(Bundle b, String key) {
        try {
            CharSequence cs = b.getCharSequence(key);
            return cs == null ? null : cs.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
