package com.carlyrics.app.window;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.carlyrics.app.lyrics.LyricsController;
import com.carlyrics.app.lyrics.LyricsLine;
import com.carlyrics.app.lyrics.LyricsPrefs;

import java.util.List;

/**
 * Dual-buffered floating lyrics view supporting 1/2/3/5 lines, configurable width/spacing,
 * two-color text styling, and multiple popular lyric animation effects.
 */
public final class LyricsPanel {
    private final Context ctx;
    private final LinearLayout root;
    private final StrokeTextView titleView;
    private final FrameLayout lyricFrame;
    private final RowSet[] sets;

    private int active = 0;
    private boolean animating = false;
    private int lastIndex = Integer.MIN_VALUE;
    private String lastMetaKey = "";
    private LyricsController.Snapshot pendingSnap;
    private int pendingIndex = Integer.MIN_VALUE;

    private boolean showTitle = true;
    private int lineCount = 3;
    private int widthPct = 55;
    private int lineGapDp = 4;
    private int effect = LyricsPrefs.EFFECT_SLIDE;
    private int currentColorArgb = 0xFFFFFFFF;
    private int otherColorArgb = 0xD994A3B8;
    private int lineTextWidth = 0;
    private String fullCurrentText = "";

    public LyricsPanel(Context context) {
        this.ctx = context;
        this.sets = new RowSet[]{new RowSet(context), new RowSet(context)};

        this.root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int pad = dp(14);
        root.setPadding(pad, pad, pad, pad);

        this.titleView = makeText(false);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = dp(6);
        root.addView(titleView, titleLp);

        this.lyricFrame = new FrameLayout(context);
        root.addView(lyricFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams setLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lyricFrame.addView(sets[0].container, setLp);
        lyricFrame.addView(sets[1].container, setLp);
        sets[1].container.setVisibility(View.GONE);

        applyStyle(new LyricsPrefs.Style(), 26);
    }

    public View getView() {
        return root;
    }

    public int getWindowWidthPx() {
        int realW = realScreenW();
        int desired = Math.round(realW * (widthPct / 100f));
        return Math.max(dp(160), Math.min(realW, desired));
    }

    public void applySnapshot(LyricsController.Snapshot snap, int index) {
        if (snap == null) {
            return;
        }
        String key = safe(snap.title) + "|" + safe(snap.artist);
        if (!key.equals(lastMetaKey) || lastIndex == Integer.MIN_VALUE || index < 0) {
            lastMetaKey = key;
            bindText(activeSet(), snap, index);
            lastIndex = index;
            animating = false;
            pendingSnap = null;
            pendingIndex = Integer.MIN_VALUE;
            resetSets();
            return;
        }
        if (index == lastIndex) {
            bindText(activeSet(), snap, index);
            return;
        }
        if (animating) {
            pendingSnap = snap;
            pendingIndex = index;
            lastIndex = index;
            return;
        }
        startTransition(snap, index);
    }

    /**
     * Frame-by-frame update for continuous effects (karaoke, shimmer, glow, typewriter).
     */
    public void tickEffect(float lineProgress) {
        RowSet curSet = activeSet();
        StrokeTextView tv = curSet.current;
        if (tv == null) {
            return;
        }
        if (effect == LyricsPrefs.EFFECT_KARAOKE) {
            tv.setGlow(false, 0f, 0);
            tv.setKaraoke(lineProgress, currentColorArgb, otherColorArgb);
        } else if (effect == LyricsPrefs.EFFECT_SHIMMER) {
            tv.setGlow(false, 0f, 0);
            float phase = (SystemClock.uptimeMillis() % 2400L) / 2400f;
            tv.setShimmer(phase, currentColorArgb, otherColorArgb);
        } else if (effect == LyricsPrefs.EFFECT_GLOW) {
            tv.setNormalMode();
            float t = (SystemClock.uptimeMillis() % 1800L) / 1800f;
            float wave = 0.5f - 0.5f * (float) Math.cos(t * Math.PI * 2.0);
            float radius = dp(4) + dp(12) * wave;
            tv.setGlow(true, radius, currentColorArgb);
        } else if (effect == LyricsPrefs.EFFECT_TYPEWRITER) {
            tv.setNormalMode();
            tv.setGlow(false, 0f, 0);
            if (!TextUtils.isEmpty(fullCurrentText)) {
                float reveal = Math.min(1f, lineProgress * 1.45f + 0.08f);
                int count = Math.max(1, Math.min(fullCurrentText.length(),
                        Math.round(fullCurrentText.length() * reveal)));
                String sub = fullCurrentText.substring(0, count);
                if (!sub.contentEquals(tv.getText())) {
                    tv.setText(sub);
                }
            }
        } else {
            tv.setNormalMode();
            tv.setGlow(false, 0f, 0);
        }
    }

    public void applyStyle(LyricsPrefs.Style style, int fontSp) {
        LyricsPrefs.Style s = style == null ? new LyricsPrefs.Style() : style;
        this.showTitle = s.showTitle;
        this.lineCount = s.lineCount;
        this.widthPct = s.widthPct;
        this.lineGapDp = s.lineGap;
        this.effect = s.effect;

        int bgAlphaInt = Math.round(s.bgAlpha * 255f / 100f);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(bgAlphaInt, Color.red(s.bgColor), Color.green(s.bgColor), Color.blue(s.bgColor)));
        bg.setCornerRadius(dp(14));
        root.setBackground(bg);

        int mainAlpha = Math.round(s.textAlpha * 255f / 100f);
        int sideAlpha = Math.round(s.otherAlpha * 255f / 100f);
        int titleAlpha = Math.round(sideAlpha * 0.92f);

        currentColorArgb = Color.argb(mainAlpha, Color.red(s.textColor), Color.green(s.textColor), Color.blue(s.textColor));
        otherColorArgb = Color.argb(sideAlpha, Color.red(s.otherColor), Color.green(s.otherColor), Color.blue(s.otherColor));
        int titleColorArgb = Color.argb(titleAlpha, Color.red(s.otherColor), Color.green(s.otherColor), Color.blue(s.otherColor));

        float letterEm = s.letterSpacing / 100f;
        int gapPx = dp(s.lineGap);

        titleView.setTextColor(titleColorArgb);
        titleView.setTextSize(Math.max(10, fontSp - 7));
        titleView.setLetterSpacing(letterEm);
        applyStroke(titleView, s.strokeOn, s.strokeColor);
        applyTitleVisibility();

        int sideSize = Math.max(10, fontSp - 5);
        for (RowSet set : sets) {
            applyLineVisibility(set);
            set.prev2.setTextColor(otherColorArgb);
            set.prev.setTextColor(otherColorArgb);
            set.current.setTextColor(currentColorArgb);
            set.next.setTextColor(otherColorArgb);
            set.next2.setTextColor(otherColorArgb);

            set.prev2.setTextSize(sideSize);
            set.prev.setTextSize(sideSize);
            set.current.setTextSize(fontSp);
            set.next.setTextSize(sideSize);
            set.next2.setTextSize(sideSize);

            for (StrokeTextView tv : set.allViews()) {
                tv.setLetterSpacing(letterEm);
                tv.setLineSpacing(gapPx * 0.5f, 1.0f);
                applyStroke(tv, s.strokeOn, s.strokeColor);
                tv.setNormalMode();
                tv.setGlow(false, 0f, 0);
                ViewGroup.LayoutParams lp = tv.getLayoutParams();
                if (lp instanceof LinearLayout.LayoutParams) {
                    ((LinearLayout.LayoutParams) lp).topMargin = gapPx;
                    tv.setLayoutParams(lp);
                }
            }
        }

        lineTextWidth = Math.max(dp(120), getWindowWidthPx() - dp(28));
        titleView.setMaxWidth(lineTextWidth);
        for (RowSet set : sets) {
            for (StrokeTextView tv : set.allViews()) {
                tv.setMaxWidth(lineTextWidth);
            }
        }
    }

