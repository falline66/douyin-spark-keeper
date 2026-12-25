package com.sparkkeeper.douyin;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Sleek translucent floating pill HUD shown at the top of the screen while automating Douyin,
 * giving live progress feedback and a one-tap Emergency Stop button.
 */
public class FloatingHudManager {
    private final Context ctx;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private View hudView;
    private TextView statusTv;

    public FloatingHudManager(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    public void show(final String text, final Runnable onStopClick) {
        mainHandler.post(() -> {
            if (!Settings.canDrawOverlays(ctx)) return;
            try {
                if (hudView != null && statusTv != null) {
                    statusTv.setText(text);
                    return;
                }
                wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                if (wm == null) return;

                LinearLayout root = new LinearLayout(ctx);
                root.setOrientation(LinearLayout.HORIZONTAL);
                root.setGravity(Gravity.CENTER_VERTICAL);
                int padH = dp(14);
                int padV = dp(8);
                root.setPadding(padH, padV, dp(8), padV);

                GradientDrawable bg = new GradientDrawable();
                bg.setColor(Color.argb(225, 16, 20, 36));
                bg.setCornerRadius(dp(999));
                bg.setStroke(dp(1), Color.argb(90, 255, 255, 255));
                root.setBackground(bg);

                statusTv = new TextView(ctx);
                statusTv.setText(text);
                statusTv.setTextColor(Color.WHITE);
                statusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                root.addView(statusTv);

                TextView stopBtn = new TextView(ctx);
                stopBtn.setText("停止");
                stopBtn.setTextColor(Color.WHITE);
                stopBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                stopBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
                GradientDrawable btnBg = new GradientDrawable();
                btnBg.setColor(Color.argb(230, 255, 44, 85));
                btnBg.setCornerRadius(dp(999));
                stopBtn.setBackground(btnBg);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                );
                lp.leftMargin = dp(10);
                stopBtn.setLayoutParams(lp);
                stopBtn.setOnClickListener(v -> {
                    if (onStopClick != null) onStopClick.run();
                });
                root.addView(stopBtn);

                int overlayType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

                WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                );
                params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                params.y = dp(42);

                wm.addView(root, params);
                hudView = root;
            } catch (Exception ignored) {}
        });
    }

    public void update(final String text) {
        mainHandler.post(() -> {
            if (statusTv != null) {
                statusTv.setText(text);
            }
        });
    }

    public void hide() {
        mainHandler.post(() -> {
            if (wm != null && hudView != null) {
                try {
                    wm.removeView(hudView);
                } catch (Exception ignored) {}
            }
            hudView = null;
            statusTv = null;
        });
    }

    private int dp(int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density);
    }
}
