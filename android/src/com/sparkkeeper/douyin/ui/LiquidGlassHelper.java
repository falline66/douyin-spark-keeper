package com.sparkkeeper.douyin.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Shared iOS 26 Liquid Glass styling, specular-rim card container, spring animations, and Dynamic-Island Toast.
 */
public class LiquidGlassHelper {

    public static int dp(Context ctx, float dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    public static float dpf(Context ctx, float dp) {
        return dp * ctx.getResources().getDisplayMetrics().density;
    }

    /** Custom LinearLayout with multi-layer translucent Liquid Glass fill & top specular highlight rim. */
    public static class LiquidGlassCard extends LinearLayout {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint topGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float radius;
        private final boolean strong;

        public LiquidGlassCard(Context ctx) {
            this(ctx, 24f, false);
        }

        public LiquidGlassCard(Context ctx, float radiusDp, boolean strongSheet) {
            super(ctx);
            setOrientation(VERTICAL);
            setWillNotDraw(false);
            this.radius = dpf(ctx, radiusDp);
            this.strong = strongSheet;
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(dpf(ctx, 1.15f));
            topGlowPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float pad = dpf(getContext(), 0.6f);
            rect.set(pad, pad, w - pad, h - pad);

            if (strong) {
                fillPaint.setShader(new LinearGradient(
                    0, 0, w * 0.3f, h,
                    new int[]{Color.argb(238, 30, 35, 58), Color.argb(246, 13, 16, 30)},
                    null,
                    Shader.TileMode.CLAMP
                ));
            } else {
                fillPaint.setShader(new LinearGradient(
                    0, 0, w * 0.35f, h,
                    new int[]{Color.argb(46, 255, 255, 255), Color.argb(22, 180, 195, 255), Color.argb(14, 255, 255, 255)},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP
                ));
            }
            canvas.drawRoundRect(rect, radius, radius, fillPaint);

            // Subtle dark glass backing to keep white text crisp over bright aurora orbs
            if (!strong) {
                topGlowPaint.setShader(null);
                topGlowPaint.setColor(Color.argb(122, 11, 14, 26));
                canvas.drawRoundRect(rect, radius, radius, topGlowPaint);
            }

            // Specular Liquid Glass rim (bright luminous top edge fading to soft translucent bottom)
            rimPaint.setShader(new LinearGradient(
                0, 0, 0, h,
                new int[]{
                    Color.argb(strong ? 115 : 95, 255, 255, 255),
                    Color.argb(42, 255, 255, 255),
                    Color.argb(22, 190, 225, 255)
                },
                new float[]{0f, 0.35f, 1f},
                Shader.TileMode.CLAMP
            ));
            canvas.drawRoundRect(rect, radius, radius, rimPaint);

            super.onDraw(canvas);
        }
    }

    public static GradientDrawable pillDrawable(Context ctx, int fillColor, int strokeColor, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dpf(ctx, radiusDp));
        if (strokeColor != 0) {
            d.setStroke(dp(ctx, 1f), strokeColor);
        }
        return d;
    }

    public static GradientDrawable inputDrawable(Context ctx) {
        return pillDrawable(ctx, Color.argb(150, 7, 10, 22), Color.argb(48, 255, 255, 255), 14f);
    }

    /** Smooth iOS page cross-fade + lift entrance animation. */
    public static void animatePageIn(View view) {
        view.setAlpha(0f);
        view.setTranslationY(dpf(view.getContext(), 16f));
        view.setScaleX(0.975f);
        view.setScaleY(0.975f);
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(320)
            .setInterpolator(new DecelerateInterpolator(2.2f))
            .start();
    }

    /** Pop scale animation when a live counter number ticks up. */
    public static void popView(View view) {
        view.animate().cancel();
        view.setScaleX(1.22f);
        view.setScaleY(1.22f);
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(260)
            .setInterpolator(new OvershootInterpolator(2.0f))
            .start();
    }

    /** Dynamic-Island style floating Liquid Glass Toast pill attached to an overlay FrameLayout. */
    public static class DynamicToast {
        private final LinearLayout pill;
        private final View dot;
        private final TextView tv;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Runnable hideTask;

        public DynamicToast(Context ctx, FrameLayout rootOverlay, int topMarginPx) {
            pill = new LinearLayout(ctx);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 18), dp(ctx, 10));
            pill.setBackground(pillDrawable(ctx, Color.argb(238, 16, 20, 38), Color.argb(72, 255, 255, 255), 999f));
            pill.setElevation(dpf(ctx, 14f));
            pill.setAlpha(0f);
            pill.setTranslationY(-dpf(ctx, 64f));

            dot = new View(ctx);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(ctx, 8), dp(ctx, 8));
            dlp.rightMargin = dp(ctx, 9);
            dot.setLayoutParams(dlp);
            dot.setBackground(pillDrawable(ctx, Color.parseColor("#25F4EE"), 0, 999f));
            pill.addView(dot);

            tv = new TextView(ctx);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tv.setSingleLine(true);
            pill.addView(tv);

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
            );
            lp.topMargin = topMarginPx + dp(ctx, 10);
            rootOverlay.addView(pill, lp);

            hideTask = () -> pill.animate()
                .alpha(0f)
                .translationY(-dpf(ctx, 64f))
                .scaleX(0.9f)
                .scaleY(0.9f)
                .setDuration(260)
                .setInterpolator(new DecelerateInterpolator())
                .start();
        }

        public void show(String msg, int dotColor) {
            handler.removeCallbacks(hideTask);
            tv.setText(msg);
            dot.setBackground(pillDrawable(pill.getContext(), dotColor, 0, 999f));
            pill.animate().cancel();
            pill.setScaleX(0.88f);
            pill.setScaleY(0.88f);
            pill.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(360)
                .setInterpolator(new OvershootInterpolator(1.6f))
                .start();
            handler.postDelayed(hideTask, 2500);
        }
    }
}
