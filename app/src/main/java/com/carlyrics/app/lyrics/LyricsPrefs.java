package com.carlyrics.app.lyrics;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Atomic JSON configuration store safe across service restarts and screen rotations.
 */
public final class LyricsPrefs {
    private static final String TAG = "LyricsPrefs";
    private static final String FILE_NAME = "lyrics_prefs.json";

    public static final int FONT_MIN = 12;
    public static final int FONT_MAX = 44;

    public static final int WIDTH_MIN = 25;
    public static final int WIDTH_MAX = 100;
    public static final int LETTER_MAX = 40;   // x0.01 em
    public static final int LINE_GAP_MAX = 30; // dp

    public static final int EFFECT_SLIDE = 0;
    public static final int EFFECT_FADE = 1;
    public static final int EFFECT_BOUNCE = 2;
    public static final int EFFECT_KARAOKE = 3;
    public static final int EFFECT_SHIMMER = 4;
    public static final int EFFECT_GLOW = 5;
    public static final int EFFECT_FLIP = 6;
    public static final int EFFECT_TYPEWRITER = 7;
    public static final String[] EFFECT_NAMES = {
            "平滑滚动", "淡入淡出", "缩放弹跳", "卡拉OK逐字填充",
            "渐变流光", "呼吸发光", "3D 翻转", "打字机"
    };
    public static final String[] EFFECT_DESCS = {
            "经典上下滑动换行（默认）",
            "旧行淡出、新行淡入，无位移",
            "当前行放大回弹，类似 Apple Music",
            "当前色随演唱进度从左到右填充，类似 QQ/网易云桌面歌词",
            "双色渐变光带在当前行上持续流动",
            "当前行周围柔光呼吸闪烁",
            "换行时沿水平轴 3D 翻页",
            "当前行逐字出现"
    };

    public static final class Style {
        public boolean enabled = false;
        public boolean demoMode = false;
        public int fontSize = 26;
        public int bgColor = 0xFF0F172A;
        public int bgAlpha = 25;
        /** Current (highlighted) line color. */
        public int textColor = 0xFFFFFFFF;
        public int textAlpha = 100;
        /** Color of the other (previous / next) lines. */
        public int otherColor = 0xFF94A3B8;
        public int otherAlpha = 85;
        public boolean strokeOn = true;
        public int strokeColor = 0xFF000000;
        public boolean showTitle = true;
        public int lineCount = 3;
        public boolean locked = false;
        public boolean hideOnPause = true;
        public boolean hideOnPano = true;
        public int posX = 50;
        public int posY = 78;
        /** Window width as % of the full physical screen width. */
        public int widthPct = 55;
        /** Letter spacing in 0.01 em. */
        public int letterSpacing = 2;
        /** Gap between lyric rows in dp. */
        public int lineGap = 4;
        public int effect = EFFECT_SLIDE;
    }

    private static volatile Style cached = new Style();

    private LyricsPrefs() {
    }

