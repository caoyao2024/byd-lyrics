package com.carlyrics.app.service;

import android.service.notification.NotificationListenerService;
import android.util.Log;

/**
 * Placeholder NotificationListenerService so MediaSessionManager.getActiveSessions()
 * can access active car music controllers once the user grants Notification Access.
 */
public class LyricsNotificationListener extends NotificationListenerService {
    private static final String TAG = "LyricsNotifListener";

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        Log.i(TAG, "NotificationListener connected");
        LyricsService.notifySyncIfRunning(getApplicationContext());
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        Log.i(TAG, "NotificationListener disconnected");
    }
}
