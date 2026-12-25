package com.carlyrics.app.window;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.text.Layout;
import android.text.TextPaint;
import android.widget.TextView;

/**
 * TextView with crisp outer stroke rendering plus optional karaoke progress fill,
 * sweeping dual-color shimmer gradient, and breathing glow shadow.
 */
public final class StrokeTextView extends TextView {
    public static final int MODE_NORMAL = 0;
    public static final int MODE_KARAOKE = 1;
    public static final int MODE_SHIMMER = 2;

    private boolean strokeOn;
    private int strokeColor;
    private float strokeWidth;

    private int fillMode = MODE_NORMAL;
    private float progress = 0f;
    private int primaryColor = 0xFFFFFFFF;
    private int secondaryColor = 0xFF94A3B8;

    private boolean glowOn = false;
    private float glowRadius = 0f;
    private int glowColor = 0xFFFFFFFF;

    public StrokeTextView(Context context) {
        super(context);
    }

    public void setStroke(boolean enabled, int color, float widthPx) {
        this.strokeOn = enabled;
        this.strokeColor = color;
        this.strokeWidth = widthPx;
        TextPaint p = getPaint();
        if (!enabled) {
            p.setStyle(Paint.Style.FILL);
            p.setStrokeWidth(0f);
        }
        invalidate();
    }

    public void setNormalMode() {
        if (fillMode != MODE_NORMAL) {
            fillMode = MODE_NORMAL;
            getPaint().setShader(null);
            invalidate();
        }
    }

    public void setKaraoke(float progress01, int activeColor, int baseColor) {
        this.fillMode = MODE_KARAOKE;
        this.progress = Math.max(0f, Math.min(1f, progress01));
        this.primaryColor = activeColor;
        this.secondaryColor = baseColor;
        getPaint().setShader(null);
        invalidate();
    }

    public void setShimmer(float phase01, int colorA, int colorB) {
        this.fillMode = MODE_SHIMMER;
        this.progress = phase01 - (float) Math.floor(phase01);
        this.primaryColor = colorA;
        this.secondaryColor = colorB;
        invalidate();
    }

    public void setGlow(boolean enabled, float radiusPx, int color) {
        this.glowOn = enabled;
        this.glowRadius = radiusPx;
        this.glowColor = color;
        if (!enabled) {
            getPaint().clearShadowLayer();
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Layout layout = getLayout();
        if (layout == null) {
            super.onDraw(canvas);
            return;
        }
        if (!strokeOn && fillMode == MODE_NORMAL && !glowOn) {
            getPaint().setShader(null);
            super.onDraw(canvas);
            return;
        }

        TextPaint p = getPaint();
        int fillColor = getCurrentTextColor();
        int padLeft = getCompoundPaddingLeft();
        int padTop = getExtendedPaddingTop();

        canvas.save();
        canvas.translate(padLeft, padTop);

        if (strokeOn) {
            p.setShader(null);
            p.clearShadowLayer();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(strokeWidth);
            p.setColor(strokeColor);
            layout.draw(canvas);
        }

        p.setStyle(Paint.Style.FILL);
        p.setStrokeWidth(0f);

        if (glowOn && glowRadius > 0.5f) {
            p.setShadowLayer(glowRadius, 0f, 0f, glowColor);
        } else {
            p.clearShadowLayer();
        }

        if (fillMode == MODE_KARAOKE) {
            p.setShader(null);
            p.setColor(secondaryColor);
            layout.draw(canvas);

            int lineCount = layout.getLineCount();
            float totalTextW = 0f;
            for (int i = 0; i < lineCount; i++) {
                totalTextW += Math.max(0f, layout.getLineRight(i) - layout.getLineLeft(i));
            }
            float targetW = totalTextW * progress;
            float consumed = 0f;
            p.setColor(primaryColor);
            for (int i = 0; i < lineCount; i++) {
                float left = layout.getLineLeft(i);
                float right = layout.getLineRight(i);
                float lineW = Math.max(0f, right - left);
                if (targetW <= consumed) {
                    break;
                }
                float fillW = Math.min(lineW, targetW - consumed);
                int top = layout.getLineTop(i);
                int bottom = layout.getLineBottom(i);
                canvas.save();
                canvas.clipRect(left, top, left + fillW, bottom);
                layout.draw(canvas);
                canvas.restore();
                consumed += lineW;
            }
        } else if (fillMode == MODE_SHIMMER) {
            int w = Math.max(1, layout.getWidth());
            float band = w * 0.45f;
            float center = -band + (w + band * 2f) * progress;
            LinearGradient lg = new LinearGradient(
                    center - band, 0f, center + band, 0f,
                    new int[]{secondaryColor, primaryColor, 0xFFFFFFFF, primaryColor, secondaryColor},
                    new float[]{0f, 0.35f, 0.5f, 0.65f, 1f},
                    Shader.TileMode.CLAMP);
            p.setShader(lg);
            p.setColor(primaryColor);
            layout.draw(canvas);
            p.setShader(null);
        } else {
            p.setShader(null);
            p.setColor(fillColor);
            layout.draw(canvas);
        }

        if (glowOn) {
            p.clearShadowLayer();
        }
        canvas.restore();
    }
}
