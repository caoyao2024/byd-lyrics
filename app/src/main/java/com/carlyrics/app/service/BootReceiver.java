package com.carlyrics.app.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.carlyrics.app.lyrics.LyricsPrefs;

/**
 * Restarts LyricsService after car head unit reboot if floating lyrics were left enabled.
 */
public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "CarLyricsBoot";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        try {
            if (LyricsPrefs.load(context).enabled) {
                Log.i(TAG, "Auto-starting LyricsService on " + intent.getAction());
                LyricsService.start(context);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Boot start failed: " + t.getMessage());
        }
    }
}
