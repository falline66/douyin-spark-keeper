package com.sparkkeeper.douyin.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 100% native 60fps drifting liquid aurora backdrop behind all frosted glass cards.
 */
public class AuroraBackgroundView extends View {
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint orbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float phase = 0f;
    private ValueAnimator animator;

    public AuroraBackgroundView(Context ctx) {
        super(ctx);
        startAnimation();
    }

    private void startAnimation() {
        animator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2.0));
        animator.setDuration(18000);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            phase = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (animator != null && !animator.isRunning()) animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (animator != null) animator.cancel();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Deep obsidian night sky gradient
        bgPaint.setShader(new LinearGradient(
            0, 0, w * 0.4f, h,
            new int[]{Color.parseColor("#111633"), Color.parseColor("#080A16"), Color.parseColor("#05060E")},
            new float[]{0f, 0.52f, 1f},
            Shader.TileMode.CLAMP
        ));
        canvas.drawRect(0, 0, w, h, bgPaint);

        // Orb 1: Douyin Coral Rose (top-left drifting)
        drawOrb(
            canvas,
            w * (0.16f + 0.10f * (float) Math.sin(phase)),
            h * (0.10f + 0.05f * (float) Math.cos(phase * 1.2f)),
            w * 0.62f,
            Color.argb(145, 255, 44, 85),
            Color.argb(38, 255, 118, 56)
        );

        // Orb 2: Liquid Cyan (mid-right drifting)
        drawOrb(
            canvas,
            w * (0.88f + 0.08f * (float) Math.cos(phase * 0.9f)),
            h * (0.34f + 0.07f * (float) Math.sin(phase * 1.1f)),
            w * 0.58f,
            Color.argb(115, 37, 244, 238),
            Color.argb(26, 66, 133, 244)
        );

        // Orb 3: Deep Aurora Violet (bottom-left drifting)
        drawOrb(
            canvas,
            w * (0.30f + 0.12f * (float) Math.cos(phase * 0.8f)),
            h * (0.86f + 0.06f * (float) Math.sin(phase)),
            w * 0.68f,
            Color.argb(128, 124, 92, 255),
            Color.argb(25, 255, 44, 85)
        );

        // Orb 4: Soft Warm Amber accent
        drawOrb(
            canvas,
            w * (0.80f + 0.06f * (float) Math.sin(phase * 1.3f)),
            h * (0.72f + 0.05f * (float) Math.cos(phase)),
            w * 0.42f,
            Color.argb(66, 255, 176, 32),
            Color.argb(0, 255, 176, 32)
        );
    }

    private void drawOrb(Canvas canvas, float cx, float cy, float radius, int centerColor, int midColor) {
        orbPaint.setShader(new RadialGradient(
            cx, cy, Math.max(1f, radius),
            new int[]{centerColor, midColor, Color.TRANSPARENT},
            new float[]{0f, 0.55f, 1f},
            Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(cx, cy, radius, orbPaint);
    }
}
