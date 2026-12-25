package com.carlyrics.app.lyrics;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight multi-song LRU disk cache (up to 60 songs) for instant offline lyric display.
 */
public final class LyricsCache {
    private static final String TAG = "LyricsCache";
    private static final String FILE_NAME = "lyrics_cache_v1.json";
    private static final int MAX_ENTRIES = 60;

    private static LinkedHashMap<String, String> memCache;

    private LyricsCache() {
    }

    private static File file(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    private static synchronized void ensureLoaded(Context context) {
        if (memCache != null) {
            return;
        }
        memCache = new LinkedHashMap<>(32, 0.75f, true);
        try {
            File f = file(context);
            if (!f.exists() || f.length() <= 0) {
                return;
            }
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream fis = new FileInputStream(f)) {
                int off = 0;
                while (off < buf.length) {
                    int n = fis.read(buf, off, buf.length - off);
                    if (n < 0) break;
                    off += n;
                }
            }
            JSONArray arr = new JSONArray(new String(buf, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    String k = o.optString("k", "");
                    String l = o.optString("l", "");
                    if (!k.isEmpty() && !l.isEmpty()) {
                        memCache.put(k, l);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "load failed: " + t.getMessage());
        }
    }

    public static synchronized String get(Context context, String key) {
        if (context == null || key == null || key.isEmpty()) {
            return null;
        }
        ensureLoaded(context);
        return memCache.get(key);
    }

    public static synchronized void put(Context context, String key, String lyric) {
        if (context == null || key == null || key.isEmpty() || lyric == null || lyric.trim().isEmpty()) {
            return;
        }
        ensureLoaded(context);
        memCache.put(key, lyric);
        while (memCache.size() > MAX_ENTRIES) {
            String oldest = memCache.keySet().iterator().next();
            memCache.remove(oldest);
        }
        persist(context);
    }

    private static void persist(Context context) {
        try {
            JSONArray arr = new JSONArray();
            for (Map.Entry<String, String> e : memCache.entrySet()) {
                JSONObject o = new JSONObject();
                o.put("k", e.getKey());
                o.put("l", e.getValue());
                arr.put(o);
            }
            File target = file(context);
            File tmp = new File(target.getParentFile(), FILE_NAME + ".tmp");
            byte[] bytes = arr.toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(bytes);
                fos.flush();
            }
            if (!tmp.renameTo(target)) {
                try (FileOutputStream fos = new FileOutputStream(target)) {
                    fos.write(bytes);
                    fos.flush();
                }
                tmp.delete();
            }
        } catch (Throwable t) {
            Log.w(TAG, "persist failed: " + t.getMessage());
        }
    }
}
