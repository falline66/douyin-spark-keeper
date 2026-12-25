package com.sparkkeeper.douyin;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.sparkkeeper.douyin.ui.AuroraBackgroundView;
import com.sparkkeeper.douyin.ui.LiquidButton;
import com.sparkkeeper.douyin.ui.LiquidGlassHelper;
import com.sparkkeeper.douyin.ui.LiquidSegmentedBar;
import com.sparkkeeper.douyin.ui.LiquidSwitch;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 100% Native Android iOS-26 Liquid Glass UI (ZERO WebView, instant launch, smooth 60fps animations).
 */
public class MainActivity extends Activity implements LogBus.Listener {
    private AppConfig cfg;
    private LiquidGlassHelper.DynamicToast toast;

    // Header & status views
    private TextView todayCountTv;
    private TextView permA11yTv, permOverlayTv, permNotifyTv;
    private LiquidButton btnSend, btnStop, btnDryRun, btnFetchFriends, btnInspect;
    private TextView statScannedTv, statMatchedTv, statSentTv;
    private ImageView dashStickerThumbIv;
    private TextView dashStickerBadgeTv;
    private TextView dashStickerTitleTv, dashStickerPosTv;
    private TextView scopeChipTv, dashScopeTitleTv, dashScopeDescTv;
    private View statusDot;
    private TextView statusTextTv;
    private LinearLayout logContainer;
    private ScrollView logScroll;

    // Pages & bottom dock
    private ScrollView pageDashboard;
    private ScrollView pageSettings;
    private LiquidSegmentedBar bottomDock;

    // Settings controls
    private LiquidSegmentedBar scopeSegmented;
    private LinearLayout scopeAllBox, scopeWlBox;
    private LiquidSwitch swWlSparkOnly;
    private EditText etBlacklist, etWhitelist, etMinDelay, etMaxDelay, etStickerIdx, etSchedTime, etCountdown;
    private TextView schedStatusTv;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        cfg = AppConfig.load(this);

