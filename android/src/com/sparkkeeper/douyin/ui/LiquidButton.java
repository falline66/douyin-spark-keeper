package com.sparkkeeper.douyin.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Custom iOS 26 Liquid Glass Pill Button built on FrameLayout (guaranteed crisp rendering across
 * all Android ROMs including ColorOS / MIUI / OneUI) with specular top highlight,
 * spring tactile press squish/rebound, finger-originating ripple wave, and hero breathing glow.
 */
public class LiquidButton extends FrameLayout {
    public enum Style {
        HERO_CORAL,
        CYAN_GLASS,
        EMERALD_GLASS,
        DANGER_GLASS,
        FROSTED_GLASS,
        SUBTLE_GLASS
    }

    private final Style style;
    private final TextView label;
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clipPath = new Path();

    private float rippleX = -1f, rippleY = -1f, rippleR = 0f;
    private int rippleAlpha = 0;
    private float breathPhase = 0f;
    private ValueAnimator breathAnim;

    public LiquidButton(Context ctx, String text, Style style, boolean compact) {
        super(ctx);
        this.style = style;
        setClickable(true);
        setFocusable(true);
        setWillNotDraw(false);

        label = new TextView(ctx);
        label.setText(text);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);

        if (style == Style.HERO_CORAL) {
            label.setTextColor(Color.WHITE);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 13.5f : 15.5f);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            int pv = LiquidGlassHelper.dp(ctx, compact ? 10 : 14);
            int ph = LiquidGlassHelper.dp(ctx, compact ? 16 : 22);
            setPadding(ph, pv, ph, pv);
            startBreathing();
        } else {
            int tc = Color.WHITE;
            if (style == Style.CYAN_GLASS) tc = Color.parseColor("#DCFFFE");
            else if (style == Style.EMERALD_GLASS) tc = Color.parseColor("#E4FFF1");
            else if (style == Style.DANGER_GLASS) tc = Color.parseColor("#FFD4DE");
            else if (style == Style.SUBTLE_GLASS) tc = Color.argb(200, 235, 239, 255);
            label.setTextColor(tc);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 12.2f : 13.2f);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            int pv = LiquidGlassHelper.dp(ctx, compact ? 8 : 11);
            int ph = LiquidGlassHelper.dp(ctx, compact ? 13 : 16);
            setPadding(ph, pv, ph, pv);
        }

        addView(label, new LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ));

        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(LiquidGlassHelper.dpf(ctx, 1.25f));
        ripplePaint.setColor(Color.WHITE);
    }

    public void setText(String text) {
        label.setText(text);
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.45f);
    }

    private void startBreathing() {
        breathAnim = ValueAnimator.ofFloat(0f, 1f);
        breathAnim.setDuration(2200);
        breathAnim.setRepeatMode(ValueAnimator.REVERSE);
        breathAnim.setRepeatCount(ValueAnimator.INFINITE);
        breathAnim.addUpdateListener(a -> {
            breathPhase = (float) a.getAnimatedValue();
            invalidate();
        });
        breathAnim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (breathAnim != null) breathAnim.cancel();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                animate().cancel();
                animate()
                    .scaleX(0.945f)
                    .scaleY(0.945f)
                    .setDuration(105)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
                triggerRipple(event.getX(), event.getY());
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animate().cancel();
                animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(290)
                    .setInterpolator(new OvershootInterpolator(2.3f))
                    .start();
                break;
        }
        return super.onTouchEvent(event);
    }

    private void triggerRipple(float x, float y) {
        rippleX = x;
        rippleY = y;
        float maxR = (float) Math.hypot(getWidth(), getHeight()) * 0.9f;
        ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(420);
        va.setInterpolator(new DecelerateInterpolator(1.8f));
        va.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            rippleR = maxR * t;
            rippleAlpha = (int) ((1f - t) * 90f);
            invalidate();
        });
        va.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float pad = LiquidGlassHelper.dpf(getContext(), 0.7f);
        float rad = h / 2f;
        rect.set(pad, pad, w - pad, h - pad);

        int[] fillColors;
        int rimTop;
        int rimBot;
        switch (style) {
            case HERO_CORAL:
                int c1 = Color.argb(248, 255, (int) (42 + 24 * breathPhase), (int) (85 + 18 * breathPhase));
                int c2 = Color.argb(244, 255, (int) (110 + 22 * breathPhase), 60);
                fillColors = new int[]{c1, c2};
                rimTop = Color.argb(190, 255, 230, 236);
                rimBot = Color.argb(85, 255, 130, 155);
                break;
            case CYAN_GLASS:
                fillColors = new int[]{Color.argb(72, 37, 244, 238), Color.argb(42, 65, 145, 255)};
                rimTop = Color.argb(145, 185, 255, 254);
                rimBot = Color.argb(55, 37, 244, 238);
                break;
            case EMERALD_GLASS:
                fillColors = new int[]{Color.argb(105, 46, 213, 115), Color.argb(62, 22, 165, 110)};
                rimTop = Color.argb(160, 200, 255, 225);
                rimBot = Color.argb(65, 46, 213, 115);
                break;
            case DANGER_GLASS:
                fillColors = new int[]{Color.argb(122, 235, 50, 82), Color.argb(88, 160, 18, 45)};
                rimTop = Color.argb(155, 255, 180, 195);
                rimBot = Color.argb(70, 255, 70, 100);
                break;
            case SUBTLE_GLASS:
                fillColors = new int[]{Color.argb(30, 255, 255, 255), Color.argb(14, 255, 255, 255)};
                rimTop = Color.argb(68, 255, 255, 255);
                rimBot = Color.argb(26, 255, 255, 255);
                break;
            default: // FROSTED_GLASS
                fillColors = new int[]{Color.argb(58, 255, 255, 255), Color.argb(26, 255, 255, 255)};
                rimTop = Color.argb(120, 255, 255, 255);
                rimBot = Color.argb(42, 255, 255, 255);
                break;
        }

        bgPaint.setShader(new LinearGradient(0, 0, w, h, fillColors, null, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, rad, rad, bgPaint);

        // Glossy top liquid reflection band
        sheenPaint.setShader(new LinearGradient(
            0, 0, 0, h * 0.55f,
            new int[]{Color.argb(style == Style.HERO_CORAL ? 68 : 40, 255, 255, 255), Color.TRANSPARENT},
            null,
            Shader.TileMode.CLAMP
        ));
        canvas.drawRoundRect(rect, rad, rad, sheenPaint);

        // Specular rim border
        rimPaint.setShader(new LinearGradient(0, 0, 0, h, new int[]{rimTop, rimBot}, null, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, rad, rad, rimPaint);

        // Finger-originating touch ripple clipped inside pill
        if (rippleAlpha > 0 && rippleX >= 0) {
            int save = canvas.save();
            clipPath.reset();
            clipPath.addRoundRect(rect, rad, rad, Path.Direction.CW);
            canvas.clipPath(clipPath);
            ripplePaint.setAlpha(rippleAlpha);
            canvas.drawCircle(rippleX, rippleY, rippleR, ripplePaint);
            canvas.restoreToCount(save);
        }

        super.onDraw(canvas);
    }
}
