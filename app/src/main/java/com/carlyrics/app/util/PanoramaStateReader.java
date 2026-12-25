package com.carlyrics.app.util;

import android.util.Log;

import java.lang.reflect.Method;

/**
 * Reads BYD 360-degree panorama camera active state via SystemProperties ("sys.byd.pano").
 * Gracefully returns false on non-BYD devices or when restricted.
 */
public final class PanoramaStateReader {
    private static final String TAG = "PanoramaReader";
    private static final String KEY = "sys.byd.pano";

    private static volatile Method getMethod;
    private static volatile boolean unavailable = false;

    private PanoramaStateReader() {
    }

    public static boolean isOpen() {
        if (unavailable) {
            return false;
        }
        try {
            Method m = getMethod;
            if (m == null) {
                m = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
                getMethod = m;
            }
            Object val = m.invoke(null, KEY);
            return val != null && "1".equals(val.toString().trim());
        } catch (Throwable t) {
            unavailable = true;
            Log.d(TAG, "sys.byd.pano unavailable: " + t.getClass().getSimpleName());
            return false;
        }
    }
}
