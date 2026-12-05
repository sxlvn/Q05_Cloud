package ru.q05cloud.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/**
 * Сторож озвучки: раз в час (без принудительного пробуждения, RTC) проверяем,
 * что VoiceService жив, и поднимаем, если система его всё-таки придушила.
 * Дополнительно то же делается по событиям питания и после загрузки.
 */
public final class Watch {

    public static final String ACTION_TICK = "ru.q05cloud.app.WATCH";
    private static final long PERIOD_MS = 60 * 60 * 1000L;   // час
    private static final int REQ = 41;

    private Watch() { }

    public static void schedule(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            am.setInexactRepeating(AlarmManager.RTC,
                    System.currentTimeMillis() + PERIOD_MS, PERIOD_MS, pending(ctx));
        } catch (Throwable t) {
            Booker.appendLog("[сторож] не смог поставить будильник: " + t);
        }
    }

    private static PendingIntent pending(Context ctx) {
        Intent i = new Intent(ctx, WatchReceiver.class).setAction(ACTION_TICK);
        return PendingIntent.getBroadcast(ctx, REQ, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
