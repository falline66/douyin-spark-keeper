package com.sparkkeeper.douyin.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Native iOS 26 Liquid Glass Segmented Control / Bottom Tab Dock with a spring-gliding frosted glass thumb.
 */
public class LiquidSegmentedBar extends LinearLayout {
    public interface OnSelectListener {
        void onSelect(int index);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF thumbRect = new RectF();

    private final TextView[] labels;
    private int selectedIndex = 0;
    private float animatedPos = 0f;
    private OnSelectListener listener;

    public LiquidSegmentedBar(Context ctx, String[] items, boolean largeDock) {
        super(ctx);
        setOrientation(HORIZONTAL);
        setWillNotDraw(false);
        int pad = LiquidGlassHelper.dp(ctx, 4);
        setPadding(pad, pad, pad, pad);

        trackRimPaint.setStyle(Paint.Style.STROKE);
        trackRimPaint.setStrokeWidth(LiquidGlassHelper.dpf(ctx, 1f));
        thumbRimPaint.setStyle(Paint.Style.STROKE);
        thumbRimPaint.setStrokeWidth(LiquidGlassHelper.dpf(ctx, 1.1f));

        labels = new TextView[items.length];
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextView tv = new TextView(ctx);
            tv.setText(items[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, largeDock ? 13.5f : 12.5f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            int pv = LiquidGlassHelper.dp(ctx, largeDock ? 11 : 8);
            tv.setPadding(LiquidGlassHelper.dp(ctx, 8), pv, LiquidGlassHelper.dp(ctx, 8), pv);
            LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
            tv.setLayoutParams(lp);
            tv.setOnClickListener(v -> setSelectedIndex(idx, true));
            labels[i] = tv;
            addView(tv);
        }
        updateLabelColors();
    }

    public void setOnSelectListener(OnSelectListener l) {
        this.listener = l;
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public void setSelectedIndex(int idx, boolean notify) {
        if (idx < 0 || idx >= labels.length) return;
        boolean changed = idx != selectedIndex;
        selectedIndex = idx;
        updateLabelColors();

        ValueAnimator va = ValueAnimator.ofFloat(animatedPos, idx);
        va.setDuration(360);
        va.setInterpolator(new OvershootInterpolator(1.15f));
        va.addUpdateListener(a -> {
            animatedPos = (float) a.getAnimatedValue();
            invalidate();
        });
        va.start();

        if (notify && changed && listener != null) {
            listener.onSelect(idx);
        }
    }

    private void updateLabelColors() {
        for (int i = 0; i < labels.length; i++) {
            labels[i].setTextColor(i == selectedIndex ? Color.WHITE : Color.argb(155, 235, 239, 255));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float r = h / 2f;
        float stroke = LiquidGlassHelper.dpf(getContext(), 0.6f);
        trackRect.set(stroke, stroke, w - stroke, h - stroke);

        trackPaint.setColor(Color.argb(165, 10, 13, 26));
        canvas.drawRoundRect(trackRect, r, r, trackPaint);

        trackRimPaint.setColor(Color.argb(46, 255, 255, 255));
        canvas.drawRoundRect(trackRect, r, r, trackRimPaint);

        // Sliding liquid glass thumb
        int pad = LiquidGlassHelper.dp(getContext(), 4);
        float segW = (w - pad * 2f) / labels.length;
        float left = pad + animatedPos * segW;
        thumbRect.set(left, pad, left + segW, h - pad);
        float tr = (h - pad * 2f) / 2f;

        thumbPaint.setShader(new LinearGradient(
            left, pad, left, h - pad,
            new int[]{Color.argb(72, 255, 255, 255), Color.argb(30, 255, 255, 255)},
            null,
            Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(thumbRect, tr, tr, thumbPaint);

        thumbRimPaint.setShader(new LinearGradient(
            left, pad, left, h - pad,
            new int[]{Color.argb(110, 255, 255, 255), Color.argb(36, 255, 255, 255)},
            null,
            Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(thumbRect, tr, tr, thumbRimPaint);

        super.onDraw(canvas);
    }
}
