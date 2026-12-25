package com.carlyrics.app.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import com.carlyrics.app.R;
import com.carlyrics.app.lyrics.LyricsController;
import com.carlyrics.app.lyrics.LyricsLine;
import com.carlyrics.app.lyrics.LyricsPrefs;
import com.carlyrics.app.ui.MainActivity;
import com.carlyrics.app.util.PanoramaStateReader;
import com.carlyrics.app.window.CenterLyricsWindow;

import java.util.List;

/**
 * Foreground service owning LyricsController and center-screen floating window.
 */
public class LyricsService extends Service {
    public static final String ACTION_SYNC = "com.carlyrics.app.ACTION_SYNC";
    public static final String ACTION_LOCAL_LIB_UPDATED = "com.carlyrics.app.ACTION_LOCAL_LIB_UPDATED";

    private static final String TAG = "LyricsService";
    private static final String CHANNEL_ID = "car_lyrics_running";
    private static final int NOTIF_ID = 2026;
    private static final long WATCHDOG_MS = 2000L;

    private static volatile LyricsService activeInstance;
    private static volatile LyricsController controller;
    private static volatile CenterLyricsWindow centerWindow;

    private final Handler watchdog = new Handler(Looper.getMainLooper());
    private final Runnable watchdogTask = new Runnable() {
        @Override
        public void run() {
            try {
                LyricsPrefs.Style style = LyricsPrefs.load(LyricsService.this);
                if (!style.enabled) {
                    stopAllAndSelf();
                    return;
                }
                if (controller != null) {
                    controller.tickWatchdog();
                }
                syncWindowState(style);
                watchdog.postDelayed(this, WATCHDOG_MS);
            } catch (Throwable t) {
                Log.w(TAG, "watchdog error: " + t.getMessage());
                watchdog.postDelayed(this, WATCHDOG_MS);
            }
        }
    };

    public static final class Diagnostics {
        public boolean running;
        public String activeSource = "服务未启动";
        public String songLine = "暂无播放";
        public String lyricsSource = "无";
        public String currentLyric = "";
        public String bydStatus = "未启动";
        public String sessionStatus = "未启动";
        public String browserStatus = "未启动";
        public String broadcastStatus = "未启动";
        public boolean windowShowing;
    }

    public static void start(Context context) {
        Intent i = new Intent(context.getApplicationContext(), LyricsService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getApplicationContext().startForegroundService(i);
        } else {
            context.getApplicationContext().startService(i);
        }
    }

    public static void sync(Context context) {
        Intent i = new Intent(context.getApplicationContext(), LyricsService.class);
        i.setAction(ACTION_SYNC);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getApplicationContext().startForegroundService(i);
        } else {
            context.getApplicationContext().startService(i);
        }
    }

    public static void notifyLocalLibraryUpdated(Context context) {
        if (activeInstance == null) {
            return;
        }
        Intent i = new Intent(context.getApplicationContext(), LyricsService.class);
        i.setAction(ACTION_LOCAL_LIB_UPDATED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getApplicationContext().startForegroundService(i);
        } else {
            context.getApplicationContext().startService(i);
        }
    }

    public static void notifySyncIfRunning(Context context) {
        if (activeInstance != null) {
            sync(context);
        }
    }

    public static void stop(Context context) {
        context.getApplicationContext().stopService(new Intent(context.getApplicationContext(), LyricsService.class));
    }

    public static Diagnostics getDiagnostics(Context context) {
        Diagnostics d = new Diagnostics();
        LyricsService svc = activeInstance;
        LyricsController ctrl = controller;
        if (svc == null || ctrl == null) {
            return d;
        }
        d.running = true;
        LyricsController.Snapshot snap = ctrl.getSnapshot();
        d.activeSource = snap.activeSourceLabel;
        d.lyricsSource = snap.lyricsSourceLabel;
        if (snap.hasSession && snap.title != null && !snap.title.trim().isEmpty()) {
            d.songLine = snap.artist != null && !snap.artist.trim().isEmpty()
                    ? snap.title + " — " + snap.artist
                    : snap.title;
        } else {
            d.songLine = "等待音乐播放…";
        }
        int idx = ctrl.currentLineIndex();
        List<LyricsLine> lines = snap.lines;
        if (lines != null && idx >= 0 && idx < lines.size()) {
            d.currentLyric = lines.get(idx).text;
        }
        d.bydStatus = ctrl.getBydStatus();
        d.sessionStatus = ctrl.getSessionStatus();
        d.browserStatus = ctrl.getBrowserStatus();
        d.broadcastStatus = ctrl.getBroadcastStatus();
        d.windowShowing = centerWindow != null && centerWindow.isShowing();
        return d;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        controller = new LyricsController(getApplicationContext());
        centerWindow = new CenterLyricsWindow(getApplicationContext());
        centerWindow.setController(controller);
        Log.i(TAG, "LyricsService created");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        LyricsPrefs.Style style = LyricsPrefs.load(this);
        if (!style.enabled) {
            stopAllAndSelf();
            return START_NOT_STICKY;
        }
        promoteToForeground();
        controller.start();
        controller.setDemoMode(style.demoMode);

        if (intent != null && ACTION_LOCAL_LIB_UPDATED.equals(intent.getAction())) {
            controller.resetLocalSearch();
            controller.tickWatchdog();
        }
        syncWindowState(style);
        if (centerWindow != null) {
            centerWindow.forceSyncStyle();
        }
        watchdog.removeCallbacks(watchdogTask);
        watchdog.postDelayed(watchdogTask, WATCHDOG_MS);
        return START_STICKY;
    }

    private void syncWindowState(LyricsPrefs.Style style) {
        if (!windowAllowed(style)) {
            hideAllWindows();
            return;
        }
        if (centerWindow != null && !centerWindow.isShowing()) {
            centerWindow.show();
        }
    }

    private boolean windowAllowed(LyricsPrefs.Style style) {
        if (style.hideOnPano && !style.demoMode && PanoramaStateReader.isOpen()) {
            return false;
        }
        if (controller == null) {
            return false;
        }
        LyricsController.Snapshot snap = controller.getSnapshot();
        if (snap == null || !snap.hasSession) {
            return false;
        }
        if (style.hideOnPause && !style.demoMode) {
            return controller.isPlaying();
        }
        return true;
    }

    private void hideAllWindows() {
        if (centerWindow != null) {
            centerWindow.hide();
        }
    }

    private void stopAllAndSelf() {
        watchdog.removeCallbacks(watchdogTask);
        if (controller != null) {
            controller.stop();
        }
        hideAllWindows();
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        stopSelf();
    }

    private void promoteToForeground() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "车机悬浮歌词运行中", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            Intent openIntent = new Intent(this, MainActivity.class);
            openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

            Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            Notification notif = nb
                    .setContentTitle(getString(R.string.app_name))
                    .setContentText("桌面悬浮歌词服务运行中")
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .build();

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Throwable t) {
            Log.w(TAG, "promoteToForeground failed: " + t.getMessage());
        }
    }

    @Override
    public void onDestroy() {
        watchdog.removeCallbacks(watchdogTask);
        if (controller != null) {
            controller.stop();
        }
        hideAllWindows();
        activeInstance = null;
        controller = null;
        centerWindow = null;
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
        Log.i(TAG, "LyricsService destroyed");
    }
}
