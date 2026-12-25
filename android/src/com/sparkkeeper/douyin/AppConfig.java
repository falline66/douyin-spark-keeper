package com.sparkkeeper.douyin;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class AppConfig {
    private static final String PREF = "douyin_spark_keeper_prefs";

    public int stickerIndex = 4;
    public String sendMode = "all_spark"; // "all_spark" | "whitelist"
    public boolean whitelistRequireSpark = true;
    public double minDelaySec = 1.2;
    public double maxDelaySec = 2.2;
    public int countdownSec = 10;
    public String scheduleTime = "00:01";
    public boolean scheduleEnabled = false;
    public List<String> blacklist = new ArrayList<>();
    public List<String> whitelist = new ArrayList<>();

    public static AppConfig load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        AppConfig c = new AppConfig();
        c.stickerIndex = Math.max(1, sp.getInt("stickerIndex", 4));
        c.sendMode = sp.getString("sendMode", "all_spark");
        c.whitelistRequireSpark = sp.getBoolean("whitelistRequireSpark", true);
        c.minDelaySec = Double.longBitsToDouble(sp.getLong("minDelaySec", Double.doubleToRawLongBits(1.2)));
        c.maxDelaySec = Double.longBitsToDouble(sp.getLong("maxDelaySec", Double.doubleToRawLongBits(2.2)));
        c.countdownSec = Math.max(3, sp.getInt("countdownSec", 10));
        c.scheduleTime = sp.getString("scheduleTime", "00:01");
        c.scheduleEnabled = sp.getBoolean("scheduleEnabled", false);
        c.blacklist = jsonToList(sp.getString("blacklist", "[]"));
        c.whitelist = jsonToList(sp.getString("whitelist", "[]"));
        return c;
    }

    public void save(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit()
            .putInt("stickerIndex", stickerIndex)
            .putString("sendMode", sendMode)
            .putBoolean("whitelistRequireSpark", whitelistRequireSpark)
            .putLong("minDelaySec", Double.doubleToRawLongBits(minDelaySec))
            .putLong("maxDelaySec", Double.doubleToRawLongBits(maxDelaySec))
            .putInt("countdownSec", countdownSec)
            .putString("scheduleTime", scheduleTime)
            .putBoolean("scheduleEnabled", scheduleEnabled)
            .putString("blacklist", listToJson(blacklist))
            .putString("whitelist", listToJson(whitelist))
            .apply();
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("stickerIndex", stickerIndex);
            o.put("sendMode", sendMode);
            o.put("whitelistRequireSpark", whitelistRequireSpark);
            o.put("minDelaySec", minDelaySec);
            o.put("maxDelaySec", maxDelaySec);
            o.put("countdownSec", countdownSec);
            o.put("scheduleTime", scheduleTime);
            o.put("scheduleEnabled", scheduleEnabled);
            o.put("blacklist", new JSONArray(blacklist));
            o.put("whitelist", new JSONArray(whitelist));
        } catch (Exception ignored) {}
        return o;
    }

    public static String todayKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public static Set<String> getTodaySentSet(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String day = sp.getString("sent_day", "");
        if (!todayKey().equals(day)) {
            return new HashSet<>();
        }
        return new HashSet<>(jsonToList(sp.getString("sent_names", "[]")));
    }

    public static void markSentToday(Context ctx, String name) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String today = todayKey();
        Set<String> set = getTodaySentSet(ctx);
        set.add(name);
        sp.edit()
            .putString("sent_day", today)
            .putString("sent_names", listToJson(new ArrayList<>(set)))
            .apply();
    }

    public static int clearTodaySent(Context ctx) {
        int count = getTodaySentSet(ctx).size();
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit().remove("sent_day").remove("sent_names").apply();
        return count;
    }

    public static JSONArray loadFriendsCache(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        try {
            return new JSONArray(sp.getString("friends_cache", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static void saveFriendsCache(Context ctx, JSONArray friends) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit().putString("friends_cache", friends.toString()).apply();
    }

    public static int loadStickerCount(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        return Math.max(0, sp.getInt("sticker_total_count", 0));
    }

    public static void saveStickerCount(Context ctx, int count) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit().putInt("sticker_total_count", Math.max(0, count)).apply();
    }

    public static File getStickerThumbDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "sticker_thumbs");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File getStickerThumbFile(Context ctx, int index1Based) {
        return new File(getStickerThumbDir(ctx), "sticker_" + index1Based + ".png");
    }

    public static void clearStickerThumbs(Context ctx) {
        File dir = getStickerThumbDir(ctx);
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) f.delete();
        }
        saveStickerCount(ctx, 0);
    }

    public static List<String> splitNames(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        String[] parts = raw.replace("，", ",").split(",");
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty() && !out.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }

    private static List<String> jsonToList(String json) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                String v = arr.optString(i, "").trim();
                if (!v.isEmpty()) out.add(v);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static String listToJson(List<String> list) {
        return new JSONArray(list).toString();
    }
}
