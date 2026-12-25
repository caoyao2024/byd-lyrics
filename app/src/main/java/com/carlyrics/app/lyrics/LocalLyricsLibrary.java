package com.carlyrics.app.lyrics;

import android.content.Context;
import android.database.Cursor;
import android.os.Environment;
import android.provider.MediaStore;
import android.system.Os;
import android.system.StructStat;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Scans internal storage, MediaStore audio directories, and external USB drives (/storage/*)
 * for local .lrc files and builds a fast searchable index.
 */
public final class LocalLyricsLibrary {
    private static final String TAG = "LocalLyricsLib";
    private static final String INDEX_FILE = "local_lyrics_index.json";
    private static final int MAX_DEPTH = 7;
    private static final int MAX_FILES = 6000;
    private static final String[] PRUNE_DIRS = {
            "android", "lost.dir", ".thumbnails", ".trash", ".nomedia",
            "dcim", "pictures", "movies", ".git", "cache"
    };
    private static final String[] VERSION_KEYWORDS = {
            "live", "dj", "remix", "伴奏", "纯音乐", "现场", "吉他版", "钢琴版", "女生版", "男生版"
    };

    public interface Progress {
        void onProgress(int stage, int done, int total, String detail);
    }

    public interface Callback {
        void onDone(int count, String message, boolean cancelled);
    }

    public static final class Handle {
        private volatile boolean cancelled;

        public void cancel() {
            cancelled = true;
        }

        public boolean isCancelled() {
            return cancelled;
        }
    }

    private LocalLyricsLibrary() {
    }

    private static File indexFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), INDEX_FILE);
    }

    public static int count(Context context) {
        try {
            JSONObject obj = loadJson(context);
            return obj == null ? 0 : obj.optInt("count", 0);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static Handle scan(final Context context, final Progress progress, final Callback callback) {
        final Handle handle = new Handle();
        final Context app = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                int count = 0;
                String msg = "已取消扫描";
                boolean cancelled = true;
                try {
                    List<File> roots = candidateDirs(app);
                    if (progress != null) {
                        progress.onProgress(1, 0, roots.size(), "正在扫描存储与 U 盘目录…");
                    }
                    ArrayList<File> found = new ArrayList<>();
                    HashSet<String> visitedFiles = new HashSet<>();
                    int dirIdx = 0;
                    for (File root : roots) {
                        if (handle.isCancelled() || found.size() >= MAX_FILES) {
                            break;
                        }
                        dirIdx++;
                        if (progress != null) {
                            progress.onProgress(1, dirIdx, roots.size(), root.getAbsolutePath());
                        }
                        walk(root, 0, found, visitedFiles, progress, handle);
                    }
                    if (!handle.isCancelled()) {
                        JSONArray items = new JSONArray();
                        int total = found.size();
                        for (int i = 0; i < total && !handle.isCancelled(); i++) {
                            File f = found.get(i);
                            JSONObject item = new JSONObject();
                            item.put("p", f.getAbsolutePath());
                            item.put("n", normalize(stripExt(f.getName())));
                            items.put(item);
                            if (progress != null && (i % 25 == 0 || i == total - 1)) {
                                progress.onProgress(2, i + 1, total, f.getName());
                            }
                        }
                        if (!handle.isCancelled()) {
                            count = items.length();
                            JSONObject rootObj = new JSONObject();
                            rootObj.put("ts", System.currentTimeMillis());
                            rootObj.put("count", count);
                            rootObj.put("items", items);
                            saveJson(app, rootObj.toString());
                            cancelled = false;
                            msg = count == 0 ? "未发现本地 .lrc 歌词文件" : "扫描完成，共索引 " + count + " 个本地歌词";
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "scan error", t);
                    msg = "扫描失败：" + t.getClass().getSimpleName();
                    cancelled = false;
                }
                if (callback != null) {
                    callback.onDone(count, msg, cancelled);
                }
            }
        }, "local-lrc-scan").start();
        return handle;
    }

    public static String find(Context context, String title, String artist) {
        try {
            JSONObject obj = loadJson(context);
            if (obj == null) {
                return null;
            }
            JSONArray items = obj.optJSONArray("items");
            if (items == null || items.length() == 0) {
                return null;
            }
            String normTitle = normalize(title);
            String normArtist = normalize(artist);
            if (normTitle.isEmpty()) {
                return null;
            }
            Set<String> titleTags = versionTags(title);
            int bestScore = -1;
            String bestPath = null;
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String name = item.optString("n", "");
                if (name.isEmpty() || !name.contains(normTitle)) {
                    continue;
                }
                int score = matchScore(normTitle, normArtist, titleTags, name);
                if (score > bestScore) {
                    bestScore = score;
                    bestPath = item.optString("p", "");
                }
            }
            if (bestPath == null || bestPath.isEmpty()) {
                return null;
            }
            File f = new File(bestPath);
            if (!f.exists() || f.length() <= 0) {
                return null;
            }
            String text = readTextAutoEncoding(f);
            if (text != null && text.contains("[") && text.contains("]")) {
                return text;
            }
        } catch (Throwable t) {
            Log.w(TAG, "find error: " + t.getMessage());
        }
        return null;
    }

    private static int matchScore(String normTitle, String normArtist, Set<String> titleTags, String fileNorm) {
        if (!versionTags(fileNorm).equals(titleTags)) {
            return -1;
        }
        if (fileNorm.equals(normTitle)) {
            return 100;
        }
        if (!normArtist.isEmpty() && fileNorm.contains(normArtist)) {
            return 92;
        }
        int extra = fileNorm.length() - normTitle.length();
        if (normTitle.length() > 2 && extra <= 8) {
            String remainder = fileNorm.replaceFirst(Pattern.quote(normTitle), "");
            if (!isAllDigits(remainder)) {
                return 72;
            }
        }
        return -1;
    }

    private static Set<String> versionTags(String s) {
        HashSet<String> tags = new HashSet<>();
        if (s == null) {
            return tags;
        }
        String lower = s.toLowerCase(Locale.ROOT);
        for (String kw : VERSION_KEYWORDS) {
            if (lower.contains(kw)) {
                tags.add(kw);
            }
        }
        return tags;
    }

    private static boolean isAllDigits(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static List<File> candidateDirs(Context context) {
        LinkedHashSet<String> paths = new LinkedHashSet<>();
        try {
            File ext = Environment.getExternalStorageDirectory();
            if (ext != null) {
                String base = ext.getAbsolutePath();
                paths.add(base);
                String[] common = {
                        "Music", "music", "Download", "Downloads", "下载", "音乐",
                        "qqmusic", "qqmusic/song", "kgmusic", "kgmusic/download",
                        "netease/cloudmusic", "netease/cloudmusic/Music",
                        "kugou", "KuGou", "bydmusic", "byd"
                };
                for (String sub : common) {
                    paths.add(base + "/" + sub);
                }
            }
        } catch (Throwable ignored) {
        }
        try (Cursor c = context.getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[]{"_data"}, null, null, null)) {
            if (c != null) {
                while (c.moveToNext() && paths.size() < 400) {
                    String p = c.getString(0);
                    if (p != null) {
                        File parent = new File(p).getParentFile();
                        if (parent != null && parent.exists()) {
                            paths.add(parent.getAbsolutePath());
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            File[] storageDirs = new File("/storage").listFiles();
            if (storageDirs != null) {
                for (File f : storageDirs) {
                    if (f != null && f.isDirectory() && f.canRead()) {
                        String n = f.getName().toLowerCase(Locale.ROOT);
                        if (!"emulated".equals(n) && !"self".equals(n)) {
                            paths.add(f.getAbsolutePath());
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        ArrayList<File> out = new ArrayList<>();
        HashSet<String> seenInodes = new HashSet<>();
        for (String p : paths) {
            File dir = new File(p);
            if (dir.isDirectory() && dir.canRead() && seenInodes.add(inodeKey(dir))) {
                out.add(dir);
            }
        }
        return out;
    }

    private static String inodeKey(File f) {
        try {
            StructStat st = Os.stat(f.getAbsolutePath());
            return st.st_dev + ":" + st.st_ino;
        } catch (Throwable ignored) {
            return "p:" + f.getAbsolutePath();
        }
    }

    private static void walk(File dir, int depth, List<File> out, Set<String> seen, Progress progress, Handle handle) {
        if (dir == null || depth > MAX_DEPTH || out.size() >= MAX_FILES || handle.isCancelled()) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child == null || out.size() >= MAX_FILES || handle.isCancelled()) {
                return;
            }
            if (child.isDirectory()) {
                String lower = child.getName().toLowerCase(Locale.ROOT);
                if (lower.startsWith(".") || isPruned(lower)) {
                    continue;
                }
                walk(child, depth + 1, out, seen, progress, handle);
            } else {
                String name = child.getName();
                if (name.length() >= 4
                        && name.toLowerCase(Locale.ROOT).endsWith(".lrc")
                        && child.length() > 0
                        && child.length() <= 2 * 1024 * 1024) {
                    if (seen.add(inodeKey(child))) {
                        out.add(child);
                        if (progress != null && out.size() % 50 == 0) {
                            progress.onProgress(1, out.size(), 0, "已发现 " + out.size() + " 个歌词文件");
                        }
                    }
                }
            }
        }
    }

    private static boolean isPruned(String lowerName) {
        for (String p : PRUNE_DIRS) {
            if (p.equals(lowerName)) {
                return true;
            }
        }
        return false;
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String normalize(String s) {
        if (s == null) {
            return "";
        }
        String lower = s.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String readTextAutoEncoding(File f) {
        try {
            byte[] data = readBytes(f);
            if (data.length >= 2) {
                int b0 = data[0] & 0xFF;
                int b1 = data[1] & 0xFF;
                if (b0 == 0xFF && b1 == 0xFE) {
                    return new String(data, 2, data.length - 2, StandardCharsets.UTF_16LE);
                }
                if (b0 == 0xFE && b1 == 0xFF) {
                    return new String(data, 2, data.length - 2, StandardCharsets.UTF_16BE);
                }
            }
            int off = 0;
            if (data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
                off = 3;
            }
            try {
                return StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(data, off, data.length - off))
                        .toString();
            } catch (CharacterCodingException ignored) {
                return new String(data, off, data.length - off, Charset.forName("GB18030"));
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static byte[] readBytes(File f) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        try (FileInputStream fis = new FileInputStream(f)) {
            int n;
            while ((n = fis.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
        }
        return bos.toByteArray();
    }

    private static JSONObject loadJson(Context context) {
        try {
            File f = indexFile(context);
            if (!f.exists() || f.length() <= 0) {
                return null;
            }
            return new JSONObject(new String(readBytes(f), StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void saveJson(Context context, String json) throws Exception {
        File target = indexFile(context);
        File tmp = new File(target.getParentFile(), INDEX_FILE + ".tmp");
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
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
    }
}
