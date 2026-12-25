package com.carlyrics.app.lyrics;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses standard LRC (including multi-timestamp chorus lines) and JSON timed lyrics.
 */
public final class LyricsParser {
    private static final Pattern LRC_TAG =
            Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]");

    private LyricsParser() {
    }

    public static List<LyricsLine> parse(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        List<LyricsLine> lines = null;
        char first = trimmed.charAt(0);
        if (first == '[' || first == '{') {
            lines = parseJson(trimmed);
        }
        if (lines == null || lines.isEmpty()) {
            lines = parseLrc(trimmed);
        }
        if (lines == null || lines.isEmpty()) {
            return null;
        }
        Collections.sort(lines, new Comparator<LyricsLine>() {
            @Override
            public int compare(LyricsLine a, LyricsLine b) {
                return Long.compare(a.timeMs, b.timeMs);
            }
        });
        return lines;
    }

    private static List<LyricsLine> parseJson(String text) {
        try {
            ArrayList<LyricsLine> out = new ArrayList<>();
            if (text.charAt(0) == '[') {
                JSONArray arr = new JSONArray(text);
                for (int i = 0; i < arr.length(); i++) {
                    Object item = arr.opt(i);
                    if (item instanceof JSONObject) {
                        addFromJson(out, (JSONObject) item);
                    }
                }
            } else {
                addFromJson(out, new JSONObject(text));
            }
            return out.isEmpty() ? null : out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void addFromJson(List<LyricsLine> out, JSONObject obj) {
        String content = optString(obj, "text");
        if (content == null) {
            content = optString(obj, "content");
        }
        Long timeMs = optTime(obj, "time");
        if (timeMs == null) {
            timeMs = optTime(obj, "startTime");
        }
        if (content == null || timeMs == null) {
            return;
        }
        String clean = content.trim();
        if (!clean.isEmpty()) {
            out.add(new LyricsLine(timeMs, clean));
        }
    }

    private static String optString(JSONObject obj, String key) {
        if (!obj.has(key)) {
            return null;
        }
        String val = obj.optString(key, "");
        return TextUtils.isEmpty(val) ? null : val;
    }

    private static Long optTime(JSONObject obj, String key) {
        if (!obj.has(key)) {
            return null;
        }
        try {
            Object val = obj.get(key);
            if (val instanceof Number) {
                return ((Number) val).longValue();
            }
            String s = String.valueOf(val).trim();
            return s.isEmpty() ? null : Long.parseLong(s);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<LyricsLine> parseLrc(String text) {
        try {
            String[] rows = text.split("\\r?\\n");
            ArrayList<LyricsLine> out = new ArrayList<>();
            for (String row : rows) {
                if (row == null || row.trim().isEmpty()) {
                    continue;
                }
                Matcher matcher = LRC_TAG.matcher(row);
                ArrayList<Long> timestamps = new ArrayList<>();
                while (matcher.find()) {
                    long min = Long.parseLong(matcher.group(1));
                    long sec = Long.parseLong(matcher.group(2));
                    String frac = matcher.group(3);
                    long ms = 0;
                    if (frac != null) {
                        if (frac.length() == 1) {
                            ms = Long.parseLong(frac) * 100L;
                        } else if (frac.length() == 2) {
                            ms = Long.parseLong(frac) * 10L;
                        } else {
                            ms = Long.parseLong(frac);
                        }
                    }
                    timestamps.add(min * 60_000L + sec * 1_000L + ms);
                }
                if (timestamps.isEmpty()) {
                    continue;
                }
                String content = LRC_TAG.matcher(row).replaceAll("").trim();
                if (!content.isEmpty()) {
                    for (Long ts : timestamps) {
                        out.add(new LyricsLine(ts, content));
                    }
                }
            }
            return out.isEmpty() ? null : out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Rejects garbled encodings or obviously mismatched scripts when song title is Chinese.
     */
    public static boolean isQualityAcceptable(List<LyricsLine> lines, String title, long durationMs, boolean checkDuration) {
        if (lines == null || lines.isEmpty()) {
            return false;
        }
        int badChars = 0;
        int cjkChars = 0;
        int latinExtChars = 0;
        int totalChars = 0;
        int nonWsChars = 0;
        int arabicOrCyrillic = 0;

        for (LyricsLine line : lines) {
            String s = line.text;
            if (s == null) {
                continue;
            }
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                totalChars++;
                if (c == '\uFFFD' || (c < ' ' && c != '\t')) {
                    badChars++;
                } else if (c >= 0x4E00 && c <= 0x9FFF) {
                    cjkChars++;
                } else if (c >= 0x0080 && c <= 0x024F) {
                    latinExtChars++;
                }
                if (c != ' ' && c != '\t' && c != '\n' && c != '\r') {
                    nonWsChars++;
                    if ((c >= 0x0600 && c <= 0x06FF) || (c >= 0x0400 && c <= 0x04FF)) {
                        arabicOrCyrillic++;
                    }
                }
            }
        }
        if (badChars > 0) {
            return false;
        }
        if (cjkChars == 0 && totalChars > 20 && (latinExtChars * 100) / Math.max(1, totalChars) > 15) {
            return false;
        }
        if (title != null && nonWsChars >= 10) {
            int titleCjk = 0;
            for (int i = 0; i < title.length(); i++) {
                char c = title.charAt(i);
                if (c >= 0x4E00 && c <= 0x9FFF) {
                    titleCjk++;
                }
            }
            if (titleCjk >= 2 && arabicOrCyrillic * 20 >= nonWsChars) {
                return false;
            }
        }
        if (checkDuration && durationMs > 60_000L) {
            long lastMs = lines.get(lines.size() - 1).timeMs;
            if (lastMs > 60_000L) {
                if (lastMs > (durationMs * 12L) / 10L || lastMs < (durationMs * 35L) / 100L) {
                    return false;
                }
            }
        }
        return true;
    }
}