        // Edge-to-edge dark status/nav bars
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.parseColor("#070912"));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            w.setDecorFitsSystemWindows(false);
        } else {
            w.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            );
        }

        buildRootUi();

        LogBus.setListener(this);
        if (LogBus.getHistory().isEmpty()) {
            LogBus.log("✨ 欢迎使用抖音续火花助手 · 首次使用请先点上方「无障碍服务」开启权限。");
        }
        rebuildLogLines();
        refreshAllUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        LogBus.setListener(this);
        cfg = AppConfig.load(this);
        refreshAllUi();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        LogBus.setListener(null);
    }

    private int getStatusBarHeight() {
        int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return resId > 0 ? getResources().getDimensionPixelSize(resId) : dp(28);
    }

    private int getNavBarHeight() {
        int resId = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        return resId > 0 ? getResources().getDimensionPixelSize(resId) : dp(16);
    }

    private boolean isWideLandscape() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int wDp = (int) (dm.widthPixels / dm.density);
        return dm.widthPixels > dm.heightPixels && wDp >= 740;
    }

    private int getScreenWidthDp() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return (int) (dm.widthPixels / dm.density);
    }

    private void buildRootUi() {
        FrameLayout rootOverlay = new FrameLayout(this);

        // 1) Animated 60fps Aurora Mesh Backdrop (edge-to-edge on phones & tablets)
        rootOverlay.addView(new AuroraBackgroundView(this), new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));

        int topInset = getStatusBarHeight();
        int botInset = getNavBarHeight();
        int wDp = getScreenWidthDp();
        boolean wide = isWideLandscape();

        // 2) Main Vertical Shell (centered max-width on tablets/landscape, full width on phones)
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setPadding(dp(14), topInset + dp(10), dp(14), botInset + dp(10));

        // --- Header Glass Card ---
        shell.addView(buildHeaderCard(), lpMatchWrap(0, 0, 0, dp(10)));

        // --- Page Host (Dashboard + Settings) ---
        FrameLayout pageHost = new FrameLayout(this);
        pageDashboard = buildDashboardPage();
        pageSettings = buildSettingsPage();
        pageSettings.setVisibility(View.GONE);
        pageHost.addView(pageDashboard, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));
        pageHost.addView(pageSettings, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));
        LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        );
        hostLp.bottomMargin = dp(10);
        shell.addView(pageHost, hostLp);

        // --- Bottom Floating Liquid Glass Tab Dock ---
        bottomDock = new LiquidSegmentedBar(this, new String[]{"🔥  续火花", "⚙️  设置与定时"}, true);
        bottomDock.setOnSelectListener(this::switchTab);
        LinearLayout.LayoutParams dockLp = new LinearLayout.LayoutParams(
            wide ? dp(460) : ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        dockLp.gravity = Gravity.CENTER_HORIZONTAL;
        shell.addView(bottomDock, dockLp);

        int maxShellW = wide ? dp(1020) : (wDp >= 600 ? dp(680) : ViewGroup.LayoutParams.MATCH_PARENT);
        int shellW = maxShellW == ViewGroup.LayoutParams.MATCH_PARENT
            ? ViewGroup.LayoutParams.MATCH_PARENT
            : Math.min(getResources().getDisplayMetrics().widthPixels, maxShellW);
        FrameLayout.LayoutParams shellLp = new FrameLayout.LayoutParams(
            shellW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL
        );
        rootOverlay.addView(shell, shellLp);

        // 3) Dynamic-Island Floating Toast
        toast = new LiquidGlassHelper.DynamicToast(this, rootOverlay, topInset);

        setContentView(rootOverlay);
        LiquidGlassHelper.animatePageIn(shell);
    }

    private View buildHeaderCard() {
        LiquidGlassHelper.LiquidGlassCard header = new LiquidGlassHelper.LiquidGlassCard(this, 22f, false);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(10), dp(14), dp(10));

        // Luminous flame badge
        TextView flameIcon = new TextView(this);
        flameIcon.setText("🔥");
        flameIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        flameIcon.setGravity(Gravity.CENTER);
        flameIcon.setBackground(LiquidGlassHelper.pillDrawable(
            this, Color.argb(66, 255, 44, 85), Color.argb(120, 255, 130, 155), 13f
        ));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(38), dp(38));
        ilp.rightMargin = dp(10);
        header.addView(flameIcon, ilp);

        TextView title = makeText("抖音续火花助手", 16.5f, Color.WHITE, true);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        todayCountTv = makeText("● 今日 0 人", 12f, Color.parseColor("#D4FFFE"), true);
        todayCountTv.setPadding(dp(12), dp(6), dp(12), dp(6));
        todayCountTv.setBackground(LiquidGlassHelper.pillDrawable(
            this, Color.argb(34, 37, 244, 238), Color.argb(85, 37, 244, 238), 999f
        ));
        header.addView(todayCountTv);
        return header;
    }

    private ScrollView buildDashboardPage() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(6));

        // 1) Permission Pills Row
        LinearLayout permRow = new LinearLayout(this);
        permRow.setOrientation(LinearLayout.HORIZONTAL);
        permA11yTv = makePermPill("无障碍服务", v -> openAccessibilitySettings());
        permOverlayTv = makePermPill("悬浮窗权限", v -> openOverlaySettings());
        permNotifyTv = makePermPill("通知权限", v -> requestNotificationPermission());
        permRow.addView(permA11yTv, lpWeight(0, 0, dp(7), 0));
        permRow.addView(permOverlayTv, lpWeight(0, 0, dp(7), 0));
        permRow.addView(permNotifyTv, lpWeight(0, 0, 0, 0));
        col.addView(permRow, lpMatchWrap(0, 0, 0, dp(10)));

        // 2) Hero Action Liquid Glass Card
        LiquidGlassHelper.LiquidGlassCard hero = new LiquidGlassHelper.LiquidGlassCard(this, 24f, false);
        hero.setPadding(dp(15), dp(15), dp(15), dp(15));

        btnSend = new LiquidButton(this, "🔥  立即续火花", LiquidButton.Style.HERO_CORAL, false);
        btnSend.setOnClickListener(v -> triggerMode("send"));
        hero.addView(btnSend, lpMatchWrap(0, 0, 0, dp(10)));

        btnStop = new LiquidButton(this, "⏹  紧急停止", LiquidButton.Style.DANGER_GLASS, false);
        btnStop.setVisibility(View.GONE);
        btnStop.setOnClickListener(v -> {
            SparkAccessibilityService svc = SparkAccessibilityService.getInstance();
            if (svc != null) svc.requestStop();
            toast.show("正在停止任务...", Color.parseColor("#FFB020"));
        });
        hero.addView(btnStop, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout subBtns = new LinearLayout(this);
        subBtns.setOrientation(LinearLayout.HORIZONTAL);
        btnDryRun = new LiquidButton(this, "🧪 演习扫描", LiquidButton.Style.CYAN_GLASS, true);
        btnFetchFriends = new LiquidButton(this, "👥 同步好友", LiquidButton.Style.FROSTED_GLASS, true);
        btnInspect = new LiquidButton(this, "🔍 诊断", LiquidButton.Style.SUBTLE_GLASS, true);
        btnDryRun.setOnClickListener(v -> triggerMode("dry_run"));
        btnFetchFriends.setOnClickListener(v -> triggerMode("fetch_friends"));
        btnInspect.setOnClickListener(v -> triggerMode("inspect"));
        subBtns.addView(btnDryRun, lpWeight(0, 0, dp(7), 0));
        subBtns.addView(btnFetchFriends, lpWeight(0, 0, dp(7), 0));
        subBtns.addView(btnInspect, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        hero.addView(subBtns, lpMatchWrap(0, 0, 0, dp(12)));

        // 3-stat strip
        LinearLayout statsRow = new LinearLayout(this);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        statScannedTv = makeStatPill(statsRow, "已扫描", Color.WHITE, dp(7));
        statMatchedTv = makeStatPill(statsRow, "命中目标", Color.parseColor("#25F4EE"), dp(7));
        statSentTv = makeStatPill(statsRow, "本次已发", Color.parseColor("#FF5B7E"), 0);
        hero.addView(statsRow, lpMatchWrap(0, 0, 0, 0));

        col.addView(hero, lpMatchWrap(0, 0, 0, dp(10)));

        // 3) Quick Card: Favorite Sticker Selector (with live thumbnail preview!)
        LiquidGlassHelper.LiquidGlassCard stkCard = new LiquidGlassHelper.LiquidGlassCard(this, 22f, false);
        stkCard.setOrientation(LinearLayout.HORIZONTAL);
        stkCard.setGravity(Gravity.CENTER_VERTICAL);
        stkCard.setPadding(dp(14), dp(13), dp(14), dp(13));

        FrameLayout thumbBox = new FrameLayout(this);
        thumbBox.setBackground(LiquidGlassHelper.pillDrawable(
            this, Color.argb(36, 255, 255, 255), Color.argb(66, 255, 255, 255), 16f
        ));
        thumbBox.setClipToOutline(true);
        thumbBox.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(16));
            }
        });
        dashStickerThumbIv = new ImageView(this);
        dashStickerThumbIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbBox.addView(dashStickerThumbIv, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));
        dashStickerBadgeTv = makeText("#4", 15f, Color.WHITE, true);
        dashStickerBadgeTv.setGravity(Gravity.CENTER);
        thumbBox.addView(dashStickerBadgeTv, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));
        thumbBox.setOnClickListener(v -> showStickerSlotSheet());
        LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(dp(56), dp(56));
        thumbLp.rightMargin = dp(12);
        stkCard.addView(thumbBox, thumbLp);

        LinearLayout stkLeft = new LinearLayout(this);
        stkLeft.setOrientation(LinearLayout.VERTICAL);
        stkLeft.addView(makeText("自选收藏表情", 11.5f, Color.argb(170, 235, 239, 255), true));
        dashStickerTitleTv = makeText("收藏第 4 个表情", 15f, Color.WHITE, true);
        dashStickerPosTv = makeText("按抖音收藏顺序（自动跳过开头 + 键）", 11f, Color.argb(155, 235, 239, 255), false);
        stkLeft.addView(dashStickerTitleTv, lpMatchWrap(0, dp(3), 0, dp(2)));
        stkLeft.addView(dashStickerPosTv);
        stkCard.addView(stkLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout stkRight = new LinearLayout(this);
        stkRight.setOrientation(LinearLayout.VERTICAL);
        stkRight.setGravity(Gravity.END);

        LinearLayout stepRow = new LinearLayout(this);
        stepRow.setOrientation(LinearLayout.HORIZONTAL);
        LiquidButton btnDec = new LiquidButton(this, "−", LiquidButton.Style.FROSTED_GLASS, true);
        LiquidButton btnInc = new LiquidButton(this, "+", LiquidButton.Style.FROSTED_GLASS, true);
        btnDec.setOnClickListener(v -> stepSticker(-1));
        btnInc.setOnClickListener(v -> stepSticker(1));
        stepRow.addView(btnDec, lpWrap(0, 0, dp(6), 0));
        stepRow.addView(btnInc, lpWrap(0, 0, 0, 0));
        stkRight.addView(stepRow, lpWrap(0, 0, 0, dp(7)));

        LiquidButton btnPickSlot = new LiquidButton(this, "选择表情", LiquidButton.Style.CYAN_GLASS, true);
        btnPickSlot.setOnClickListener(v -> showStickerSlotSheet());
        stkRight.addView(btnPickSlot);
        stkCard.addView(stkRight);
        col.addView(stkCard, lpMatchWrap(0, 0, 0, dp(10)));

        // 4) Quick Card: Target Scope & Friends
        LiquidGlassHelper.LiquidGlassCard scopeCard = new LiquidGlassHelper.LiquidGlassCard(this, 22f, false);
        scopeCard.setOrientation(LinearLayout.HORIZONTAL);
        scopeCard.setGravity(Gravity.CENTER_VERTICAL);
        scopeCard.setPadding(dp(15), dp(14), dp(15), dp(14));

        LinearLayout scLeft = new LinearLayout(this);
        scLeft.setOrientation(LinearLayout.VERTICAL);
        LinearLayout scHead = new LinearLayout(this);
        scHead.setOrientation(LinearLayout.HORIZONTAL);
        scHead.setGravity(Gravity.CENTER_VERTICAL);
        scHead.addView(makeText("发送对象", 11.5f, Color.argb(170, 235, 239, 255), true));
        scopeChipTv = makeText("全部有火花", 10.5f, Color.parseColor("#25F4EE"), true);
        scopeChipTv.setPadding(dp(8), dp(2), dp(8), dp(2));
        scopeChipTv.setBackground(LiquidGlassHelper.pillDrawable(
            this, Color.argb(38, 37, 244, 238), Color.argb(90, 37, 244, 238), 999f
        ));
        scHead.addView(scopeChipTv, lpWrap(dp(8), 0, 0, 0));
        scLeft.addView(scHead);

        dashScopeTitleTv = makeText("全部有火花好友", 15f, Color.WHITE, true);
        dashScopeDescTv = makeText("自动发送给亮着、熄灭、重燃中的全部火花好友", 11.5f, Color.argb(155, 235, 239, 255), false);
        scLeft.addView(dashScopeTitleTv, lpMatchWrap(0, dp(3), 0, dp(2)));
        scLeft.addView(dashScopeDescTv);
        scopeCard.addView(scLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LiquidButton btnPickFriends = new LiquidButton(this, "勾选好友 ›", LiquidButton.Style.CYAN_GLASS, true);
        btnPickFriends.setOnClickListener(v -> showFriendPickerSheet());
        scopeCard.addView(btnPickFriends, lpWrap(dp(10), 0, 0, 0));
        col.addView(scopeCard, lpMatchWrap(0, 0, 0, dp(10)));

        // 5) Live Execution Log Glass Card
        LiquidGlassHelper.LiquidGlassCard logCard = new LiquidGlassHelper.LiquidGlassCard(this, 22f, false);
        logCard.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusDot = new View(this);
        statusDot.setBackground(LiquidGlassHelper.pillDrawable(this, Color.parseColor("#2ED573"), 0, 999f));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dotLp.rightMargin = dp(8);
        statusRow.addView(statusDot, dotLp);
        statusTextTv = makeText("就绪 · 手动触发不限次，发过一次后当天定时跳过", 12f, Color.WHITE, true);
        statusRow.addView(statusTextTv);
        logCard.addView(statusRow, lpMatchWrap(0, 0, 0, dp(8)));

        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        LiquidButton btnClear = new LiquidButton(this, "清空", LiquidButton.Style.SUBTLE_GLASS, true);
        LiquidButton btnReset = new LiquidButton(this, "重置今日记录", LiquidButton.Style.FROSTED_GLASS, true);
        LiquidButton btnCopy = new LiquidButton(this, "复制日志", LiquidButton.Style.CYAN_GLASS, true);
        btnClear.setOnClickListener(v -> { LogBus.clear(); logContainer.removeAllViews(); });
        btnReset.setOnClickListener(v -> {
            int n = AppConfig.clearTodaySent(this);
            LogBus.log("🔄 已清空今日记录（" + n + " 条）");
            refreshAllUi();
            toast.show("已清空今日记录（" + n + " 条）", Color.parseColor("#FFB020"));
        });
        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("spark_logs", LogBus.getHistoryText()));
            toast.show("日志已复制到剪贴板", Color.parseColor("#25F4EE"));
        });
        toolRow.addView(btnClear, lpWrap(0, 0, dp(7), 0));
        toolRow.addView(btnReset, lpWrap(0, 0, dp(7), 0));
        toolRow.addView(btnCopy, lpWrap(0, 0, 0, 0));
        logCard.addView(toolRow, lpMatchWrap(0, 0, 0, dp(8)));

        logScroll = new ScrollView(this);
        logScroll.setBackground(LiquidGlassHelper.pillDrawable(
            this, Color.argb(150, 6, 8, 16), Color.argb(26, 255, 255, 255), 14f
        ));
        logScroll.setPadding(dp(10), dp(8), dp(10), dp(8));
        logContainer = new LinearLayout(this);
        logContainer.setOrientation(LinearLayout.VERTICAL);
        logScroll.addView(logContainer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        logCard.addView(logScroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, isWideLandscape() ? dp(360) : dp(165)
        ));

        if (isWideLandscape()) {
            // 2-Column Tablet Landscape Dashboard: Left controls + Right live log panel
            LinearLayout twoCol = new LinearLayout(this);
            twoCol.setOrientation(LinearLayout.HORIZONTAL);
            twoCol.setPadding(0, 0, 0, dp(6));

            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f);
            leftLp.rightMargin = dp(12);
            twoCol.addView(col, leftLp);

            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f);
            twoCol.addView(logCard, rightLp);

            sv.addView(twoCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ));
        } else {
            col.addView(logCard, lpMatchWrap(0, 0, 0, dp(4)));
            sv.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ));
        }
        return sv;
    }

    private ScrollView buildSettingsPage() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(6));

        // 1) Target Scope Card
        LiquidGlassHelper.LiquidGlassCard scopeCard = new LiquidGlassHelper.LiquidGlassCard(this, 22f, false);
        scopeCard.setPadding(dp(15), dp(14), dp(15), dp(14));
        scopeCard.addView(makeText("发送对象与名单", 14.5f, Color.WHITE, true), lpMatchWrap(0, 0, 0, dp(10)));

        scopeSegmented = new LiquidSegmentedBar(this, new String[]{"全部有火花好友", "仅指定部分好友"}, false);
        scopeSegmented.setOnSelectListener(idx -> {
            cfg.sendMode = idx == 1 ? "whitelist" : "all_spark";
            updateScopePanels(true);
            saveSettingsFromUi(true);
        });
        scopeCard.addView(scopeSegmented, lpMatchWrap(0, 0, 0, dp(10)));

        scopeAllBox = new LinearLayout(this);
        scopeAllBox.setOrientation(LinearLayout.VERTICAL);
        scopeAllBox.addView(makeText("排除黑名单（逗号分隔，留空不排除）", 11.5f, Color.argb(165, 235, 239, 255), false),
            lpMatchWrap(0, 0, 0, dp(5)));
        etBlacklist = makeInput("例如：张三, 某工作群", InputType.TYPE_CLASS_TEXT);
        scopeAllBox.addView(etBlacklist);
        scopeCard.addView(scopeAllBox);

        scopeWlBox = new LinearLayout(this);
        scopeWlBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout swRow = new LinearLayout(this);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        swRow.setGravity(Gravity.CENTER_VERTICAL);
        swRow.addView(makeText("仅在有火花时发送", 13f, Color.WHITE, false),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        swWlSparkOnly = new LiquidSwitch(this);
        swWlSparkOnly.setOnCheckedChangeListener(ck -> saveSettingsFromUi(true));
        swRow.addView(swWlSparkOnly);
        scopeWlBox.addView(swRow, lpMatchWrap(0, 0, 0, dp(10)));

        scopeWlBox.addView(makeText("指定发送好友（逗号分隔或点按钮勾选）", 11.5f, Color.argb(165, 235, 239, 255), false),
            lpMatchWrap(0, 0, 0, dp(5)));
        LinearLayout wlInputRow = new LinearLayout(this);
        wlInputRow.setOrientation(LinearLayout.HORIZONTAL);
        wlInputRow.setGravity(Gravity.CENTER_VERTICAL);
        etWhitelist = makeInput("张三, 李四", InputType.TYPE_CLASS_TEXT);
        wlInputRow.addView(etWhitelist, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LiquidButton btnPickWl = new LiquidButton(this, "勾选", LiquidButton.Style.CYAN_GLASS, true);
        btnPickWl.setOnClickListener(v -> showFriendPickerSheet());
        wlInputRow.addView(btnPickWl, lpWrap(dp(8), 0, 0, 0));
        scopeWlBox.addView(wlInputRow);
        scopeCard.addView(scopeWlBox);
        col.addView(scopeCard, lpMatchWrap(0, 0, 0, dp(10)));

        // 2) Speed & Sticker Index Card
        LiquidGlassHelper.LiquidGlassCard speedCard = new LiquidGlassHelper.LiquidGlassCard(this, 22f, false);
        speedCard.setPadding(dp(15), dp(14), dp(15), dp(14));
        speedCard.addView(makeText("发送间隔与收藏表情", 14.5f, Color.WHITE, true), lpMatchWrap(0, 0, 0, dp(8)));

        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LiquidButton pFast = new LiquidButton(this, "⚡ 极速 0.5~1s", LiquidButton.Style.FROSTED_GLASS, true);
        LiquidButton pRec = new LiquidButton(this, "🛡️ 推荐 1.2~2.2s", LiquidButton.Style.CYAN_GLASS, true);
        LiquidButton pSafe = new LiquidButton(this, "🐢 保守 2.5~4.5s", LiquidButton.Style.SUBTLE_GLASS, true);
        pFast.setOnClickListener(v -> applyPreset("0.5", "1.0"));
        pRec.setOnClickListener(v -> applyPreset("1.2", "2.2"));
        pSafe.setOnClickListener(v -> applyPreset("2.5", "4.5"));
        presetRow.addView(pFast, lpWeight(0, 0, dp(6), 0));
        presetRow.addView(pRec, lpWeight(0, 0, dp(6), 0));
        presetRow.addView(pSafe, lpWeight(0, 0, 0, 0));
        speedCard.addView(presetRow, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout numRow = new LinearLayout(this);
        numRow.setOrientation(LinearLayout.HORIZONTAL);
        etMinDelay = makeInput("1.2", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        etMaxDelay = makeInput("2.2", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        etStickerIdx = makeInput("4", InputType.TYPE_CLASS_NUMBER);
        etMinDelay.setGravity(Gravity.CENTER);
        etMaxDelay.setGravity(Gravity.CENTER);
        etStickerIdx.setGravity(Gravity.CENTER);

        numRow.addView(wrapLabeled("最小间隔(秒)", etMinDelay), lpWeight(0, 0, dp(8), 0));
        numRow.addView(wrapLabeled("最大间隔(秒)", etMaxDelay), lpWeight(0, 0, dp(8), 0));
        numRow.addView(wrapLabeled("收藏第几个", etStickerIdx), lpWeight(0, 0, 0, 0));
        speedCard.addView(numRow);
        col.addView(speedCard, lpMatchWrap(0, 0, 0, dp(10)));

        // 3) Daily Schedule Card
        LiquidGlassHelper.LiquidGlassCard schedCard = new LiquidGlassHelper.LiquidGlassCard(this, 22f, false);
        schedCard.setPadding(dp(15), dp(14), dp(15), dp(14));
        schedCard.addView(makeText("每日定时自动提醒", 14.5f, Color.WHITE, true), lpMatchWrap(0, 0, 0, dp(4)));
        schedStatusTv = makeText("当前未开启每日定时", 12f, Color.parseColor("#FFB020"), false);
        schedCard.addView(schedStatusTv, lpMatchWrap(0, 0, 0, dp(10)));

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        etSchedTime = makeInput("00:01", InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        etCountdown = makeInput("10", InputType.TYPE_CLASS_NUMBER);
        etSchedTime.setGravity(Gravity.CENTER);
        etCountdown.setGravity(Gravity.CENTER);
        timeRow.addView(wrapLabeled("每日触发时间 (HH:MM)", etSchedTime), lpWeight(0, 0, dp(10), 0));
        timeRow.addView(wrapLabeled("确认倒计时(秒)", etCountdown), lpWeight(0, 0, 0, 0));
        schedCard.addView(timeRow, lpMatchWrap(0, 0, 0, dp(12)));

        LinearLayout schedBtn1 = new LinearLayout(this);
        schedBtn1.setOrientation(LinearLayout.HORIZONTAL);
        LiquidButton btnEnableSched = new LiquidButton(this, "⏰ 开启 / 更新定时", LiquidButton.Style.EMERALD_GLASS, true);
        LiquidButton btnRemoveSched = new LiquidButton(this, "关闭定时", LiquidButton.Style.SUBTLE_GLASS, true);
        btnEnableSched.setOnClickListener(v -> {
            if (!saveSettingsFromUi(true)) return;
            cfg.scheduleEnabled = true;
            cfg.save(this);
            String msg = ScheduleManager.scheduleDaily(this, cfg.scheduleTime);
            LogBus.log("⏰ " + msg);
            refreshAllUi();
            toast.show(msg, Color.parseColor("#2ED573"));
        });
        btnRemoveSched.setOnClickListener(v -> {
            cfg.scheduleEnabled = false;
            cfg.save(this);
            ScheduleManager.cancelDaily(this);
            LogBus.log("🗑️ 已关闭每日定时提醒");
            refreshAllUi();
            toast.show("已关闭每日定时", Color.parseColor("#FFB020"));
        });
        schedBtn1.addView(btnEnableSched, lpWeight(0, 0, dp(8), 0));
        schedBtn1.addView(btnRemoveSched, lpWeight(0, 0, 0, 0));
        schedCard.addView(schedBtn1, lpMatchWrap(0, 0, 0, dp(8)));

        LinearLayout schedBtn2 = new LinearLayout(this);
        schedBtn2.setOrientation(LinearLayout.HORIZONTAL);
        LiquidButton btnPreviewCd = new LiquidButton(this, "⏱️ 预览 10 秒倒计时", LiquidButton.Style.FROSTED_GLASS, true);
        LiquidButton btnSaveAll = new LiquidButton(this, "💾 保存全部设置", LiquidButton.Style.HERO_CORAL, true);
        btnPreviewCd.setOnClickListener(v -> {
            if (!saveSettingsFromUi(true)) return;
            Intent i = new Intent(this, CountdownActivity.class);
            i.putExtra("preview", true);
            startActivity(i);
        });
        btnSaveAll.setOnClickListener(v -> saveSettingsFromUi(false));
        schedBtn2.addView(btnPreviewCd, lpWeight(0, 0, dp(8), 0));
        schedBtn2.addView(btnSaveAll, lpWeight(0, 0, 0, 0));
        schedCard.addView(schedBtn2);
        col.addView(schedCard, lpMatchWrap(0, 0, 0, dp(4)));

        sv.addView(col, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        return sv;
    }

    private void switchTab(int index) {
        if (index == 0) {
            pageSettings.setVisibility(View.GONE);
            pageDashboard.setVisibility(View.VISIBLE);
            LiquidGlassHelper.animatePageIn(pageDashboard);
        } else {
            pageDashboard.setVisibility(View.GONE);
            pageSettings.setVisibility(View.VISIBLE);
            LiquidGlassHelper.animatePageIn(pageSettings);
        }
    }

    private void updateScopePanels(boolean animate) {
        boolean isWl = "whitelist".equals(cfg.sendMode);
        scopeAllBox.setVisibility(isWl ? View.GONE : View.VISIBLE);
        scopeWlBox.setVisibility(isWl ? View.VISIBLE : View.GONE);
        if (animate) {
            LiquidGlassHelper.animatePageIn(isWl ? scopeWlBox : scopeAllBox);
        }
    }

    private void applyPreset(String minS, String maxS) {
        etMinDelay.setText(minS);
        etMaxDelay.setText(maxS);
        saveSettingsFromUi(true);
        toast.show("间隔已设为 " + minS + "~" + maxS + " 秒", Color.parseColor("#25F4EE"));
    }

    private void stepSticker(int delta) {
        cfg.stickerIndex = Math.max(1, cfg.stickerIndex + delta);
        cfg.save(this);
        etStickerIdx.setText(String.valueOf(cfg.stickerIndex));
        refreshAllUi();
        toast.show("已切换为收藏第 " + cfg.stickerIndex + " 个表情", Color.parseColor("#25F4EE"));
    }

    private boolean saveSettingsFromUi(boolean silent) {
        try {
            int idx = Integer.parseInt(etStickerIdx.getText().toString().trim());
            double minD = Double.parseDouble(etMinDelay.getText().toString().trim());
            double maxD = Double.parseDouble(etMaxDelay.getText().toString().trim());
            int cd = Integer.parseInt(etCountdown.getText().toString().trim());
            String sched = etSchedTime.getText().toString().trim();
            String[] p = sched.split(":");
            if (p.length != 2) throw new IllegalArgumentException("定时时间格式应为 HH:MM");
            int hh = Integer.parseInt(p[0]);
            int mm = Integer.parseInt(p[1]);
            if (hh < 0 || hh > 23 || mm < 0 || mm > 59) throw new IllegalArgumentException("时间超出范围");
            if (idx < 1) throw new IllegalArgumentException("收藏表情序号必须 >= 1");
            if (minD < 0 || maxD < minD) throw new IllegalArgumentException("发送间隔需满足 0 <= 最小 <= 最大");
            if (cd < 3) throw new IllegalArgumentException("倒计时不能小于 3 秒");

            cfg.stickerIndex = idx;
            cfg.sendMode = scopeSegmented.getSelectedIndex() == 1 ? "whitelist" : "all_spark";
            cfg.whitelistRequireSpark = swWlSparkOnly.isChecked();
            cfg.minDelaySec = minD;
            cfg.maxDelaySec = maxD;
            cfg.countdownSec = cd;
            cfg.scheduleTime = String.format("%02d:%02d", hh, mm);
            cfg.blacklist = AppConfig.splitNames(etBlacklist.getText().toString());
            cfg.whitelist = AppConfig.splitNames(etWhitelist.getText().toString());
            cfg.save(this);
            refreshAllUi();
            if (!silent) toast.show("设置已保存", Color.parseColor("#2ED573"));
            return true;
        } catch (Exception e) {
            toast.show("参数错误：" + e.getMessage(), Color.parseColor("#FF5B7E"));
            return false;
        }
    }

    private void triggerMode(String mode) {
        if (!saveSettingsFromUi(true)) return;
        SparkAccessibilityService svc = SparkAccessibilityService.getInstance();
        if (svc == null) {
            toast.show("请先点顶部「无障碍服务」开启权限", Color.parseColor("#FF5B7E"));
            openAccessibilitySettings();
            return;
        }
        if (!svc.startMode(mode)) {
            toast.show("当前已有任务正在运行", Color.parseColor("#FFB020"));
            return;
        }
        statScannedTv.setText("0");
        statMatchedTv.setText("0");
        statSentTv.setText("0");
        setRunningState(true, "正在切换到抖音执行...");
    }

    private void refreshAllUi() {
        int todayCnt = AppConfig.getTodaySentSet(this).size();
        todayCountTv.setText("● 今日 " + todayCnt + " 人");

        boolean a11yOk = SparkAccessibilityService.isServiceConnected();
        boolean overlayOk = Settings.canDrawOverlays(this);
        boolean notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
            || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;

        stylePermPill(permA11yTv, "无障碍服务", a11yOk, true);
        stylePermPill(permOverlayTv, "悬浮窗权限", overlayOk, false);
        stylePermPill(permNotifyTv, "通知权限", notifOk, false);

        int idx = Math.max(1, cfg.stickerIndex);
        int syncedCount = AppConfig.loadStickerCount(this);
        dashStickerTitleTv.setText("收藏第 " + idx + " 个表情");
        dashStickerPosTv.setText(syncedCount > 0
            ? "按抖音收藏顺序 · 已同步 " + syncedCount + " 个"
            : "按抖音收藏顺序（自动跳过开头 + 键）");

        File thumbFile = AppConfig.getStickerThumbFile(this, idx);
        if (thumbFile.exists()) {
            Bitmap bmp = BitmapFactory.decodeFile(thumbFile.getAbsolutePath());
            if (bmp != null) {
                dashStickerThumbIv.setImageBitmap(bmp);
                dashStickerThumbIv.setVisibility(View.VISIBLE);
                dashStickerBadgeTv.setVisibility(View.GONE);
            } else {
                dashStickerThumbIv.setVisibility(View.GONE);
                dashStickerBadgeTv.setVisibility(View.VISIBLE);
                dashStickerBadgeTv.setText("#" + idx);
            }
        } else {
            dashStickerThumbIv.setVisibility(View.GONE);
            dashStickerBadgeTv.setVisibility(View.VISIBLE);
            dashStickerBadgeTv.setText("#" + idx);
        }

        boolean isWl = "whitelist".equals(cfg.sendMode);
        if (isWl) {
            scopeChipTv.setText(cfg.whitelistRequireSpark ? "指定·需火花" : "指定·必发");
            scopeChipTv.setTextColor(Color.parseColor("#FF9EB2"));
            scopeChipTv.setBackground(LiquidGlassHelper.pillDrawable(
                this, Color.argb(46, 255, 44, 85), Color.argb(105, 255, 95, 130), 999f
            ));
            dashScopeTitleTv.setText(cfg.whitelist.isEmpty() ? "尚未选择指定好友" : "仅指定 " + cfg.whitelist.size() + " 位好友");
            if (cfg.whitelist.isEmpty()) {
                dashScopeDescTv.setText("点右侧「勾选好友」添加目标好友");
            } else {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < Math.min(4, cfg.whitelist.size()); i++) {
                    if (i > 0) sb.append("、");
                    sb.append(cfg.whitelist.get(i));
                }
                if (cfg.whitelist.size() > 4) sb.append(" 等");
                dashScopeDescTv.setText(sb.toString());
            }
        } else {
            scopeChipTv.setText("全部有火花");
            scopeChipTv.setTextColor(Color.parseColor("#25F4EE"));
            scopeChipTv.setBackground(LiquidGlassHelper.pillDrawable(
                this, Color.argb(38, 37, 244, 238), Color.argb(90, 37, 244, 238), 999f
            ));
            dashScopeTitleTv.setText("全部有火花好友");
            dashScopeDescTv.setText(cfg.blacklist.isEmpty()
                ? "自动发给亮着、熄灭、重燃中的全部火花好友"
                : "已排除黑名单 " + cfg.blacklist.size() + " 人");
        }

        scopeSegmented.setSelectedIndex(isWl ? 1 : 0, false);
        updateScopePanels(false);
        swWlSparkOnly.setChecked(cfg.whitelistRequireSpark, false);
        etBlacklist.setText(joinComma(cfg.blacklist));
        etWhitelist.setText(joinComma(cfg.whitelist));
        etMinDelay.setText(String.valueOf(cfg.minDelaySec));
        etMaxDelay.setText(String.valueOf(cfg.maxDelaySec));
        etStickerIdx.setText(String.valueOf(cfg.stickerIndex));
        etSchedTime.setText(cfg.scheduleTime);
        etCountdown.setText(String.valueOf(cfg.countdownSec));

        if (cfg.scheduleEnabled) {
            schedStatusTv.setText("已开启 · 每天 " + cfg.scheduleTime + " 弹出 " + cfg.countdownSec + " 秒倒计时提醒");
            schedStatusTv.setTextColor(Color.parseColor("#7AF5B0"));
        } else {
            schedStatusTv.setText("当前未开启每日定时提醒");
            schedStatusTv.setTextColor(Color.parseColor("#FFB020"));
        }

        setRunningState(SparkAccessibilityService.isTaskRunning(), null);
    }

    private void setRunningState(boolean running, String msg) {
        btnSend.setEnabled(!running);
        btnDryRun.setEnabled(!running);
        btnFetchFriends.setEnabled(!running);
        btnInspect.setEnabled(!running);
        btnSend.setText(running ? "⏳  正在自动执行..." : "🔥  立即续火花");
        btnStop.setVisibility(running ? View.VISIBLE : View.GONE);
        statusDot.setBackground(LiquidGlassHelper.pillDrawable(
            this, Color.parseColor(running ? "#25F4EE" : "#2ED573"), 0, 999f
        ));
        if (msg != null) statusTextTv.setText(msg);
    }

    // ==================== LIQUID GLASS BOTTOM SHEET 1: VISUAL STICKER PICKER ====================
    private void showStickerSlotSheet() {
        Dialog dialog = createBottomSheetDialog();
        LiquidGlassHelper.LiquidGlassCard sheet = new LiquidGlassHelper.LiquidGlassCard(this, 28f, true);
        sheet.setPadding(dp(16), dp(12), dp(16), dp(20));

        final int syncedCount = AppConfig.loadStickerCount(this);
        final int wDp = getScreenWidthDp();
        final int cols = isWideLandscape() ? 8 : (wDp >= 560 ? 6 : 4);
        final int[] shownSlots = { Math.max(syncedCount > 0 ? syncedCount : 48, Math.max(cfg.stickerIndex + cols, 24)) };

        sheet.addView(makeSheetHandle());
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(makeText("选择收藏表情包", 16f, Color.WHITE, true));
        titles.addView(makeText(
            syncedCount > 0
                ? "已同步 " + syncedCount + " 个收藏表情 · 按抖音收藏先后顺序排列"
                : "按抖音 ❤️ 收藏先后顺序排列（已自动跳过开头 + 键，多设备通用）",
            11f, Color.argb(170, 235, 239, 255), false
        ));
        head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LiquidButton syncBtn = new LiquidButton(this, "🔄 同步预览", LiquidButton.Style.CYAN_GLASS, true);
        syncBtn.setOnClickListener(v -> {
            dialog.dismiss();
            triggerMode("fetch_stickers");
        });
        head.addView(syncBtn, lpWrap(dp(6), 0, dp(6), 0));

        LiquidButton closeBtn = new LiquidButton(this, "关闭", LiquidButton.Style.SUBTLE_GLASS, true);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        head.addView(closeBtn);
        sheet.addView(head, lpMatchWrap(0, dp(6), 0, dp(12)));

        ScrollView sv = new ScrollView(this);
        LinearLayout gridCol = new LinearLayout(this);
        gridCol.setOrientation(LinearLayout.VERTICAL);

        final Runnable[] renderGridRef = new Runnable[1];
        renderGridRef[0] = () -> {
            gridCol.removeAllViews();
            int total = shownSlots[0];
            int totalRows = (total + cols - 1) / cols;

            for (int r = 0; r < totalRows; r++) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int c = 0; c < cols; c++) {
                    final int num = r * cols + c + 1;
                    if (num > total) {
                        View spacer = new View(this);
                        row.addView(spacer, lpWeight(0, 0, c < cols - 1 ? dp(8) : 0, 0));
                        continue;
                    }

                    FrameLayout tile = new FrameLayout(this);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, dp(80), 1f);
                    if (c < cols - 1) tlp.rightMargin = dp(8);

                    boolean sel = num == cfg.stickerIndex;
                    File thumbFile = AppConfig.getStickerThumbFile(this, num);
                    Bitmap bmp = thumbFile.exists() ? BitmapFactory.decodeFile(thumbFile.getAbsolutePath()) : null;

                    tile.setBackground(LiquidGlassHelper.pillDrawable(
                        this,
                        sel ? Color.argb(78, 255, 44, 85) : Color.argb(24, 255, 255, 255),
                        sel ? Color.argb(235, 255, 95, 130) : Color.argb(40, 255, 255, 255),
                        16f
                    ));

                    if (bmp != null) {
                        ImageView iv = new ImageView(this);
                        iv.setImageBitmap(bmp);
                        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        iv.setClipToOutline(true);
                        iv.setOutlineProvider(new ViewOutlineProvider() {
                            @Override public void getOutline(View view, Outline outline) {
                                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(13));
                            }
                        });
                        FrameLayout.LayoutParams ivLp = new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                        );
                        int inset = dp(sel ? 3 : 2);
                        ivLp.setMargins(inset, inset, inset, inset);
                        tile.addView(iv, ivLp);

                        TextView badge = makeText((sel ? "✓ " : "") + "#" + num, 10f, Color.WHITE, true);
                        badge.setPadding(dp(5), dp(1), dp(5), dp(1));
                        badge.setBackground(LiquidGlassHelper.pillDrawable(
                            this,
                            sel ? Color.argb(225, 255, 44, 85) : Color.argb(168, 8, 12, 24),
                            sel ? Color.argb(220, 255, 160, 180) : Color.argb(55, 255, 255, 255),
                            8f
                        ));
                        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM | Gravity.END
                        );
                        blp.setMargins(0, 0, dp(4), dp(4));
                        tile.addView(badge, blp);
                    } else {
                        LinearLayout fallbackCol = new LinearLayout(this);
                        fallbackCol.setOrientation(LinearLayout.VERTICAL);
                        fallbackCol.setGravity(Gravity.CENTER);
                        fallbackCol.addView(makeText((sel ? "✓ " : "") + "#" + num, 15.5f, Color.WHITE, true));
                        fallbackCol.addView(makeText("收藏第" + num + "个", 9.5f, Color.argb(160, 235, 239, 255), false));
                        tile.addView(fallbackCol, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                        ));
                    }

                    tile.setOnClickListener(v -> {
                        cfg.stickerIndex = num;
                        cfg.save(this);
                        refreshAllUi();
                        dialog.dismiss();
                        toast.show("已选择收藏第 " + num + " 个表情", Color.parseColor("#2ED573"));
                    });
                    row.addView(tile, tlp);
                }
                gridCol.addView(row, lpMatchWrap(0, 0, 0, dp(8)));
            }

            // Expand button so users are never capped at 24/48 slots
            LiquidButton moreBtn = new LiquidButton(
                this, "展开更多序号（当前 1 ~ " + shownSlots[0] + "）", LiquidButton.Style.FROSTED_GLASS, true
            );
            moreBtn.setOnClickListener(v -> {
                shownSlots[0] += 32;
                renderGridRef[0].run();
            });
            gridCol.addView(moreBtn, lpMatchWrap(0, dp(4), 0, dp(4)));
        };

        renderGridRef[0].run();
        sv.addView(gridCol);
        int sheetListH = isWideLandscape() ? dp(340) : dp(400);
        sheet.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sheetListH));

        showSheetDialog(dialog, sheet);
    }

    // ==================== LIQUID GLASS BOTTOM SHEET 2: FRIEND PICKER ====================
    private void showFriendPickerSheet() {
        Dialog dialog = createBottomSheetDialog();
        LiquidGlassHelper.LiquidGlassCard sheet = new LiquidGlassHelper.LiquidGlassCard(this, 28f, true);
        sheet.setPadding(dp(16), dp(12), dp(16), dp(18));

        final Set<String> picked = new HashSet<>(AppConfig.splitNames(etWhitelist.getText().toString()));
        final JSONArray cached = AppConfig.loadFriendsCache(this);

        sheet.addView(makeSheetHandle());
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(makeText("勾选指定发送好友", 16f, Color.WHITE, true));
        titles.addView(makeText("带 🔥 标志的有火花好友排在最前面", 11.5f, Color.argb(165, 235, 239, 255), false));
        head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LiquidButton syncBtn = new LiquidButton(this, "🔄 扫描抖音好友", LiquidButton.Style.CYAN_GLASS, true);
        syncBtn.setOnClickListener(v -> {
            dialog.dismiss();
            triggerMode("fetch_friends");
        });
        head.addView(syncBtn);
        sheet.addView(head, lpMatchWrap(0, dp(6), 0, dp(10)));

        // Search + quick pills
        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        toolRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText etSearch = makeInput("搜索好友昵称...", InputType.TYPE_CLASS_TEXT);
        toolRow.addView(etSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LiquidButton btnAllSpark = new LiquidButton(this, "全选火花", LiquidButton.Style.FROSTED_GLASS, true);
        LiquidButton btnClr = new LiquidButton(this, "清空", LiquidButton.Style.SUBTLE_GLASS, true);
        toolRow.addView(btnAllSpark, lpWrap(dp(6), 0, dp(6), 0));
        toolRow.addView(btnClr, lpWrap(0, 0, 0, 0));
        sheet.addView(toolRow, lpMatchWrap(0, 0, 0, dp(10)));

        ScrollView listScroll = new ScrollView(this);
        LinearLayout listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(listCol);
        sheet.addView(listScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(330)));

        TextView countTv = makeText("已选 " + picked.size() + " 位好友", 13f, Color.parseColor("#25F4EE"), true);

        Runnable renderList = () -> {
            listCol.removeAllViews();
            String kw = etSearch.getText().toString().trim().toLowerCase();
            Set<String> inCache = new HashSet<>();
            List<JSONObject> rows = new ArrayList<>();
            for (int i = 0; i < cached.length(); i++) {
                JSONObject o = cached.optJSONObject(i);
                if (o != null) {
                    inCache.add(o.optString("name"));
                    rows.add(o);
                }
            }
            for (String s : picked) {
                if (!inCache.contains(s)) {
                    try {
                        JSONObject custom = new JSONObject();
                        custom.put("name", s);
                        custom.put("hasSpark", false);
                        rows.add(0, custom);
                    } catch (Exception ignored) {}
                }
            }
            int shown = 0;
            for (JSONObject item : rows) {
                String name = item.optString("name", "");
                if (name.isEmpty()) continue;
                if (!kw.isEmpty() && !name.toLowerCase().contains(kw)) continue;
                shown++;
                boolean hasSpark = item.optBoolean("hasSpark", false);
                boolean checked = picked.contains(name);

                LinearLayout rowView = new LinearLayout(this);
                rowView.setOrientation(LinearLayout.HORIZONTAL);
                rowView.setGravity(Gravity.CENTER_VERTICAL);
                rowView.setPadding(dp(12), dp(11), dp(12), dp(11));
                rowView.setBackground(LiquidGlassHelper.pillDrawable(
                    this,
                    checked ? Color.argb(46, 37, 244, 238) : Color.argb(20, 255, 255, 255),
                    checked ? Color.argb(120, 37, 244, 238) : Color.argb(28, 255, 255, 255),
                    15f
                ));

                TextView ckBox = makeText(checked ? "✓" : "", 12f, Color.WHITE, true);
                ckBox.setGravity(Gravity.CENTER);
                ckBox.setBackground(LiquidGlassHelper.pillDrawable(
                    this,
                    checked ? Color.parseColor("#FF2C55") : Color.TRANSPARENT,
                    checked ? Color.parseColor("#FF2C55") : Color.argb(110, 255, 255, 255),
                    999f
                ));
                LinearLayout.LayoutParams cklp = new LinearLayout.LayoutParams(dp(22), dp(22));
                cklp.rightMargin = dp(10);
                rowView.addView(ckBox, cklp);

                TextView nameTv = makeText(name, 13.5f, Color.WHITE, hasSpark);
                rowView.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if (hasSpark) {
                    TextView sp = makeText("🔥 有火花", 10.5f, Color.parseColor("#FFA0B5"), true);
                    sp.setPadding(dp(8), dp(2), dp(8), dp(2));
                    sp.setBackground(LiquidGlassHelper.pillDrawable(
                        this, Color.argb(56, 255, 44, 85), Color.argb(115, 255, 95, 130), 999f
                    ));
                    rowView.addView(sp);
                }

                rowView.setOnClickListener(v -> {
                    if (picked.contains(name)) picked.remove(name);
                    else picked.add(name);
                    countTv.setText("已选 " + picked.size() + " 位好友");
                    // Lightweight visual toggle
                    boolean now = picked.contains(name);
                    rowView.setBackground(LiquidGlassHelper.pillDrawable(
                        this,
                        now ? Color.argb(46, 37, 244, 238) : Color.argb(20, 255, 255, 255),
                        now ? Color.argb(120, 37, 244, 238) : Color.argb(28, 255, 255, 255),
                        15f
                    ));
                    ckBox.setText(now ? "✓" : "");
                    ckBox.setBackground(LiquidGlassHelper.pillDrawable(
                        this,
                        now ? Color.parseColor("#FF2C55") : Color.TRANSPARENT,
                        now ? Color.parseColor("#FF2C55") : Color.argb(110, 255, 255, 255),
                        999f
                    ));
                    LiquidGlassHelper.popView(ckBox);
                });

                listCol.addView(rowView, lpMatchWrap(0, 0, 0, dp(7)));
            }
            if (shown == 0) {
                TextView empty = makeText(
                    cached.length() == 0
                        ? "暂无好友缓存，点右上角「🔄 扫描抖音好友」即可自动读取"
                        : "未找到匹配的好友昵称",
                    12.5f, Color.argb(160, 235, 239, 255), false
                );
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(12), dp(36), dp(12), dp(36));
                listCol.addView(empty);
            }
            countTv.setText("已选 " + picked.size() + " 位好友");
        };

        renderList.run();
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { renderList.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        btnAllSpark.setOnClickListener(v -> {
            for (int i = 0; i < cached.length(); i++) {
                JSONObject o = cached.optJSONObject(i);
                if (o != null && o.optBoolean("hasSpark")) picked.add(o.optString("name"));
            }
            renderList.run();
        });
        btnClr.setOnClickListener(v -> {
            picked.clear();
            renderList.run();
        });

        // Footer
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.addView(countTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LiquidButton btnCancel = new LiquidButton(this, "取消", LiquidButton.Style.SUBTLE_GLASS, true);
        LiquidButton btnSave = new LiquidButton(this, "保存名单", LiquidButton.Style.HERO_CORAL, true);
        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnSave.setOnClickListener(v -> {
            List<String> out = new ArrayList<>(picked);
            Collections.sort(out);
            cfg.whitelist = out;
            if (!out.isEmpty()) cfg.sendMode = "whitelist";
            cfg.save(this);
            refreshAllUi();
            dialog.dismiss();
            toast.show("已保存 " + out.size() + " 位指定好友", Color.parseColor("#2ED573"));
        });
        foot.addView(btnCancel, lpWrap(0, 0, dp(8), 0));
        foot.addView(btnSave);
        sheet.addView(foot, lpMatchWrap(0, dp(12), 0, 0));

        showSheetDialog(dialog, sheet);
    }

    private Dialog createBottomSheetDialog() {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return d;
    }

    private void showSheetDialog(Dialog d, View sheetContent) {
        FrameLayout wrapper = new FrameLayout(this);
        wrapper.setPadding(dp(8), 0, dp(8), dp(8));
        int sw = getResources().getDisplayMetrics().widthPixels;
        int wDp = getScreenWidthDp();
        int sheetW = wDp >= 600 ? Math.min(sw - dp(32), dp(760)) : ViewGroup.LayoutParams.MATCH_PARENT;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            sheetW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL
        );
        wrapper.addView(sheetContent, lp);
        d.setContentView(wrapper);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setDimAmount(0.62f);
        }
        sheetContent.setTranslationY(dp(260));
        sheetContent.setAlpha(0f);
        d.show();
        sheetContent.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(340)
            .setInterpolator(new DecelerateInterpolator(2.2f))
            .start();
    }

    private View makeSheetHandle() {
        View h = new View(this);
        h.setBackground(LiquidGlassHelper.pillDrawable(this, Color.argb(72, 255, 255, 255), 0, 999f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(4));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(8);
        h.setLayoutParams(lp);
        return h;
    }

    // ==================== LOG BUS CALLBACKS ====================
    @Override
    public void onLog(final String line) {
        runOnUiThread(() -> appendLogLine(line));
    }

    @Override
    public void onProgress(final int scanned, final int matched, final int sent) {
        runOnUiThread(() -> {
            updatePopText(statScannedTv, String.valueOf(scanned));
            updatePopText(statMatchedTv, String.valueOf(matched));
            updatePopText(statSentTv, String.valueOf(sent));
        });
    }

    @Override
    public void onDone(final boolean hasError, final String statusText, final String toastMsg) {
        runOnUiThread(() -> {
            cfg = AppConfig.load(this);
            refreshAllUi();
            setRunningState(false, statusText);
            if (hasError) {
                statusDot.setBackground(LiquidGlassHelper.pillDrawable(this, Color.parseColor("#FF2C55"), 0, 999f));
            }
            if (toastMsg != null && !toastMsg.isEmpty()) {
                toast.show(toastMsg, Color.parseColor(hasError ? "#FF5B7E" : "#2ED573"));
            }
        });
    }

    private void rebuildLogLines() {
        logContainer.removeAllViews();
        for (String l : LogBus.getHistory()) {
            appendLogLine(l);
        }
    }

    private void appendLogLine(String line) {
        TextView tv = new TextView(this);
        tv.setText(line);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(0, dp(1), 0, dp(1));
        if (line.contains("✅") || line.contains("🎉")) tv.setTextColor(Color.parseColor("#7AF5B0"));
        else if (line.contains("🔥")) tv.setTextColor(Color.parseColor("#FF8EA5"));
        else if (line.contains("⚠️")) tv.setTextColor(Color.parseColor("#FFD166"));
        else if (line.contains("❌")) tv.setTextColor(Color.parseColor("#FF6B7F"));
        else if (line.contains("⏭️") || line.contains("🚫")) tv.setTextColor(Color.argb(135, 215, 222, 245));
        else tv.setTextColor(Color.argb(230, 236, 240, 255));

        logContainer.addView(tv);
        if (logContainer.getChildCount() > 160) {
            logContainer.removeViewAt(0);
        }
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void updatePopText(TextView tv, String val) {
        if (!val.equals(tv.getText().toString())) {
            tv.setText(val);
            LiquidGlassHelper.popView(tv);
        }
    }

    // ==================== SYSTEM PERMISSION SHORTCUTS ====================
    private void openAccessibilitySettings() {
        Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    private void openOverlaySettings() {
        Intent i = new Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + getPackageName())
        );
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
        } else {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        }
    }

    // ==================== UI BUILDER HELPERS ====================
    private TextView makePermPill(String title, View.OnClickListener click) {
        TextView tv = makeText("● " + title, 11.5f, Color.WHITE, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(6), dp(9), dp(6), dp(9));
        tv.setOnClickListener(click);
        return tv;
    }

    private void stylePermPill(TextView tv, String title, boolean ok, boolean required) {
        if (ok) {
            tv.setText("✓ " + title);
            tv.setTextColor(Color.parseColor("#B6FFD6"));
            tv.setBackground(LiquidGlassHelper.pillDrawable(
                this, Color.argb(44, 46, 213, 115), Color.argb(115, 46, 213, 115), 14f
            ));
        } else if (required) {
            tv.setText("● " + title);
            tv.setTextColor(Color.parseColor("#FFB4C4"));
            tv.setBackground(LiquidGlassHelper.pillDrawable(
                this, Color.argb(48, 255, 44, 85), Color.argb(130, 255, 75, 110), 14f
            ));
        } else {
            tv.setText("○ " + title);
            tv.setTextColor(Color.argb(200, 235, 239, 255));
            tv.setBackground(LiquidGlassHelper.pillDrawable(
                this, Color.argb(26, 255, 255, 255), Color.argb(52, 255, 255, 255), 14f
            ));
        }
    }

    private TextView makeStatPill(LinearLayout parent, String label, int numColor, int rightMargin) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(8), dp(9), dp(8), dp(9));
        pill.setBackground(LiquidGlassHelper.pillDrawable(
            this, Color.argb(110, 8, 10, 22), Color.argb(30, 255, 255, 255), 15f
        ));
        pill.addView(makeText(label, 11f, Color.argb(165, 235, 239, 255), false));
        TextView val = makeText("0", 18.5f, numColor, true);
        pill.addView(val);
        parent.addView(pill, lpWeight(0, 0, rightMargin, 0));
        return val;
    }

    private LinearLayout wrapLabeled(String label, View field) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(makeText(label, 11f, Color.argb(165, 235, 239, 255), false), lpMatchWrap(0, 0, 0, dp(4)));
        box.addView(field);
        return box;
    }

    private EditText makeInput(String hint, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.argb(105, 220, 226, 245));
        et.setTextColor(Color.WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(LiquidGlassHelper.inputDrawable(this));
        return et;
    }

    private TextView makeText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private String joinComma(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private int dp(int v) {
        return LiquidGlassHelper.dp(this, v);
    }

    private LinearLayout.LayoutParams lpMatchWrap(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private LinearLayout.LayoutParams lpWrap(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private LinearLayout.LayoutParams lpWeight(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        );
        lp.setMargins(l, t, r, b);
        return lp;
    }
}
