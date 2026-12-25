package com.sparkkeeper.douyin;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SparkAccessibilityService extends AccessibilityService {
    private static volatile SparkAccessibilityService instance;
    private static final String[] DOUYIN_PKGS = {
        "com.ss.android.ugc.aweme",
        "com.ss.android.ugc.aweme.lite"
    };

    private static final Set<String> SYSTEM_TITLES = new HashSet<>(Arrays.asList(
        "互动消息", "系统通知", "陌生人消息", "粉丝", "赞", "@我的", "评论",
        "抖音小助手", "通知", "抖店", "官方通知", "消息通知", "折叠的群聊",
        "新朋友", "朋友推荐", "服务通知", "购物助手", "钱包通知", "直播通知", "新关注我的"
    ));

    private static final Pattern TIME_PATTERN = Pattern.compile(
        "^(\\d{1,2}:\\d{2}|昨天|前天|刚刚|星期[一二三四五六日天]|周[一二三四五六日天]|\\d{1,2}[-/月]\\d{1,2}日?|\\d{4}[-/]\\d{1,2}[-/]\\d{1,2})$"
    );
    private static final Pattern SPARK_TEXT_PATTERN = Pattern.compile(
        "火花|续火|重燃|熄灭|连续聊天|合养|🔥", Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SPARK_ID_PATTERN = Pattern.compile(
        "spark|huohua|fire|flame|streak|consecutive|keep_alive|im_streak|pet_elf", Pattern.CASE_INSENSITIVE
    );
    private static final Pattern IGNORE_ID_PATTERN = Pattern.compile(
        "mute|disturb|silent|bell|verify|auth|avatar|unread|badge|dot|time", Pattern.CASE_INSENSITIVE
    );

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean stopFlag = new AtomicBoolean(false);
    private FloatingHudManager hud;
    private int screenW = 1080;
    private int screenH = 2400;
    private float density = 3.0f;

    public static SparkAccessibilityService getInstance() {
        return instance;
    }

    public static boolean isServiceConnected() {
        return instance != null;
    }

    public static boolean isTaskRunning() {
        return instance != null && instance.running.get();
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        hud = new FloatingHudManager(this);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        density = dm.density;
        LogBus.log("✅ 无障碍服务已连接就绪。");
        LogBus.done(false, "无障碍服务已连接 · 就绪", "");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Driven actively by the worker thread when a task is started.
    }

    @Override
    public void onInterrupt() {
        stopFlag.set(true);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        stopFlag.set(true);
        if (hud != null) hud.hide();
        if (instance == this) instance = null;
    }

    public void requestStop() {
        stopFlag.set(true);
        LogBus.log("⏹️ 已收到停止指令...");
    }

    public boolean startMode(final String mode) {
        if (!running.compareAndSet(false, true)) {
            return false;
        }
        stopFlag.set(false);
        new Thread(() -> {
            try {
                executeMode(mode);
            } catch (Exception e) {
                LogBus.log("❌ 运行异常：" + e.getMessage());
                LogBus.done(true, "执行异常", "异常：" + e.getMessage());
            } finally {
                if (hud != null) hud.hide();
                running.set(false);
            }
        }, "SparkWorker").start();
        return true;
    }

    private void refreshScreenMetrics() {
        try {
            android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
            if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Rect b = wm.getCurrentWindowMetrics().getBounds();
                if (b.width() > 0 && b.height() > 0) {
                    screenW = b.width();
                    screenH = b.height();
                    density = getResources().getDisplayMetrics().density;
                    return;
                }
            }
        } catch (Exception ignored) {}
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        density = dm.density;
    }

    private void executeMode(String mode) {
        refreshScreenMetrics();
        AppConfig cfg = AppConfig.load(this);
        boolean isDryRun = "dry_run".equals(mode);
        boolean isFetchFriends = "fetch_friends".equals(mode);
        boolean isFetchStickers = "fetch_stickers".equals(mode);
        boolean isInspect = "inspect".equals(mode);
        boolean isAutoSend = "auto_send".equals(mode);
        boolean isWhitelist = "whitelist".equals(cfg.sendMode);

        if (!isFetchFriends && !isFetchStickers && !isInspect && isWhitelist && cfg.whitelist.isEmpty()) {
            LogBus.log("⚠️ 当前为「仅指定部分好友」模式，但尚未选择好友，请先勾选。");
            LogBus.done(true, "未选择指定好友", "请先勾选指定好友");
            return;
        }

        if (hud != null) {
            hud.show(isFetchStickers ? "🎨 正在打开抖音同步表情..." : "🔥 正在打开抖音...", this::requestStop);
        }

        String pkg = launchDouyin();
        if (pkg == null) {
            LogBus.log("❌ 未检测到已安装的抖音 App（com.ss.android.ugc.aweme）。");
            LogBus.done(true, "未找到抖音 App", "请先安装抖音 App");
            return;
        }

        LogBus.log("🚀 已启动抖音，正在进入「消息」列表...");
        if (!waitForDouyinAndOpenMessages(pkg)) {
            LogBus.log("⚠️ 未能自动进入抖音「消息」页，请确认抖音已登录并处于主界面。");
            LogBus.done(true, "未进入消息页", "未能进入抖音消息页");
            return;
        }

        if (isInspect) {
            runNodeDiagnostics();
            returnToApp();
            LogBus.done(false, "节点诊断完成（可点复制日志发给开发者校准）", "节点诊断完成");
            return;
        }

        if (isFetchFriends) {
            scrollConversationListToTop();
            int count = scanAndCacheFriends();
            returnToApp();
            LogBus.done(false, "已同步 " + count + " 位好友/群聊", "已读取 " + count + " 位好友");
            return;
        }

        if (isFetchStickers) {
            scrollConversationListToTop();
            int count = scanAndCaptureStickerThumbs();
            ensureBackToMessagesList();
            returnToApp();
            if (count > 0) {
                LogBus.done(false, "已同步 " + count + " 个收藏表情预览", "已同步 " + count + " 个表情预览");
            } else {
                LogBus.done(true, "未能抓取到收藏表情预览", "未读取到收藏表情");
            }
            return;
        }

        // Always start scanning from the very top of the Messages list
        scrollConversationListToTop();

        // Main send / auto_send / dry_run loop
        Set<String> todaySent = AppConfig.getTodaySentSet(this);
        Set<String> seenNames = new HashSet<>();
        Set<String> matchedWl = new HashSet<>();
        List<String> matchedNames = new ArrayList<>();
        Random rng = new Random();

        int scanned = 0;
        int matched = 0;
        int sent = 0;
        int skippedNoSpark = 0;
        int failed = 0;
        int noNewRounds = 0;
        String prevViewportSig = "";

        for (int round = 0; round < 30 && !stopFlag.get(); round++) {
            int scannedBeforeRound = scanned;
            boolean processedOneInView = true;
            while (processedOneInView && !stopFlag.get()) {
                processedOneInView = false;
                List<RowCandidate> rows = scanVisibleConversationRows();
                for (RowCandidate row : rows) {
                    if (stopFlag.get()) break;
                    if (seenNames.contains(row.name)) continue;
                    seenNames.add(row.name);
                    scanned++;

                    if (row.isSystem) {
                        skippedNoSpark++;
                        continue;
                    }

                    boolean qualified;
                    String reason = row.sparkReason;
                    if (isWhitelist) {
                        if (!matchesPatterns(row.name, cfg.whitelist)) {
                            continue;
                        }
                        for (String p : cfg.whitelist) {
                            if (row.name.equals(p) || row.name.contains(p)) matchedWl.add(p);
                        }
                        if (cfg.whitelistRequireSpark && !row.hasSpark) {
                            skippedNoSpark++;
                            LogBus.log("⏭️ [指定好友无火花跳过] " + row.name);
                            continue;
                        }
                        if (!row.hasSpark) reason = "指定好友";
                        qualified = true;
                    } else {
                        if (!row.hasSpark) {
                            skippedNoSpark++;
                            LogBus.log("⏭️ [无火花跳过] " + row.name);
                            continue;
                        }
                        if (matchesPatterns(row.name, cfg.blacklist)) {
                            LogBus.log("🚫 [黑名单跳过] " + row.name);
                            continue;
                        }
                        qualified = true;
                    }

                    if (!qualified) continue;
                    matched++;
                    matchedNames.add(row.name);

                    if (!isDryRun && isAutoSend && todaySent.contains(row.name)) {
                        LogBus.log("✅ [今日已发跳过] " + row.name);
                        LogBus.progress(scanned, matched, sent);
                        continue;
                    }

                    if (isDryRun) {
                        LogBus.log("🔥 [演习命中] " + row.name + "（依据：" + reason + "）");
                        LogBus.progress(scanned, matched, sent);
                        if (hud != null) hud.update("🧪 演习扫描中 · 命中 " + matched + " 人");
                        continue;
                    }

                    // Formal send!
                    LogBus.log("🔥 [准备发送] " + row.name + "（" + reason + "）");
                    if (hud != null) hud.update("🔥 发送中: " + row.name + " (" + (sent + 1) + ")");

                    boolean ok = sendStickerToRow(row, cfg.stickerIndex);
                    if (ok) {
                        sent++;
                        todaySent.add(row.name);
                        AppConfig.markSentToday(this, row.name);
                        LogBus.log("✅ [发送成功] " + row.name);
                    } else {
                        failed++;
                        LogBus.log("❌ [发送失败] " + row.name);
                    }
                    LogBus.progress(scanned, matched, sent);

                    // Ensure we are cleanly back on the Messages list before next friend
                    ensureBackToMessagesList();

                    // Random configurable interval
                    double minD = Math.max(0.0, cfg.minDelaySec);
                    double maxD = Math.max(minD, cfg.maxDelaySec);
                    if (maxD > 0.05 && !stopFlag.get()) {
                        long ms = (long) ((minD + rng.nextDouble() * (maxD - minD)) * 1000L);
                        sleepInterruptible(ms);
                    }

                    // Re-scan current viewport because sending moved this friend to the top!
                    processedOneInView = true;
                    break;
                }
            }

            LogBus.progress(scanned, matched, sent);
            if (stopFlag.get()) break;
            if (isWhitelist && matchedWl.size() >= new HashSet<>(cfg.whitelist).size()) {
                LogBus.log("✅ 指定的全部好友均已处理完成，提前结束。");
                break;
            }

            // Instant bottom detection: footer "暂时没有更多了" or unchanged viewport
            if (hasReachedListBottom()) {
                break;
            }
            String curSig = currentViewportSignature();
            if (scanned == scannedBeforeRound && !curSig.isEmpty() && curSig.equals(prevViewportSig)) {
                noNewRounds++;
                if (noNewRounds >= 1) break;
            } else {
                noNewRounds = 0;
            }
            prevViewportSig = curSig;

            // Scroll conversation list downward; stop immediately if list can no longer scroll
            if (!scrollConversationListDown()) {
                break;
            }
            sleepInterruptible(320);
        }

        LogBus.progress(scanned, matched, sent);
        if (isDryRun) {
            if (!matchedNames.isEmpty()) {
                LogBus.log("📋 命中名单：" + String.join("、", matchedNames));
            }
            LogBus.log("🧪 演习完成！扫描 " + scanned + " 人，命中 " + matched + " 人，跳过无火花 " + skippedNoSpark + " 人。");
            returnToApp();
            LogBus.done(false, "演习完成 · 命中 " + matched + " 位目标好友", "演习命中 " + matched + " 人");
        } else {
            String summary = "完成 · 本次成功续火花 " + sent + " 人" + (failed > 0 ? "（失败 " + failed + "）" : "");
            LogBus.log("🎉 " + summary);
            returnToApp();
            LogBus.done(false, summary, "续火花完成：成功 " + sent + " 人");
        }
    }

    private String launchDouyin() {
        PackageManager pm = getPackageManager();
        for (String pkg : DOUYIN_PKGS) {
            Intent intent = pm.getLaunchIntentForPackage(pkg);
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(intent);
                return pkg;
            }
        }
        return null;
    }

    private void returnToApp() {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(i);
        } catch (Exception ignored) {}
    }

    private boolean waitForDouyinAndOpenMessages(String pkg) {
        long deadline = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < deadline && !stopFlag.get()) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null && pkg.equals(String.valueOf(root.getPackageName()))) {
                break;
            }
            sleepInterruptible(300);
        }
        sleepInterruptible(800);

        // If already in a single-pane chat screen, press back to reach Messages list
        if (isOnChatScreen() && !isSplitViewActive()) {
            ensureBackToMessagesList();
        }

        // Try clicking bottom tab "消息" (never press Back on Home tab!)
        for (int attempt = 0; attempt < 4 && !stopFlag.get(); attempt++) {
            if (isOnMessagesScreen()) {
                sleepInterruptible(450);
                return true;
            }
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                AccessibilityNodeInfo msgTab = findBottomTabByKeyword(root, "消息");
                if (msgTab != null) {
                    clickNodeOrGesture(msgTab);
                } else {
                    // Reliable fallback for Douyin's bottom bar: ~70% X, 96.5% Y
                    LogBus.log("ℹ️ 使用底部「消息」位置点击跳转...");
                    dispatchTap(screenW * 0.70f, screenH * 0.965f);
                }
                sleepInterruptible(1200);
                if (isOnMessagesScreen()) {
                    return true;
                }
            }
            sleepInterruptible(450);
        }
        return findConversationListNode() != null && (isSplitViewActive() || !isOnChatScreen());
    }

    private boolean isSplitViewActive() {
        AccessibilityNodeInfo list = findConversationListNode();
        if (list == null) return false;
        Rect lr = new Rect();
        list.getBoundsInScreen(lr);
        // Split-view tablet: Messages list occupies the left side (< 60% of screen width)
        if (lr.width() >= screenW * 0.65f) return false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(root, all);
        for (AccessibilityNodeInfo n : all) {
            if (safeText(n.getClassName()).contains("EditText")) {
                Rect er = new Rect();
                n.getBoundsInScreen(er);
                if (er.left >= lr.right - dp(24) && er.top > screenH * 0.35f) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isOnMessagesScreen() {
        if (isSplitViewActive()) return true;
        if (isOnChatScreen()) return false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        // Check top title "消息" (tv_title) or visible conversation rows inside the main list
        List<AccessibilityNodeInfo> titleHits = root.findAccessibilityNodeInfosByText("消息");
        if (titleHits != null) {
            for (AccessibilityNodeInfo n : titleHits) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.top < screenH * 0.14f && r.height() > 0 && "消息".equals(getNodeLabel(n))) {
                    return findConversationListNode() != null;
                }
            }
        }
        return findConversationListNode() != null && !scanVisibleConversationRows().isEmpty();
    }

    private AccessibilityNodeInfo findBottomTabByKeyword(AccessibilityNodeInfo root, String kw) {
        // Priority 1: Native C++ tree search (no node-count limit even on heavy Home video feed!)
        List<AccessibilityNodeInfo> direct = root.findAccessibilityNodeInfosByText(kw);
        AccessibilityNodeInfo best = null;
        int bestArea = Integer.MAX_VALUE;
        if (direct != null) {
            for (AccessibilityNodeInfo n : direct) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.top < screenH * 0.85f || r.height() <= 0 || r.width() <= 0) continue;
                int area = r.width() * r.height();
                if (area < bestArea) {
                    bestArea = area;
                    best = n;
                }
            }
        }
        if (best != null) return best;

        // Priority 2: Full traversal fallback
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(root, all);
        for (AccessibilityNodeInfo n : all) {
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.top < screenH * 0.85f || r.height() <= 0 || r.width() <= 0) continue;
            String lbl = getNodeLabel(n);
            if (lbl.equals(kw) || lbl.startsWith(kw)) {
                int area = r.width() * r.height();
                if (area < bestArea) {
                    bestArea = area;
                    best = n;
                }
            }
        }
        return best;
    }

    private AccessibilityNodeInfo findConversationListNode() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(root, all);
        AccessibilityNodeInfo best = null;
        int bestScore = 0;
        for (AccessibilityNodeInfo n : all) {
            String cls = safeText(n.getClassName());
            if (!cls.contains("RecyclerView") && !cls.contains("ListView")) continue;
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            // Works on both full-width phones AND left-pane split-view tablets (>= 220dp wide, anchored left)
            if (r.width() < dp(220) || r.height() < screenH * 0.35f) continue;
            if (r.left > screenW * 0.25f) continue;
            // Exclude horizontal friend-story strips (height < 35% screenH already excluded)
            int score = r.height() + n.getChildCount() * 40 + (r.left <= dp(24) ? 500 : 0);
            if (score > bestScore) {
                bestScore = score;
                best = n;
            }
        }
        return best;
    }

    private static class RowCandidate {
        String name;
        boolean hasSpark;
        String sparkReason;
        boolean isSystem;
        Rect bounds;
    }

    private List<RowCandidate> scanVisibleConversationRows() {
        List<RowCandidate> out = new ArrayList<>();
        AccessibilityNodeInfo list = findConversationListNode();
        if (list == null) return out;
        Rect listRect = new Rect();
        list.getBoundsInScreen(listRect);

        int minH = dp(48);
        int maxH = dp(135);

        for (int i = 0; i < list.getChildCount(); i++) {
            AccessibilityNodeInfo row = list.getChild(i);
            if (row == null) continue;
            Rect rr = new Rect();
            row.getBoundsInScreen(rr);
            if (rr.height() < minH || rr.height() > maxH || rr.width() < listRect.width() * 0.72f) continue;
            if (rr.bottom <= dp(70) || rr.top >= listRect.bottom - dp(8)) continue;

            RowCandidate cand = inspectRowNode(row, rr);
            if (cand != null && cand.name != null && !cand.name.isEmpty()) {
                out.add(cand);
            }
        }
        return out;
    }

    private RowCandidate inspectRowNode(AccessibilityNodeInfo row, Rect rr) {
        List<AccessibilityNodeInfo> children = new ArrayList<>();
        collectAllNodes(row, children);

        // Douyin Android places nickname / spark days / timestamps inside contentDescription (with text="")!
        List<AccessibilityNodeInfo> textNodes = new ArrayList<>();
        for (AccessibilityNodeInfo n : children) {
            if (!safeText(n.getClassName()).contains("TextView")) continue;
            String lbl = getNodeLabel(n);
            if (lbl.isEmpty()) continue;
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0) continue;
            // Must be to the right of avatar (~60dp)
            if (r.left < rr.left + dp(55)) continue;
            textNodes.add(n);
        }

        textNodes.sort((a, b) -> {
            Rect ra = new Rect();
            Rect rb = new Rect();
            a.getBoundsInScreen(ra);
            b.getBoundsInScreen(rb);
            if (Math.abs(ra.centerY() - rb.centerY()) > dp(12)) return Integer.compare(ra.centerY(), rb.centerY());
            return Integer.compare(ra.left, rb.left);
        });

        AccessibilityNodeInfo nameNode = null;
        Rect nameRect = null;
        String nickname = "";

        for (AccessibilityNodeInfo tn : textNodes) {
            String lbl = getNodeLabel(tn);
            if (TIME_PATTERN.matcher(lbl).matches() || lbl.endsWith("分钟前") || lbl.endsWith("小时前")) continue;
            if (lbl.matches("^\\d+\\+?$")) continue;
            if (lbl.equals("置顶") || lbl.equals("官方")) continue;
            nameNode = tn;
            nameRect = new Rect();
            tn.getBoundsInScreen(nameRect);
            nickname = lbl;
            break;
        }

        if (nickname.isEmpty() || nameRect == null) return null;

        RowCandidate cand = new RowCandidate();
        cand.name = nickname;
        cand.bounds = rr;
        cand.isSystem = SYSTEM_TITLES.contains(nickname)
            || nickname.startsWith("互动消息")
            || nickname.startsWith("系统通知")
            || nickname.startsWith("陌生人");
        cand.hasSpark = false;
        cand.sparkReason = "";

        if (cand.isSystem) {
            return cand;
        }

        int nameMidY = nameRect.centerY();

        // Signal 1: Explicit spark/rekindling/days text right next to the nickname on the SAME top row
        // Examples from real Douyin Android: " 361 ", " 30 ", " 重燃中 1/3 ", " 196 "
        for (AccessibilityNodeInfo tn : textNodes) {
            if (tn == nameNode) continue;
            Rect nr = new Rect();
            tn.getBoundsInScreen(nr);
            if (Math.abs(nr.centerY() - nameMidY) > dp(18)) continue;
            if (nr.left < nameRect.right - dp(4)) continue;
            if (nr.right > rr.right - dp(55)) continue; // Exclude right-aligned timestamp

            String lbl = getNodeLabel(tn);
            if (TIME_PATTERN.matcher(lbl).matches() || lbl.endsWith("分钟前") || lbl.endsWith("小时前")) continue;
            if (SPARK_TEXT_PATTERN.matcher(lbl).find()) {
                cand.hasSpark = true;
                cand.sparkReason = lbl;
                return cand;
            }
            if (lbl.matches("^\\d{1,5}$") && (nr.left - nameRect.right) <= dp(56)) {
                cand.hasSpark = true;
                cand.sparkReason = "火花 " + lbl + "天";
                return cand;
            }
        }

        // Signal 2: Spark flame ImageView immediately adjacent to nickname right edge (within ~26dp,
        // strictly excluding far-right mute bells which sit near the timestamp!)
        for (AccessibilityNodeInfo n : children) {
            if (n == nameNode) continue;
            String vid = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName();
            if (!vid.isEmpty() && SPARK_ID_PATTERN.matcher(vid).find()) {
                cand.hasSpark = true;
                cand.sparkReason = "火花控件";
                return cand;
            }
            String cls = safeText(n.getClassName());
            if (!cls.contains("ImageView") && !cls.contains("Lottie") && !cls.contains("SimpleDraweeView")) continue;

            Rect nr = new Rect();
            n.getBoundsInScreen(nr);
            if (nr.width() < dp(8) || nr.height() < dp(8) || nr.width() > dp(42) || nr.height() > dp(38)) continue;
            if (Math.abs(nr.centerY() - nameMidY) > dp(16)) continue;

            int gapFromName = nr.left - nameRect.right;
            // Real Douyin spark flame icon is vertically elongated (e.g. 64x80, h > w * 1.10),
            // whereas verified V / official badges (e.g. verified accounts) and mute bells are 1:1 squares (64x64).
            if (gapFromName >= -dp(4) && gapFromName <= dp(26)
                && nr.right < rr.right - dp(95)
                && nr.height() > (int) (nr.width() * 1.10f)) {
                if (!vid.isEmpty() && IGNORE_ID_PATTERN.matcher(vid).find()) continue;
                cand.hasSpark = true;
                cand.sparkReason = "昵称旁火花图标";
                return cand;
            }
        }

        return cand;
    }

    private boolean sendStickerToRow(RowCandidate row, int stickerIndex1Based) {
        // 1) Tap conversation row to enter chat
        if (!dispatchTap(row.bounds.centerX(), row.bounds.centerY())) {
            return false;
        }
        if (!waitUntilChatScreenReady(2800)) {
            LogBus.log("   ⚠️ 未检测到聊天输入框");
            return false;
        }

        // 2) Tap Emoji button next to chat input bar (skip if emoji panel is already open on split-view tablets!)
        if (findFavoritesTab() == null) {
            AccessibilityNodeInfo emojiBtn = findEmojiButton();
            if (emojiBtn == null) {
                LogBus.log("   ⚠️ 未找到聊天框旁的表情按钮");
                return false;
            }
            clickNodeOrGesture(emojiBtn);
            sleepInterruptible(650);
        }

        // 3) Switch to ❤️ Favorites ("自定义表情") tab
        AccessibilityNodeInfo favTab = findFavoritesTab();
        if (favTab != null) {
            String desc = safeText(favTab.getContentDescription());
            if (!desc.contains("已选中")) {
                clickNodeOrGesture(favTab);
                sleepInterruptible(650);
            } else {
                sleepInterruptible(200);
            }
        } else {
            LogBus.log("   ⚠️ 未精准匹配到「自定义表情/收藏」标签，尝试当前表情页...");
        }

        // 4) Find and tap the N-th favorite sticker (supports arbitrary sticker index: 1..500+)
        // Priority A: Exact Douyin accessibility label "自定义表情{N}, 按钮" (100% immune to + button offset!)
        int wanted = Math.max(1, stickerIndex1Based);
        int noNewScrolls = 0;
        int prevMaxSeen = 0;
        for (int scrollStep = 0; scrollStep < 35 && !stopFlag.get(); scrollStep++) {
            Rect exactRect = findCustomStickerByNumber(wanted);
            if (exactRect != null && exactRect.bottom <= screenH - dp(8)) {
                LogBus.log("   → 点击收藏第 " + wanted + " 个表情");
                dispatchTap(exactRect.centerX(), exactRect.centerY());
                sleepInterruptible(420);
                return true;
            }

            Map<Integer, Rect> visibleMap = findAllVisibleCustomStickers();
            int curMax = visibleMap.isEmpty() ? 0 : Collections.max(visibleMap.keySet());

            // Priority B: Fallback visual 4-column grid when no "自定义表情N" labels exist
            if (scrollStep == 0 && visibleMap.isEmpty()) {
                List<Rect> tiles = findFavoriteStickerTiles(true);
                if (!tiles.isEmpty() && wanted <= tiles.size()) {
                    Rect chosen = tiles.get(wanted - 1);
                    LogBus.log("   → 点击收藏第 " + wanted + " 个表情（网格定位）");
                    dispatchTap(chosen.centerX(), chosen.centerY());
                    sleepInterruptible(420);
                    return true;
                }
            }

            if (curMax > prevMaxSeen) {
                prevMaxSeen = curMax;
                noNewScrolls = 0;
            } else if (scrollStep > 0) {
                noNewScrolls++;
                if (noNewScrolls >= 2) break;
            }

            // Controlled zero-fling scroll inside sticker panel (works on both phones & split-view tablets!)
            if (!scrollStickerGridDown()) {
                break;
            }
            sleepInterruptible(260);
        }

        LogBus.log("   ⚠️ 收藏表情数量不足第 " + wanted + " 个");
        return false;
    }

    private static final Pattern CUSTOM_STICKER_DESC_PATTERN =
        Pattern.compile("^自定义表情(\\d+)(?:[,，].*)?$");

    private Rect findStickerGridRect() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(root, all);
        // Find the bounding box enclosing visible custom stickers, or the RecyclerView below the emoji tab bar
        int minTop = screenH;
        int minLeft = screenW;
        int maxRight = 0;
        int maxBottom = 0;
        int hits = 0;
        for (AccessibilityNodeInfo node : all) {
            String d = safeText(node.getContentDescription());
            if (!d.startsWith("自定义表情") && !d.contains("点击添加自定义表情")) continue;
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (r.top < screenH * 0.35f || r.height() < dp(30) || r.width() < dp(30)) continue;
            minLeft = Math.min(minLeft, r.left);
            minTop = Math.min(minTop, r.top);
            maxRight = Math.max(maxRight, r.right);
            maxBottom = Math.max(maxBottom, r.bottom);
            hits++;
        }
        if (hits >= 2 && maxRight > minLeft + dp(80) && maxBottom > minTop + dp(80)) {
            return new Rect(minLeft, minTop, maxRight, maxBottom);
        }
        return null;
    }

    private boolean scrollStickerGridDown() {
        Rect gr = findStickerGridRect();
        if (gr != null && gr.height() > dp(120)) {
            float cx = gr.centerX();
            float startY = gr.bottom - Math.min(dp(35), gr.height() * 0.12f);
            float endY = gr.top + Math.min(dp(35), gr.height() * 0.12f);
            if (startY - endY > dp(60)) {
                return dispatchSwipeNoFling(cx, startY, cx, endY, 320);
            }
        }
        return dispatchSwipeNoFling(screenW * 0.5f, screenH * 0.88f, screenW * 0.5f, screenH * 0.62f, 320);
    }

    private Map<Integer, Rect> findAllVisibleCustomStickers() {
        Map<Integer, Rect> map = new TreeMap<>();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return map;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(root, all);
        for (AccessibilityNodeInfo node : all) {
            String d = safeText(node.getContentDescription());
            if (!d.startsWith("自定义表情")) continue;
            Matcher m = CUSTOM_STICKER_DESC_PATTERN.matcher(d);
            if (!m.matches()) continue;
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            // Works on both phones (~65% Y) AND landscape tablets (~54% Y)!
            if (r.top < screenH * 0.40f || r.height() < dp(35) || r.width() < dp(35)) continue;
            try {
                int num = Integer.parseInt(m.group(1));
                map.put(num, r);
            } catch (Exception ignored) {}
        }
        return map;
    }

    private int scanAndCaptureStickerThumbs() {
        List<RowCandidate> rows = scanVisibleConversationRows();
        RowCandidate hostRow = null;
        // Prefer a spark chat so the chat definitely has an active input bar & emoji panel (never sends anything!)
        for (RowCandidate r : rows) {
            if (!r.isSystem && r.hasSpark) {
                hostRow = r;
                break;
            }
        }
        if (hostRow == null) {
            for (RowCandidate r : rows) {
                if (!r.isSystem) {
                    hostRow = r;
                    break;
                }
            }
        }
        if (hostRow == null) {
            LogBus.log("⚠️ 消息列表为空，无法打开表情面板同步预览。");
            return 0;
        }

        LogBus.log("🎨 正在打开表情面板抓取全部收藏表情预览（只读不发送）...");
        if (!dispatchTap(hostRow.bounds.centerX(), hostRow.bounds.centerY())) return 0;
        if (!waitUntilChatScreenReady(2800)) {
            LogBus.log("⚠️ 未进入聊天页，无法读取表情面板。");
            return 0;
        }

        if (findFavoritesTab() == null) {
            AccessibilityNodeInfo emojiBtn = findEmojiButton();
            if (emojiBtn == null) {
                LogBus.log("⚠️ 未找到表情按钮。");
                return 0;
            }
            clickNodeOrGesture(emojiBtn);
            sleepInterruptible(650);
        }

        AccessibilityNodeInfo favTab = findFavoritesTab();
        if (favTab != null) {
            String desc = safeText(favTab.getContentDescription());
            if (!desc.contains("已选中")) {
                clickNodeOrGesture(favTab);
                sleepInterruptible(700);
            }
        }

        AppConfig.clearStickerThumbs(this);
        Set<Integer> captured = new HashSet<>();
        int maxNum = 0;
        int noNewPages = 0;
        long lastShotMs = 0;

        for (int page = 0; page < 40 && !stopFlag.get(); page++) {
            Map<Integer, Rect> visible = findAllVisibleCustomStickers();
            List<Map.Entry<Integer, Rect>> needCrop = new ArrayList<>();
            for (Map.Entry<Integer, Rect> e : visible.entrySet()) {
                int num = e.getKey();
                Rect r = e.getValue();
                if (num > maxNum) maxNum = num;
                int minFullH = Math.max(dp(45), (int) (r.width() * 0.72f));
                if (!captured.contains(num) && r.height() >= minFullH && r.top >= screenH * 0.42f && r.bottom <= screenH - dp(4)) {
                    needCrop.add(e);
                }
            }

            if (!needCrop.isEmpty()) {
                // Respect Android AccessibilityService.takeScreenshot() ~1s cooldown
                long sinceLast = System.currentTimeMillis() - lastShotMs;
                if (lastShotMs > 0 && sinceLast < 1120) {
                    sleepInterruptible(1120 - sinceLast);
                }
                Bitmap shot = captureScreenBitmap();
                if (shot == null) {
                    sleepInterruptible(700);
                    shot = captureScreenBitmap();
                }
                lastShotMs = System.currentTimeMillis();

                if (shot != null) {
                    int bw = shot.getWidth();
                    int bh = shot.getHeight();
                    for (Map.Entry<Integer, Rect> e : needCrop) {
                        int num = e.getKey();
                        Rect r = e.getValue();
                        int left = Math.max(0, Math.min(r.left, bw - 2));
                        int top = Math.max(0, Math.min(r.top, bh - 2));
                        int w = Math.min(r.width(), bw - left);
                        int h = Math.min(r.height(), bh - top);
                        if (w >= 20 && h >= 20) {
                            try {
                                Bitmap cropped = Bitmap.createBitmap(shot, left, top, w, h);
                                Bitmap scaled = Bitmap.createScaledBitmap(cropped, 168, 168, true);
                                File outFile = AppConfig.getStickerThumbFile(this, num);
                                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                    scaled.compress(Bitmap.CompressFormat.PNG, 90, fos);
                                }
                                if (scaled != cropped) scaled.recycle();
                                cropped.recycle();
                                captured.add(num);
                            } catch (Exception ignored) {}
                        }
                    }
                    shot.recycle();
                } else {
                    for (Map.Entry<Integer, Rect> e : needCrop) captured.add(e.getKey());
                }
                noNewPages = 0;
                if (hud != null) hud.update("🎨 同步表情预览 · 已读取 " + captured.size() + " 个");
            } else {
                noNewPages++;
                if (noNewPages >= 2) break;
            }

            if (!scrollStickerGridDown()) {
                break;
            }
            sleepInterruptible(300);
        }

        int finalCount = Math.max(maxNum, captured.size());
        AppConfig.saveStickerCount(this, finalCount);
        LogBus.log("✅ 共同步 " + finalCount + " 个收藏表情包预览（成功截存 " + captured.size() + " 张缩略图）。");
        return finalCount;
    }

    private Bitmap captureScreenBitmap() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Bitmap> ref = new AtomicReference<>(null);
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult result) {
                    try {
                        HardwareBuffer hb = result.getHardwareBuffer();
                        if (hb != null) {
                            Bitmap hwBmp = Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                            if (hwBmp != null) {
                                ref.set(hwBmp.copy(Bitmap.Config.ARGB_8888, false));
                                hwBmp.recycle();
                            }
                            hb.close();
                        }
                    } catch (Exception ignored) {}
                    latch.countDown();
                }

                @Override
                public void onFailure(int errorCode) {
                    latch.countDown();
                }
            });
            latch.await(2500, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {}
        return ref.get();
    }

    private Rect findCustomStickerByNumber(int n1Based) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(root, all);
        String prefix1 = "自定义表情" + n1Based + ",";
        String prefix2 = "自定义表情" + n1Based + "，";
        String exact = "自定义表情" + n1Based;
        for (AccessibilityNodeInfo node : all) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (r.top < screenH * 0.40f || r.height() < dp(35) || r.width() < dp(35)) continue;
            String d = safeText(node.getContentDescription());
            if (d.equals(exact) || d.startsWith(prefix1) || d.startsWith(prefix2)) {
                return r;
            }
        }
        return null;
    }

    private boolean isOnChatScreen() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(root, all);
        for (AccessibilityNodeInfo n : all) {
            if (safeText(n.getClassName()).contains("EditText")) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.top > screenH * 0.35f) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean waitUntilChatScreenReady(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline && !stopFlag.get()) {
            if (isOnChatScreen()) {
                sleepInterruptible(220);
                return true;
            }
            sleepInterruptible(120);
        }
        return false;
    }

    private void ensureBackToMessagesList() {
        // On landscape split-view tablets, Messages list stays visible on the left side-by-side!
        // Never press Back out of Messages; just leave the list ready for the next friend tap.
        if (isSplitViewActive()) {
            sleepInterruptible(180);
            return;
        }
        for (int i = 0; i < 4 && !stopFlag.get(); i++) {
            if (!isOnChatScreen() && findConversationListNode() != null) {
                sleepInterruptible(200);
                return;
            }
            performGlobalAction(GLOBAL_ACTION_BACK);
            sleepInterruptible(420);
        }
    }

    private AccessibilityNodeInfo findEmojiButton() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(root, all);

        AccessibilityNodeInfo editNode = null;
        Rect er = new Rect();
        for (AccessibilityNodeInfo n : all) {
            if (safeText(n.getClassName()).contains("EditText")) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.top > screenH * 0.45f && r.width() > dp(60)) {
                    editNode = n;
                    er = r;
                    break;
                }
            }
        }

        // Priority 1: Exact "表情" button on the SAME row to the RIGHT of the chat EditText
        // (Strictly avoids matching hidden background Messages-list "[表情]" preview TextViews!)
        if (editNode != null) {
            for (AccessibilityNodeInfo n : all) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (Math.abs(r.centerY() - er.centerY()) > dp(36)) continue;
                if (r.left < er.right - dp(20)) continue;
                if (r.width() <= 0 || r.height() <= 0 || r.width() > dp(85) || r.height() > dp(85)) continue;
                String d = safeText(n.getContentDescription());
                String t = safeText(n.getText());
                String vid = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName().toLowerCase();
                if (d.equals("表情") || t.equals("表情") || d.startsWith("表情,") || d.startsWith("表情，")
                    || vid.contains("emoji") || vid.contains("emotion")) {
                    return n;
                }
            }
        }

        // Priority 2: First icon button on same row to the right of EditText
        if (editNode != null) {
            List<AccessibilityNodeInfo> rowIcons = new ArrayList<>();
            for (AccessibilityNodeInfo n : all) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (Math.abs(r.centerY() - er.centerY()) > dp(30)) continue;
                if (r.left < er.right - dp(8)) continue;
                if (r.width() < dp(18) || r.width() > dp(75) || r.height() < dp(18) || r.height() > dp(75)) continue;
                if (n.isClickable() || safeText(n.getClassName()).contains("Button") || safeText(n.getClassName()).contains("Image")) {
                    rowIcons.add(n);
                }
            }
            rowIcons.sort(Comparator.comparingInt(a -> {
                Rect r = new Rect();
                a.getBoundsInScreen(r);
                return r.left;
            }));
            if (!rowIcons.isEmpty()) {
                return rowIcons.get(0);
            }
        }
        return null;
    }

    private AccessibilityNodeInfo findFavoritesTab() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(root, all);

        // Priority 1: Exact Douyin Android Favorites tab ("自定义表情" / "已选中，自定义表情" / "收藏")
        // STRICTLY reject sticker grid items ("自定义表情1, 按钮" / "点击添加自定义表情") so we NEVER accidentally send #1!
        for (AccessibilityNodeInfo n : all) {
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.top < screenH * 0.35f || r.top > screenH * 0.64f || r.width() <= 0 || r.height() <= 0) continue;
            if (r.width() > dp(105) || r.height() > dp(85)) continue;
            String d = safeText(n.getContentDescription());
            String t = safeText(n.getText());
            if (d.contains("点击添加") || d.matches(".*自定义表情\\d+.*")) continue;
            String dClean = d.replaceAll("[,，]\\s*按钮$", "").trim();
            if (dClean.equals("自定义表情") || dClean.endsWith("自定义表情")
                || dClean.equals("收藏") || t.equals("收藏") || dClean.endsWith("收藏")) {
                return n;
            }
        }

        // Priority 2: Exact RecyclerView horizontal tab strip inside emoji panel (child 0 = 😀, child 1 = ❤️ Favorites!)
        // Must match RecyclerView itself (NOT its outer LinearLayout wrapper containing the search icon).
        for (AccessibilityNodeInfo n : all) {
            if (!safeText(n.getClassName()).contains("RecyclerView")) continue;
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.top < screenH * 0.35f || r.top > screenH * 0.64f || r.height() < dp(28) || r.height() > dp(85) || r.width() < dp(200)) {
                continue;
            }
            if (n.getChildCount() >= 2) {
                return n.getChild(1);
            }
        }
        return null;
    }

    private List<Rect> findFavoriteStickerTiles(boolean skipLeadingAddButton) {
        List<Rect> tiles = new ArrayList<>();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return tiles;
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(root, all);

        // Find the sticker grid container (RecyclerView/GridView in the bottom half of the screen)
        AccessibilityNodeInfo grid = null;
        int bestArea = 0;
        for (AccessibilityNodeInfo n : all) {
            String cls = safeText(n.getClassName());
            if (!cls.contains("RecyclerView") && !cls.contains("GridView")) continue;
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.top < screenH * 0.45f || r.height() < dp(120) || r.width() < screenW * 0.7f) continue;
            int area = r.width() * r.height();
            if (area > bestArea) {
                bestArea = area;
                grid = n;
            }
        }

        if (grid == null) return tiles;
        Rect gr = new Rect();
        grid.getBoundsInScreen(gr);

        List<AccessibilityNodeInfo> itemNodes = new ArrayList<>();
        for (int i = 0; i < grid.getChildCount(); i++) {
            AccessibilityNodeInfo c = grid.getChild(i);
            if (c == null) continue;
            Rect cr = new Rect();
            c.getBoundsInScreen(cr);
            if (cr.width() >= screenW * 0.14f && cr.width() <= screenW * 0.32f
                && cr.height() >= dp(44) && cr.height() <= dp(140)
                && cr.top >= gr.top - dp(4) && cr.bottom <= gr.bottom + dp(4)) {
                itemNodes.add(c);
            }
        }

        // Visual row-major sort (top-to-bottom, left-to-right)
        itemNodes.sort((a, b) -> {
            Rect ra = new Rect();
            Rect rb = new Rect();
            a.getBoundsInScreen(ra);
            b.getBoundsInScreen(rb);
            if (Math.abs(ra.top - rb.top) > dp(24)) return Integer.compare(ra.top, rb.top);
            return Integer.compare(ra.left, rb.left);
        });

        for (int i = 0; i < itemNodes.size(); i++) {
            AccessibilityNodeInfo item = itemNodes.get(i);
            // Automatically skip leading "+" / 添加 / 管理 slot in Favorites tab
            if (skipLeadingAddButton && i == 0 && looksLikeAddStickerTile(item)) {
                continue;
            }
            Rect cr = new Rect();
            item.getBoundsInScreen(cr);
            tiles.add(cr);
        }
        return tiles;
    }

    private boolean looksLikeAddStickerTile(AccessibilityNodeInfo node) {
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectAllNodes(node, all);
        for (AccessibilityNodeInfo n : all) {
            String d = safeText(n.getContentDescription());
            String t = safeText(n.getText());
            String vid = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName().toLowerCase();
            if (d.contains("添加") || d.contains("管理") || t.contains("添加") || t.equals("+") || vid.contains("add")) {
                return true;
            }
        }
        return false;
    }

    private int scanAndCacheFriends() {
        Set<String> seen = new HashSet<>();
        List<JSONObject> list = new ArrayList<>();
        String prevSig = "";

        for (int round = 0; round < 25 && !stopFlag.get(); round++) {
            List<RowCandidate> rows = scanVisibleConversationRows();
            int added = 0;
            for (RowCandidate row : rows) {
                if (row.isSystem || !seen.add(row.name)) continue;
                added++;
                JSONObject o = new JSONObject();
                try {
                    o.put("name", row.name);
                    o.put("hasSpark", row.hasSpark);
                } catch (Exception ignored) {}
                list.add(o);
            }
            if (hud != null) hud.update("👥 扫描好友中 · 已读取 " + list.size() + " 人");
            if (hasReachedListBottom()) break;
            String curSig = currentViewportSignature();
            if (added == 0 && !curSig.isEmpty() && curSig.equals(prevSig)) break;
            prevSig = curSig;
            if (!scrollConversationListDown()) break;
            sleepInterruptible(300);
        }

        // Spark friends first
        list.sort((a, b) -> Boolean.compare(b.optBoolean("hasSpark"), a.optBoolean("hasSpark")));
        JSONArray arr = new JSONArray();
        for (JSONObject o : list) arr.put(o);
        AppConfig.saveFriendsCache(this, arr);
        LogBus.log("✅ 共读取 " + list.size() + " 位好友/群聊并保存至勾选列表。");
        return list.size();
    }

    private void runNodeDiagnostics() {
        LogBus.log("🔍 开始采集抖音消息列表节点结构...");
        List<RowCandidate> rows = scanVisibleConversationRows();
        LogBus.log("可见会话行数量：" + rows.size());
        for (RowCandidate r : rows) {
            LogBus.log((r.hasSpark ? "🔥[有火花]" : "  [无火花]") + " " + r.name + (r.sparkReason.isEmpty() ? "" : " (" + r.sparkReason + ")"));
        }
        AccessibilityNodeInfo list = findConversationListNode();
        if (list != null) {
            int limit = Math.min(4, list.getChildCount());
            for (int i = 0; i < limit; i++) {
                AccessibilityNodeInfo row = list.getChild(i);
                if (row == null) continue;
                StringBuilder sb = new StringBuilder("ROW#" + i + ": ");
                List<AccessibilityNodeInfo> nodes = new ArrayList<>();
                collectAllNodes(row, nodes);
                for (AccessibilityNodeInfo n : nodes) {
                    String t = safeText(n.getText());
                    String d = safeText(n.getContentDescription());
                    String id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName();
                    if (!t.isEmpty() || !d.isEmpty() || !id.isEmpty()) {
                        String shortId = id.contains("/") ? id.substring(id.indexOf('/') + 1) : id;
                        sb.append("[").append(shortId).append("|t=").append(t).append("|d=").append(d).append("] ");
                    }
                }
                LogBus.log(sb.toString());
            }
        }
    }

    private void scrollConversationListToTop() {
        String prevFirst = "";
        int sameCount = 0;
        for (int i = 0; i < 20 && !stopFlag.get(); i++) {
            List<RowCandidate> rows = scanVisibleConversationRows();
            String first = rows.isEmpty() ? "" : rows.get(0).name;
            if (!first.isEmpty() && first.equals(prevFirst)) {
                sameCount++;
                if (sameCount >= 2) break;
            } else {
                sameCount = 0;
                prevFirst = first;
            }
            AccessibilityNodeInfo list = findConversationListNode();
            boolean scrolled = false;
            if (list != null && list.isScrollable()) {
                scrolled = list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            }
            if (!scrolled) {
                if (i == 0 && !first.isEmpty()) break;
                float cx = screenW * 0.5f;
                if (list != null) {
                    Rect lr = new Rect();
                    list.getBoundsInScreen(lr);
                    if (lr.width() > dp(80)) cx = lr.centerX();
                }
                dispatchSwipe(cx, screenH * 0.30f, cx, screenH * 0.80f, 180);
            }
            sleepInterruptible(160);
        }
        sleepInterruptible(250);
    }

    private boolean hasReachedListBottom() {
        AccessibilityNodeInfo list = findConversationListNode();
        if (list == null) return false;
        int count = list.getChildCount();
        for (int i = Math.max(0, count - 3); i < count; i++) {
            AccessibilityNodeInfo child = list.getChild(i);
            if (child == null) continue;
            List<AccessibilityNodeInfo> nodes = new ArrayList<>();
            collectAllNodes(child, nodes);
            for (AccessibilityNodeInfo n : nodes) {
                String lbl = getNodeLabel(n);
                if (lbl.contains("暂时没有更多") || lbl.contains("没有更多了") || lbl.equals("已经到底了")) {
                    return true;
                }
            }
        }
        return false;
    }

    private String currentViewportSignature() {
        List<RowCandidate> rows = scanVisibleConversationRows();
        if (rows.isEmpty()) return "";
        return rows.get(0).name + "|" + rows.get(rows.size() - 1).name + "|" + rows.size();
    }

    private boolean scrollConversationListDown() {
        // Use a ~62% overlapping no-fling drag at the ACTUAL RecyclerView center X (works on left-pane tablets & phones!)
        AccessibilityNodeInfo list = findConversationListNode();
        if (list != null) {
            Rect lr = new Rect();
            list.getBoundsInScreen(lr);
            int usableH = lr.height();
            if (usableH > dp(180)) {
                float cx = lr.centerX();
                float startY = lr.bottom - Math.min(dp(55), usableH * 0.10f);
                float endY = startY - usableH * 0.62f;
                if (endY < lr.top + dp(20)) endY = lr.top + dp(20);
                return dispatchSwipeNoFling(cx, startY, cx, endY, 340);
            }
        }
        return dispatchSwipeNoFling(screenW * 0.5f, screenH * 0.72f, screenW * 0.5f, screenH * 0.34f, 340);
    }

    private boolean dispatchSwipeNoFling(float x1, float y1, float x2, float y2, long moveMs) {
        Path movePath = new Path();
        movePath.moveTo(x1, y1);
        movePath.lineTo(x2, y2);
        GestureDescription.StrokeDescription s1 =
            new GestureDescription.StrokeDescription(movePath, 0, moveMs, true);
        GestureDescription gd1 = new GestureDescription.Builder().addStroke(s1).build();

        CountDownLatch latch1 = new CountDownLatch(1);
        final boolean[] ok1 = {false};
        boolean sent1 = dispatchGesture(gd1, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gd) { ok1[0] = true; latch1.countDown(); }
            @Override public void onCancelled(GestureDescription gd) { latch1.countDown(); }
        }, null);
        if (!sent1) return false;
        try { latch1.await(moveMs + 600, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        if (!ok1[0]) return false;

        // Hold finger stationary for 110ms before lifting so VelocityTracker resets to 0 (zero fling!)
        Path holdPath = new Path();
        holdPath.moveTo(x2, y2);
        holdPath.lineTo(x2, y2);
        GestureDescription.StrokeDescription s2 = s1.continueStroke(holdPath, 0, 110, false);
        GestureDescription gd2 = new GestureDescription.Builder().addStroke(s2).build();

        CountDownLatch latch2 = new CountDownLatch(1);
        final boolean[] ok2 = {false};
        boolean sent2 = dispatchGesture(gd2, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gd) { ok2[0] = true; latch2.countDown(); }
            @Override public void onCancelled(GestureDescription gd) { latch2.countDown(); }
        }, null);
        if (!sent2) return true;
        try { latch2.await(500, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        return ok2[0];
    }

    private void clickNodeOrGesture(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        for (int i = 0; i < 4 && cur != null; i++) {
            if (cur.isClickable()) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            }
            cur = cur.getParent();
        }
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        dispatchTap(r.centerX(), r.centerY());
    }

    private boolean dispatchTap(float x, float y) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription gd = new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(p, 0, 55))
            .build();
        CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = {false};
        boolean sent = dispatchGesture(gd, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gestureDescription) {
                ok[0] = true;
                latch.countDown();
            }
            @Override public void onCancelled(GestureDescription gestureDescription) {
                latch.countDown();
            }
        }, null);
        if (!sent) return false;
        try { latch.await(800, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        return ok[0];
    }

    private boolean dispatchSwipe(float x1, float y1, float x2, float y2, long durationMs) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        GestureDescription gd = new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(p, 0, durationMs))
            .build();
        CountDownLatch latch = new CountDownLatch(1);
        final boolean[] ok = {false};
        boolean sent = dispatchGesture(gd, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gestureDescription) {
                ok[0] = true;
                latch.countDown();
            }
            @Override public void onCancelled(GestureDescription gestureDescription) {
                latch.countDown();
            }
        }, null);
        if (!sent) return false;
        try { latch.await(durationMs + 600, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        return ok[0];
    }

    private boolean matchesPatterns(String name, List<String> patterns) {
        for (String p : patterns) {
            if (p != null && !p.isEmpty() && (name.equals(p) || name.contains(p))) return true;
        }
        return false;
    }

    private void collectAllNodes(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out) {
        if (node == null || out.size() > 6000) return;
        out.add(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            collectAllNodes(node.getChild(i), out);
        }
    }

    private String getNodeLabel(AccessibilityNodeInfo node) {
        String t = safeText(node.getText());
        if (!t.isEmpty()) return t;
        return safeText(node.getContentDescription());
    }

    private String safeText(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }

    private int dp(int v) {
        return (int) (v * density);
    }

    private void sleepInterruptible(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end && !stopFlag.get()) {
            try {
                Thread.sleep(Math.min(100, Math.max(10, end - System.currentTimeMillis())));
            } catch (InterruptedException ignored) {
                break;
            }
        }
    }
}