    private static File file(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    public static synchronized Style load(Context context) {
        JSONObject obj = read(context);
        Style s = new Style();
        if (obj == null) {
            return copy(cached);
        }
        s.enabled = obj.optBoolean("enabled", false);
        s.demoMode = obj.optBoolean("demoMode", false);
        s.fontSize = clamp(obj.optInt("fontSize", 26), FONT_MIN, FONT_MAX);
        s.bgColor = opaque(obj.optInt("bgColor", 0xFF0F172A));
        s.bgAlpha = clamp(obj.optInt("bgAlpha", 25), 0, 100);
        s.textColor = opaque(obj.optInt("textColor", 0xFFFFFFFF));
        s.textAlpha = clamp(obj.optInt("textAlpha", 100), 0, 100);
        s.otherColor = opaque(obj.optInt("otherColor", 0xFF94A3B8));
        s.otherAlpha = clamp(obj.optInt("otherAlpha", 85), 0, 100);
        s.strokeOn = obj.optBoolean("strokeOn", true);
        s.strokeColor = opaque(obj.optInt("strokeColor", 0xFF000000));
        s.showTitle = obj.optBoolean("showTitle", true);
        s.lineCount = clampLines(obj.optInt("lineCount", 3));
        s.locked = obj.optBoolean("locked", false);
        s.hideOnPause = obj.optBoolean("hideOnPause", true);
        s.hideOnPano = obj.optBoolean("hideOnPano", true);
        s.posX = clamp(obj.optInt("posX", 50), 0, 100);
        s.posY = clamp(obj.optInt("posY", 78), 0, 100);
        s.widthPct = clamp(obj.optInt("widthPct", 55), WIDTH_MIN, WIDTH_MAX);
        s.letterSpacing = clamp(obj.optInt("letterSpacing", 2), 0, LETTER_MAX);
        s.lineGap = clamp(obj.optInt("lineGap", 4), 0, LINE_GAP_MAX);
        s.effect = clamp(obj.optInt("effect", EFFECT_SLIDE), 0, EFFECT_NAMES.length - 1);
        cached = copy(s);
        return s;
    }

    public static synchronized void save(Context context, Style s) {
        if (context == null || s == null) {
            return;
        }
        try {
            JSONObject obj = new JSONObject();
            obj.put("enabled", s.enabled);
            obj.put("demoMode", s.demoMode);
            obj.put("fontSize", clamp(s.fontSize, FONT_MIN, FONT_MAX));
            obj.put("bgColor", opaque(s.bgColor));
            obj.put("bgAlpha", clamp(s.bgAlpha, 0, 100));
            obj.put("textColor", opaque(s.textColor));
            obj.put("textAlpha", clamp(s.textAlpha, 0, 100));
            obj.put("otherColor", opaque(s.otherColor));
            obj.put("otherAlpha", clamp(s.otherAlpha, 0, 100));
            obj.put("strokeOn", s.strokeOn);
            obj.put("strokeColor", opaque(s.strokeColor));
            obj.put("showTitle", s.showTitle);
            obj.put("lineCount", clampLines(s.lineCount));
            obj.put("locked", s.locked);
            obj.put("hideOnPause", s.hideOnPause);
            obj.put("hideOnPano", s.hideOnPano);
            obj.put("posX", clamp(s.posX, 0, 100));
            obj.put("posY", clamp(s.posY, 0, 100));
            obj.put("widthPct", clamp(s.widthPct, WIDTH_MIN, WIDTH_MAX));
            obj.put("letterSpacing", clamp(s.letterSpacing, 0, LETTER_MAX));
            obj.put("lineGap", clamp(s.lineGap, 0, LINE_GAP_MAX));
            obj.put("effect", clamp(s.effect, 0, EFFECT_NAMES.length - 1));
            writeAtomic(context, obj.toString());
            cached = copy(s);
        } catch (Throwable t) {
            Log.w(TAG, "save failed: " + t.getMessage());
        }
    }

    public static synchronized void setPos(Context context, int xPct, int yPct) {
        Style s = load(context);
        s.posX = clamp(xPct, 0, 100);
        s.posY = clamp(yPct, 0, 100);
        save(context, s);
    }

    private static Style copy(Style src) {
        Style dst = new Style();
        dst.enabled = src.enabled;
        dst.demoMode = src.demoMode;
        dst.fontSize = src.fontSize;
        dst.bgColor = src.bgColor;
        dst.bgAlpha = src.bgAlpha;
        dst.textColor = src.textColor;
        dst.textAlpha = src.textAlpha;
        dst.otherColor = src.otherColor;
        dst.otherAlpha = src.otherAlpha;
        dst.strokeOn = src.strokeOn;
        dst.strokeColor = src.strokeColor;
        dst.showTitle = src.showTitle;
        dst.lineCount = src.lineCount;
        dst.locked = src.locked;
        dst.hideOnPause = src.hideOnPause;
        dst.hideOnPano = src.hideOnPano;
        dst.posX = src.posX;
        dst.posY = src.posY;
        dst.widthPct = src.widthPct;
        dst.letterSpacing = src.letterSpacing;
        dst.lineGap = src.lineGap;
        dst.effect = src.effect;
        return dst;
    }

    /** Style signature used by windows to detect visual changes. */
    public static String visualKey(Style s) {
        return s.fontSize + "|" + s.bgColor + "|" + s.bgAlpha + "|" + s.textColor + "|" + s.textAlpha
                + "|" + s.otherColor + "|" + s.otherAlpha + "|" + s.strokeOn + "|" + s.strokeColor
                + "|" + s.showTitle + "|" + s.lineCount + "|" + s.widthPct + "|" + s.letterSpacing
                + "|" + s.lineGap + "|" + s.effect;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static int opaque(int color) {
        return (color & 0x00FFFFFF) | 0xFF000000;
    }

    private static int clampLines(int n) {
        if (n == 1 || n == 2 || n == 5) {
            return n;
        }
        return 3;
    }

    private static void writeAtomic(Context context, String json) {
        File target = file(context);
        File tmp = new File(target.getParentFile(), FILE_NAME + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(json.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            try {
                fos.getFD().sync();
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            Log.w(TAG, "write tmp failed: " + t.getMessage());
            return;
        }
        if (!tmp.renameTo(target)) {
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(json.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            } catch (Throwable t) {
                Log.w(TAG, "fallback write failed: " + t.getMessage());
            }
            tmp.delete();
        }
    }

    private static JSONObject read(Context context) {
        try {
            File f = file(context);
            if (!f.exists() || f.length() <= 0) {
                return null;
            }
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream fis = new FileInputStream(f)) {
                int read = 0;
                while (read < buf.length) {
                    int n = fis.read(buf, read, buf.length - read);
                    if (n < 0) {
                        break;
                    }
                    read += n;
                }
            }
            return new JSONObject(new String(buf, StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            return null;
        }
    }
}
