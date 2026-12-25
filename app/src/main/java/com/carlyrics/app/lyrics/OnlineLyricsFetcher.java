package com.carlyrics.app.lyrics;

import android.text.TextUtils;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Online LRC fallback fetcher (api.lrc.cx).
 */
public final class OnlineLyricsFetcher {
    private static final String TAG = "OnlineLyrics";
    private static final String ENDPOINT = "https://api.lrc.cx/lyrics?title=";
    private static final int TIMEOUT_MS = 8000;

    private OnlineLyricsFetcher() {
    }

    public static String fetch(String title, String artist) {
        if (TextUtils.isEmpty(title)) {
            return null;
        }
        HttpURLConnection conn = null;
        try {
            String urlStr = ENDPOINT + encode(title) + "&artist=" + encode(artist == null ? "" : artist);
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("Accept", "text/plain");
            conn.setRequestProperty("User-Agent", "CarLyrics/1.0");
            int code = conn.getResponseCode();
            if (code != 200) {
                Log.d(TAG, "HTTP " + code + " for " + title);
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            String body = sb.toString();
            List<LyricsLine> parsed = LyricsParser.parse(body);
            if (parsed != null && !parsed.isEmpty()) {
                return body;
            }
            return null;
        } catch (Throwable t) {
            Log.w(TAG, "fetch failed: " + t.getClass().getSimpleName());
            return null;
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s.trim(), "UTF-8");
        } catch (Throwable ignored) {
            return "";
        }
    }
}