    private void startTransition(final LyricsController.Snapshot snap, final int newIdx) {
        boolean forward = newIdx > lastIndex;
        animating = true;
        int dist = rowHeight();
        final RowSet outSet = sets[active];
        final RowSet inSet = sets[1 - active];
        final int nextActive = 1 - active;

        bindText(inSet, snap, newIdx);
        outSet.container.setVisibility(View.VISIBLE);
        inSet.container.setVisibility(View.VISIBLE);
        outSet.resetAnim();
        inSet.resetAnim();

        final Runnable endAction = new Runnable() {
            @Override
            public void run() {
                LyricsController.Snapshot finalSnap = pendingSnap != null ? pendingSnap : snap;
                int finalIdx = pendingIndex != Integer.MIN_VALUE ? pendingIndex : newIdx;
                pendingSnap = null;
                pendingIndex = Integer.MIN_VALUE;
                if (finalSnap != snap || finalIdx != newIdx) {
                    bindText(inSet, finalSnap, finalIdx);
                }
                outSet.container.setVisibility(View.GONE);
                outSet.resetAnim();
                inSet.resetAnim();
                active = nextActive;
                animating = false;
                lastIndex = finalIdx;
            }
        };

        AccelerateDecelerateInterpolator interp = new AccelerateDecelerateInterpolator();

        if (effect == LyricsPrefs.EFFECT_FADE) {
            outSet.container.setAlpha(1f);
            inSet.container.setAlpha(0f);
            inSet.container.animate().alpha(1f).setDuration(260L).setInterpolator(interp).withEndAction(endAction);
            outSet.container.animate().alpha(0f).setDuration(220L).setInterpolator(interp);
        } else if (effect == LyricsPrefs.EFFECT_BOUNCE) {
            outSet.container.setAlpha(1f);
            inSet.container.setAlpha(0f);
            inSet.container.setTranslationY(forward ? dist * 0.5f : -dist * 0.5f);
            inSet.current.setScaleX(0.84f);
            inSet.current.setScaleY(0.84f);
            inSet.container.animate()
                    .translationY(0f).alpha(1f)
                    .setDuration(260L).setInterpolator(interp)
                    .withEndAction(endAction);
            inSet.current.animate()
                    .scaleX(1f).scaleY(1f)
                    .setDuration(360L).setInterpolator(new OvershootInterpolator(2.2f));
            outSet.container.animate()
                    .translationY(forward ? -dist * 0.5f : dist * 0.5f).alpha(0f)
                    .setDuration(220L).setInterpolator(interp);
        } else if (effect == LyricsPrefs.EFFECT_FLIP) {
            float density = ctx.getResources().getDisplayMetrics().density;
            outSet.container.setCameraDistance(8000f * density);
            inSet.container.setCameraDistance(8000f * density);
            outSet.container.setAlpha(1f);
            outSet.container.setRotationX(0f);
            inSet.container.setAlpha(0f);
            inSet.container.setRotationX(forward ? -75f : 75f);
            inSet.container.animate()
                    .rotationX(0f).alpha(1f)
                    .setDuration(300L).setInterpolator(interp)
                    .withEndAction(endAction);
            outSet.container.animate()
                    .rotationX(forward ? 75f : -75f).alpha(0f)
                    .setDuration(260L).setInterpolator(interp);
        } else {
            // SLIDE (also base transition for KARAOKE, SHIMMER, GLOW, TYPEWRITER)
            outSet.container.setAlpha(1f);
            outSet.container.setTranslationY(0f);
            inSet.container.setAlpha(0f);
            inSet.container.setTranslationY(forward ? dist : -dist);
            inSet.container.animate()
                    .translationY(0f).alpha(1f)
                    .setDuration(240L).setInterpolator(interp)
                    .withEndAction(endAction);
            outSet.container.animate()
                    .translationY(forward ? -dist : dist).alpha(0f)
                    .setDuration(240L).setInterpolator(interp);
        }

        lastIndex = newIdx;
    }

