package com.sparkkeeper.douyin;

import android.util.Log;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class LogBus {
    public interface Listener {
        void onLog(String line);
        void onProgress(int scanned, int matched, int sent);
        void onDone(boolean hasError, String statusText, String toast);
    }

    private static final List<String> HISTORY = new ArrayList<>();
    private static volatile Listener listener;

    public static synchronized void setListener(Listener l) {
        listener = l;
    }

    public static synchronized List<String> getHistory() {
        return new ArrayList<>(HISTORY);
    }

    public static synchronized String getHistoryText() {
        StringBuilder sb = new StringBuilder();
        for (String line : HISTORY) {
            sb.append(line).append("\n");
        }
        return sb.toString();
    }

    public static synchronized void clear() {
        HISTORY.clear();
    }

    public static void log(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String line = "[" + ts + "] " + msg;
        Log.i("SparkKeeper", line);
        Listener l;
        synchronized (LogBus.class) {
            HISTORY.add(line);
            if (HISTORY.size() > 300) {
                HISTORY.remove(0);
            }
            l = listener;
        }
        if (l != null) {
            l.onLog(line);
        }
    }

    public static void progress(int scanned, int matched, int sent) {
        Listener l = listener;
        if (l != null) {
            l.onProgress(scanned, matched, sent);
        }
    }

    public static void done(boolean hasError, String statusText, String toast) {
        Listener l = listener;
        if (l != null) {
            l.onDone(hasError, statusText, toast);
        }
    }

    public static String toJsonString(JSONObject obj) {
        return obj == null ? "{}" : obj.toString();
    }
}
