package com.sparkkeeper.douyin.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.View;

/** Native 60fps glowing gradient circular countdown ring for the 10-second confirmation screen. */
public class CountdownRingView extends View {
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint numPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();

    private float fraction = 1f;
    private int secondsLeft = 10;

    public CountdownRingView(Context ctx) {
        super(ctx);
        float stroke = LiquidGlassHelper.dpf(ctx, 10f);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(stroke);
        trackPaint.setColor(Color.argb(34, 255, 255, 255));

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(stroke);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        numPaint.setColor(Color.WHITE);
        numPaint.setTextAlign(Paint.Align.CENTER);
        numPaint.setTextSize(LiquidGlassHelper.dpf(ctx, 46f));
        numPaint.setTypeface(Typeface.DEFAULT_BOLD);

        unitPaint.setColor(Color.argb(170, 235, 239, 255));
        unitPaint.setTextAlign(Paint.Align.CENTER);
        unitPaint.setTextSize(LiquidGlassHelper.dpf(ctx, 12f));
    }

    public void setProgress(float fraction, int secondsLeft) {
        this.fraction = Math.max(0f, Math.min(1f, fraction));
        this.secondsLeft = Math.max(0, secondsLeft);
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int sz = LiquidGlassHelper.dp(getContext(), 172);
        setMeasuredDimension(sz, sz);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        float pad = LiquidGlassHelper.dpf(getContext(), 12f);
        arcRect.set(pad, pad, w - pad, h - pad);

        canvas.drawOval(arcRect, trackPaint);

        arcPaint.setShader(new SweepGradient(
            w / 2f, h / 2f,
            new int[]{Color.parseColor("#FF2C55"), Color.parseColor("#FF8A2B"), Color.parseColor("#25F4EE"), Color.parseColor("#FF2C55")},
            new float[]{0f, 0.35f, 0.72f, 1f}
        ));
        canvas.save();
        canvas.rotate(-90f, w / 2f, h / 2f);
        canvas.drawArc(arcRect, 0f, 360f * fraction, false, arcPaint);
        canvas.restore();

        canvas.drawText(String.valueOf(secondsLeft), w / 2f, h / 2f + LiquidGlassHelper.dpf(getContext(), 10f), numPaint);
        canvas.drawText("秒后自动开始", w / 2f, h / 2f + LiquidGlassHelper.dpf(getContext(), 32f), unitPaint);
    }
}