    private void bindText(RowSet set, LyricsController.Snapshot snap, int idx) {
        titleView.setText(joinMeta(snap.title, snap.artist));
        applyTitleVisibility();
        List<LyricsLine> list = snap.lines;
        if (list == null || list.isEmpty()) {
            set.prev2.setText("");
            set.prev.setText("");
            fullCurrentText = TextUtils.isEmpty(snap.title) ? "♪" : "♪ " + snap.title;
            set.current.setText(fullCurrentText);
            set.next.setText("");
            set.next2.setText("");
            return;
        }
        set.prev2.setText(idx - 2 >= 0 ? list.get(idx - 2).text : "");
        set.prev.setText(idx - 1 >= 0 ? list.get(idx - 1).text : "");
        fullCurrentText = idx >= 0 && idx < list.size() ? list.get(idx).text : "♪";
        if (effect != LyricsPrefs.EFFECT_TYPEWRITER) {
            set.current.setText(fullCurrentText);
        } else if (TextUtils.isEmpty(set.current.getText())) {
            set.current.setText(fullCurrentText.isEmpty() ? "" : fullCurrentText.substring(0, 1));
        }
        set.next.setText(idx >= 0 && idx + 1 < list.size() ? list.get(idx + 1).text : "");
        set.next2.setText(idx >= 0 && idx + 2 < list.size() ? list.get(idx + 2).text : "");
    }

