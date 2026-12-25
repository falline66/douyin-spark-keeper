package com.sparkkeeper.douyin.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.OvershootInterpolator;

/** Native iOS-style animated spring pill toggle switch. */
public class LiquidSwitch extends View {
    public interface OnCheckedChangeListener {
        void onCheckedChanged(boolean checked);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private boolean checked = false;
    private float progress = 0f;
    private OnCheckedChangeListener listener;

    public LiquidSwitch(Context ctx) {
        super(ctx);
        setClickable(true);
        setOnClickListener(v -> setChecked(!checked, true));
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener l) {
        this.listener = l;
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean value, boolean notify) {
        if (this.checked == value && !notify) {
            progress = value ? 1f : 0f;
            invalidate();
            return;
        }
        this.checked = value;
        ValueAnimator va = ValueAnimator.ofFloat(progress, value ? 1f : 0f);
        va.setDuration(280);
        va.setInterpolator(new OvershootInterpolator(1.3f));
        va.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        va.start();
        if (notify && listener != null) listener.onCheckedChanged(value);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(
            LiquidGlassHelper.dp(getContext(), 48),
            LiquidGlassHelper.dp(getContext(), 28)
        );
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        rect.set(0, 0, w, h);
        float p = Math.max(0f, Math.min(1f, progress));
        int r = (int) (45 + (46 - 45) * p);
        int g = (int) (50 + (213 - 50) * p);
        int b = (int) (72 + (115 - 72) * p);
        int a = (int) (130 + (245 - 130) * p);
        trackPaint.setColor(Color.argb(a, r, g, b));
        canvas.drawRoundRect(rect, h / 2f, h / 2f, trackPaint);

        float pad = LiquidGlassHelper.dpf(getContext(), 3f);
        float radius = (h - pad * 2f) / 2f;
        float cx = pad + radius + p * (w - pad * 2f - radius * 2f);
        thumbPaint.setColor(Color.WHITE);
        canvas.drawCircle(cx, h / 2f, radius, thumbPaint);
    }
}
