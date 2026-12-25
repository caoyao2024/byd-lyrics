package com.carlyrics.app.window;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import com.carlyrics.app.lyrics.LyricsController;
import com.carlyrics.app.lyrics.LyricsPrefs;

/**
 * Center-screen TYPE_APPLICATION_OVERLAY floating lyrics window with full-screen drag-to-move
 * (using physical screen size + FLAG_LAYOUT_NO_LIMITS so BYD split-screen never restricts movement),
 * percentage-based position persistence, and touch-through lock mode.
 */
public final class CenterLyricsWindow {
    private static final String TAG = "CenterLyricsWin";
    private static final long REFRESH_NORMAL_MS = 200L;
    private static final long REFRESH_ANIM_MS = 60L;

    private static final int FLAGS_UNLOCKED =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
    private static final int FLAGS_LOCKED =
            FLAGS_UNLOCKED | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;

    private final Context app;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private LyricsController controller;
    private WindowManager wm;
    private LyricsPanel panel;
    private View rootView;
    private WindowManager.LayoutParams params;
    private boolean showing;

    private String curVisualKey = "";
    private boolean curLocked = false;
    private int curEffect = LyricsPrefs.EFFECT_SLIDE;
    private int tick = 0;

    private float downRawX, downRawY;
    private int downWinX, downWinY;
    private boolean dragging;

    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            refresh();
            long delay = isContinuousEffect(curEffect) ? REFRESH_ANIM_MS : REFRESH_NORMAL_MS;
            uiHandler.postDelayed(this, delay);
        }
    };

    private final View.OnTouchListener dragListener = new View.OnTouchListener() {
        @Override
        public boolean onTouch(View v, MotionEvent event) {
            if (params == null) {
                return false;
            }
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = false;
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    downWinX = params.x;
                    downWinY = params.y;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;
                    if (Math.abs(dx) > 8f || Math.abs(dy) > 8f) {
                        dragging = true;
                    }
                    if (dragging) {
                        params.x = downWinX + (int) dx;
                        params.y = downWinY + (int) dy;
                        clampToScreen();
                        try {
                            if (wm != null && rootView != null) {
                                wm.updateViewLayout(rootView, params);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        savePosAsPercent(params.x, params.y);
                        dragging = false;
                    }
                    return true;
                default:
                    return false;
            }
        }
    };

    public CenterLyricsWindow(Context context) {
        this.app = context.getApplicationContext();
    }

    public void setController(LyricsController controller) {
        this.controller = controller;
    }

    public boolean isShowing() {
        return showing && rootView != null && rootView.getParent() != null;
    }

    public synchronized void show() {
        if (isShowing()) {
            return;
        }
        if (showing) {
            hide();
        }
        if (!Settings.canDrawOverlays(app)) {
            Log.w(TAG, "No overlay permission");
            return;
        }
        if (controller == null) {
            return;
        }
        LyricsController.Snapshot snap = controller.getSnapshot();
        if (snap == null || !snap.hasSession) {
            return;
        }
        try {
            wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
            panel = new LyricsPanel(app);
            rootView = panel.getView();
            curVisualKey = "";

            LyricsPrefs.Style style = LyricsPrefs.load(app);
            applyStyleIfChanged(style);
            int idx = controller.currentLineIndex();
            panel.applySnapshot(snap, idx);
            panel.tickEffect(controller.lineProgress(idx));

            int widthPx = panel.getWindowWidthPx();
            rootView.measure(
                    View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int measuredH = rootView.getMeasuredHeight();
            if (measuredH <= 0) {
                measuredH = dp(110);
            }

            Point real = realScreenSize();
            params = new WindowManager.LayoutParams(
                    widthPx,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    style.locked ? FLAGS_LOCKED : FLAGS_UNLOCKED,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.START | Gravity.TOP;
            params.x = posFor(real.x, widthPx, style.posX);
            params.y = posFor(real.y, measuredH, style.posY);

            applyLock(style.locked);
            wm.addView(rootView, params);
            showing = true;

            rootView.post(new Runnable() {
                @Override
                public void run() {
                    clampToScreen();
                    try {
                        if (wm != null && rootView != null && params != null) {
                            wm.updateViewLayout(rootView, params);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });

            uiHandler.removeCallbacks(refreshTask);
            uiHandler.post(refreshTask);
        } catch (Throwable t) {
            Log.w(TAG, "show failed: " + t.getMessage());
            hide();
        }
    }

    public synchronized void hide() {
        uiHandler.removeCallbacks(refreshTask);
        if (rootView != null && wm != null) {
            try {
                wm.removeView(rootView);
            } catch (Throwable ignored) {
            }
        }
        rootView = null;
        panel = null;
        params = null;
        showing = false;
        curVisualKey = "";
    }

    public void forceSyncStyle() {
        if (!isShowing()) {
            return;
        }
        LyricsPrefs.Style style = LyricsPrefs.load(app);
        applyStyleIfChanged(style);
        if (style.locked != curLocked) {
            applyLock(style.locked);
        }
    }

    private void refresh() {
        if (controller == null || rootView == null || panel == null) {
            return;
        }
        LyricsController.Snapshot snap = controller.getSnapshot();
        if (snap == null || !snap.hasSession) {
            hide();
            return;
        }
        int idx = controller.currentLineIndex();
        panel.applySnapshot(snap, idx);
        panel.tickEffect(controller.lineProgress(idx));
        tick++;
        int syncEvery = isContinuousEffect(curEffect) ? 16 : 5;
        if (tick % syncEvery == 0) {
            LyricsPrefs.Style style = LyricsPrefs.load(app);
            applyStyleIfChanged(style);
            if (style.locked != curLocked) {
                applyLock(style.locked);
            }
        }
        if (!dragging) {
            updateSizeIfNeeded();
        }
    }

    private void updateSizeIfNeeded() {
        if (wm == null || rootView == null || params == null || panel == null) {
            return;
        }
        int newW = panel.getWindowWidthPx();
        boolean changed = false;
        if (newW > 0 && params.width != newW) {
            params.width = newW;
            changed = true;
        }
        int oldX = params.x;
        int oldY = params.y;
        clampToScreen();
        if (changed || params.x != oldX || params.y != oldY) {
            try {
                wm.updateViewLayout(rootView, params);
            } catch (Throwable ignored) {
            }
        }
    }

    private void applyStyleIfChanged(LyricsPrefs.Style s) {
        if (s == null) return;
        String key = LyricsPrefs.visualKey(s);
        if (key.equals(curVisualKey)) {
            return;
        }
        curVisualKey = key;
        curEffect = s.effect;
        if (panel != null) {
            panel.applyStyle(s, s.fontSize);
            updateSizeIfNeeded();
        }
    }

    private void applyLock(boolean locked) {
        curLocked = locked;
        if (rootView == null || params == null) {
            return;
        }
        if (locked) {
            rootView.setOnTouchListener(null);
            params.flags = FLAGS_LOCKED;
        } else {
            rootView.setOnTouchListener(dragListener);
            params.flags = FLAGS_UNLOCKED;
        }
        try {
            if (wm != null && showing) {
                wm.updateViewLayout(rootView, params);
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isContinuousEffect(int effect) {
        return effect == LyricsPrefs.EFFECT_KARAOKE
                || effect == LyricsPrefs.EFFECT_SHIMMER
                || effect == LyricsPrefs.EFFECT_GLOW
                || effect == LyricsPrefs.EFFECT_TYPEWRITER;
    }

    private void clampToScreen() {
        if (params == null) return;
        Point real = realScreenSize();
        int sw = real.x;
        int sh = real.y;
        int w = params.width > 0 ? params.width : (rootView != null && rootView.getWidth() > 0 ? rootView.getWidth() : dp(240));
        int h = rootView != null && rootView.getHeight() > 0 ? rootView.getHeight() : dp(110);
        // Allow moving anywhere across the full physical screen (including across BYD split-screen panes),
        // keeping at least 48dp inside the screen edges so the user can never lose the window.
        int minVisible = dp(48);
        int minX = -Math.max(0, w - minVisible);
        int maxX = Math.max(0, sw - minVisible);
        int minY = 0;
        int maxY = Math.max(0, sh - minVisible);
        params.x = Math.max(minX, Math.min(maxX, params.x));
        params.y = Math.max(minY, Math.min(maxY, params.y));
    }

    private void savePosAsPercent(int x, int y) {
        Point real = realScreenSize();
        int w = params != null && params.width > 0 ? params.width : dp(240);
        int h = rootView != null && rootView.getHeight() > 0 ? rootView.getHeight() : dp(110);
        int availW = real.x - w;
        int availH = real.y - h;
        int xPct = availW <= 0 ? 50 : Math.max(0, Math.min(100, Math.round(x * 100f / availW)));
        int yPct = availH <= 0 ? 75 : Math.max(0, Math.min(100, Math.round(y * 100f / availH)));
        LyricsPrefs.setPos(app, xPct, yPct);
    }

    private static int posFor(int screenDim, int viewDim, int pct) {
        int avail = screenDim - viewDim;
        return avail <= 0 ? 0 : Math.round(avail * pct / 100f);
    }

    /**
     * Returns the full physical display size (ignoring BYD split-screen / multi-window bounds).
     */
    private Point realScreenSize() {
        Point p = new Point();
        try {
            WindowManager mgr = wm != null ? wm : (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
            if (mgr != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    android.graphics.Rect b = mgr.getMaximumWindowMetrics().getBounds();
                    if (b.width() > 0 && b.height() > 0) {
                        p.x = b.width();
                        p.y = b.height();
                        return p;
                    }
                }
                Display d = mgr.getDefaultDisplay();
                if (d != null) {
                    d.getRealSize(p);
                    if (p.x > 0 && p.y > 0) {
                        return p;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        p.x = app.getResources().getDisplayMetrics().widthPixels;
        p.y = app.getResources().getDisplayMetrics().heightPixels;
        return p;
    }

    private int dp(int v) {
        return Math.round(v * app.getResources().getDisplayMetrics().density);
    }
}
