package com.sparkkeeper.douyin;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

public class AlarmReceiver extends BroadcastReceiver {
    private static final String CHANNEL_ID = "spark_daily_alarm";

    @Override
    public void onReceive(Context context, Intent intent) {
        AppConfig cfg = AppConfig.load(context);
        // Re-schedule next day's alarm right away
        if (cfg.scheduleEnabled) {
            ScheduleManager.scheduleDaily(context, cfg.scheduleTime);
        }

        // If user already sent manually/automatically today, skip automatic trigger silently!
        if (!AppConfig.getTodaySentSet(context).isEmpty()) {
            LogBus.log("ℹ️ 今日已发送过续火花，自动定时任务已跳过。");
            return;
        }

        Intent cdIntent = new Intent(context, CountdownActivity.class);
        cdIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        cdIntent.putExtra("preview", false);

        // If overlay permission granted, launch the 10-second Liquid Glass Countdown screen directly!
        if (Settings.canDrawOverlays(context)) {
            try {
                context.startActivity(cdIntent);
                return;
            } catch (Exception ignored) {}
        }

        // Fallback: high-priority heads-up notification with fullScreenIntent
        showHeadsUpNotification(context, cdIntent);
    }

    private void showHeadsUpNotification(Context ctx, Intent target) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "每日续火花提醒", NotificationManager.IMPORTANCE_HIGH
            );
            nm.createNotificationChannel(ch);
        }
        PendingIntent pi = PendingIntent.getActivity(
            ctx, 20260002, target,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(ctx, CHANNEL_ID)
            : new Notification.Builder(ctx);
        nb.setSmallIcon(R.mipmap.ic_launcher)
          .setContentTitle("🔥 抖音自动续火花提醒")
          .setContentText("点击进入 10 秒倒计时自动续火花，或划掉取消")
          .setAutoCancel(true)
          .setContentIntent(pi)
          .setFullScreenIntent(pi, true);
        nm.notify(20260002, nb.build());
    }
}
