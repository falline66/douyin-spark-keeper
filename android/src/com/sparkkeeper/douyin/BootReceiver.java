package com.sparkkeeper.douyin;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        AppConfig cfg = AppConfig.load(context);
        if (cfg.scheduleEnabled) {
            ScheduleManager.scheduleDaily(context, cfg.scheduleTime);
        }
    }
}
