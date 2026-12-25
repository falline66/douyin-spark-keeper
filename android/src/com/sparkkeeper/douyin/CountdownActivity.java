package com.sparkkeeper.douyin;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sparkkeeper.douyin.ui.AuroraBackgroundView;
import com.sparkkeeper.douyin.ui.CountdownRingView;
import com.sparkkeeper.douyin.ui.LiquidButton;
import com.sparkkeeper.douyin.ui.LiquidGlassHelper;

/**
 * 100% native iOS 26 Liquid Glass 10-second countdown confirmation Activity (zero WebView).
 */
public class CountdownActivity extends Activity {
    private boolean isPreview = false;
    private ValueAnimator countdownAnim;
    private boolean finished = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        isPreview = getIntent().getBooleanExtra("preview", false);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            );
        }

        AppConfig cfg = AppConfig.load(this);
        int totalSec = Math.max(3, cfg.countdownSec);

        FrameLayout root = new FrameLayout(this);
        root.addView(new AuroraBackgroundView(this), new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        LiquidGlassHelper.LiquidGlassCard card = new LiquidGlassHelper.LiquidGlassCard(this, 30f, false);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = LiquidGlassHelper.dp(this, 24);
        card.setPadding(pad, LiquidGlassHelper.dp(this, 28), pad, pad);

        // Top badge
        TextView badge = new TextView(this);
        badge.setText("●  每日自动续火花提醒");
        badge.setTextColor(Color.parseColor("#D8FFFE"));
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(LiquidGlassHelper.dp(this, 14), LiquidGlassHelper.dp(this, 6),
            LiquidGlassHelper.dp(this, 14), LiquidGlassHelper.dp(this, 6));
        badge.setBackground(LiquidGlassHelper.pillDrawable(
            this, Color.argb(38, 37, 244, 238), Color.argb(82, 37, 244, 238), 999f
        ));
        card.addView(badge);

        // Circular glowing countdown ring
        CountdownRingView ring = new CountdownRingView(this);
        ring.setProgress(1f, totalSec);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        rlp.topMargin = LiquidGlassHelper.dp(this, 20);
        rlp.bottomMargin = LiquidGlassHelper.dp(this, 16);
        card.addView(ring, rlp);

        // Description
        String scope = "whitelist".equals(cfg.sendMode) && !cfg.whitelist.isEmpty()
            ? "指定的 " + cfg.whitelist.size() + " 位好友"
            : "全部有火花好友";
        TextView desc = new TextView(this);
        desc.setText("即将打开抖音为" + scope + "发送收藏第 " + cfg.stickerIndex + " 个表情包，不想发可直接点取消。");
        desc.setTextColor(Color.argb(180, 235, 239, 255));
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(LiquidGlassHelper.dpf(this, 3f), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        dlp.bottomMargin = LiquidGlassHelper.dp(this, 22);
        card.addView(desc, dlp);

        // Primary Hero button
        LiquidButton btnNow = new LiquidButton(this, "🔥  立即开始", LiquidButton.Style.HERO_CORAL, false);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        nlp.bottomMargin = LiquidGlassHelper.dp(this, 10);
        btnNow.setOnClickListener(v -> finishWithChoice("run"));
        card.addView(btnNow, nlp);

        // Secondary Cancel + Open Main row
        LinearLayout subRow = new LinearLayout(this);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        LiquidButton btnCancel = new LiquidButton(this, "取消本次", LiquidButton.Style.FROSTED_GLASS, true);
        LiquidButton btnPanel = new LiquidButton(this, "打开主界面", LiquidButton.Style.SUBTLE_GLASS, true);

        LinearLayout.LayoutParams blp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        blp1.rightMargin = LiquidGlassHelper.dp(this, 10);
        LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btnCancel.setOnClickListener(v -> finishWithChoice("cancel"));
        btnPanel.setOnClickListener(v -> finishWithChoice("panel"));
        subRow.addView(btnCancel, blp1);
        subRow.addView(btnPanel, blp2);
        card.addView(subRow, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        int sw = getResources().getDisplayMetrics().widthPixels;
        int side = LiquidGlassHelper.dp(this, 24);
        int cardW = Math.min(sw - side * 2, LiquidGlassHelper.dp(this, 440));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
            cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        );
        root.addView(card, clp);

        setContentView(root);
        LiquidGlassHelper.animatePageIn(card);

        final int[] lastWhole = {totalSec};
        countdownAnim = ValueAnimator.ofFloat(1f, 0f);
        countdownAnim.setDuration(totalSec * 1000L);
        countdownAnim.setInterpolator(new LinearInterpolator());
        countdownAnim.addUpdateListener(a -> {
            float frac = (float) a.getAnimatedValue();
            int sec = (int) Math.ceil(frac * totalSec);
            ring.setProgress(frac, sec);
            if (sec != lastWhole[0] && sec > 0) {
                lastWhole[0] = sec;
                LiquidGlassHelper.popView(ring);
            }
            if (frac <= 0f) {
                finishWithChoice("run");
            }
        });
        countdownAnim.start();
    }

    private void finishWithChoice(String choice) {
        if (finished) return;
        finished = true;
        if (countdownAnim != null) countdownAnim.cancel();

        if ("run".equals(choice)) {
            SparkAccessibilityService svc = SparkAccessibilityService.getInstance();
            if (svc != null) {
                svc.startMode(isPreview ? "send" : "auto_send");
            } else {
                Intent i = new Intent(this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(i);
            }
        } else if ("panel".equals(choice)) {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (countdownAnim != null) countdownAnim.cancel();
    }
}