    private void resetSets() {
        for (RowSet set : sets) {
            set.resetAnim();
        }
        sets[active].container.setVisibility(View.VISIBLE);
        sets[1 - active].container.setVisibility(View.GONE);
    }

    private void applyLineVisibility(RowSet set) {
        set.prev2.setVisibility(lineCount >= 5 ? View.VISIBLE : View.GONE);
        set.prev.setVisibility(lineCount >= 3 ? View.VISIBLE : View.GONE);
        set.current.setVisibility(View.VISIBLE);
        set.next.setVisibility(lineCount >= 2 ? View.VISIBLE : View.GONE);
        set.next2.setVisibility(lineCount >= 5 ? View.VISIBLE : View.GONE);
    }

    private void applyTitleVisibility() {
        boolean hasText = !titleView.getText().toString().trim().isEmpty();
        titleView.setVisibility(showTitle && hasText ? View.VISIBLE : View.GONE);
    }

    private void applyStroke(StrokeTextView tv, boolean on, int color) {
        if (!on) {
            tv.setStroke(false, 0, 0f);
            int pad = dp(3);
            tv.setPadding(pad, 0, pad, 0);
        } else {
            float w = Math.max(3f, tv.getTextSize() * 0.13f);
            tv.setStroke(true, (color & 0x00FFFFFF) | 0xFF000000, w);
            int pad = ((int) Math.ceil(w / 2f)) + dp(3);
            tv.setPadding(pad, 0, pad, 0);
        }
    }

    private int rowHeight() {
        TextView cur = activeSet().current;
        int h = cur != null ? cur.getHeight() : 0;
        if (h <= 0) {
            float ts = cur != null ? cur.getTextSize() : dp(20);
            h = dp(6) + Math.round(ts * 1.4f);
        }
        return Math.max(h, dp(24));
    }

    private RowSet activeSet() {
        return sets[active];
    }

    private StrokeTextView makeText(boolean bold) {
        StrokeTextView tv = new StrokeTextView(ctx);
        tv.setGravity(Gravity.CENTER);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) {
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return tv;
    }

    private LinearLayout.LayoutParams lineLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(lineGapDp);
        return lp;
    }

    private static String joinMeta(String title, String artist) {
        boolean t = title != null && !title.trim().isEmpty();
        boolean a = artist != null && !artist.trim().isEmpty();
        if (t && a) return title.trim() + " — " + artist.trim();
        if (t) return title.trim();
        return a ? artist.trim() : "";
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private int realScreenW() {
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    int w = wm.getMaximumWindowMetrics().getBounds().width();
                    if (w > 0) return w;
                }
                Display d = wm.getDefaultDisplay();
                if (d != null) {
                    Point p = new Point();
                    d.getRealSize(p);
                    if (p.x > 0) return p.x;
                }
            }
        } catch (Throwable ignored) {
        }
        return ctx.getResources().getDisplayMetrics().widthPixels;
    }

    private int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private final class RowSet {
        final LinearLayout container;
        final StrokeTextView prev2;
        final StrokeTextView prev;
        final StrokeTextView current;
        final StrokeTextView next;
        final StrokeTextView next2;

        RowSet(Context context) {
            container = new LinearLayout(context);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setGravity(Gravity.CENTER_HORIZONTAL);
            prev2 = makeText(false);
            prev = makeText(false);
            current = makeText(true);
            next = makeText(false);
            next2 = makeText(false);
            container.addView(prev2, lineLp());
            container.addView(prev, lineLp());
            container.addView(current, lineLp());
            container.addView(next, lineLp());
            container.addView(next2, lineLp());
        }

        StrokeTextView[] allViews() {
            return new StrokeTextView[]{prev2, prev, current, next, next2};
        }

        void resetAnim() {
            container.animate().cancel();
            container.setTranslationY(0f);
            container.setAlpha(1f);
            container.setRotationX(0f);
            current.animate().cancel();
            current.setScaleX(1f);
            current.setScaleY(1f);
        }
    }
}
