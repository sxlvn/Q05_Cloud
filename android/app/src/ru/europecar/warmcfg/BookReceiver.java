package ru.q05cloud.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public class BookReceiver extends BroadcastReceiver {

    /** Пауза перед аварийным повтором брони, если первый вызов не прошёл. */
    public static final int DELAY_MIN = 5;

    /** Только для отладки: `am broadcast -n …/.BookReceiver -a ru.q05cloud.app.SIMBOOT`. */
    public static final String ACTION_SIMBOOT = "ru.q05cloud.app.SIMBOOT";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        try { Booker.init(ctx); } catch (Throwable ignored) { }
        if (intent == null) return;
        String action = intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || ACTION_SIMBOOT.equals(action)
                || "android.intent.action.LOCKED_BOOT_COMPLETED".equals(action)
                || "com.mediatek.intent.action.ACTION_BOOT_HU".equals(action)
                || "android.intent.action.ACTION_BOOT_HU".equals(action)
                || "android.intent.action.CUSTOM_BOOT_COMPLETED".equals(action)
                || "android.intent.action.USER_PRESENT".equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action);
        boolean retry = intent.getBooleanExtra("retry", false);

        // Обновление приложения: бронь и режимы не трогаем, только поднимаем озвучку.
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            VoiceService.start(ctx);
            RemoteService.start(ctx);
            Watch.schedule(ctx);
            return;
        }

        if (boot) {
            // Будильники ставим сразу после загрузки, до старта сервисов:
            // даже если сервис не поднимется, цепочка пробуждений жива.
            try { WakeReceiver.schedule(ctx); } catch (Throwable ignored) { }
            try { Pulse.schedule(ctx); } catch (Throwable ignored) { }
            try { Pulse.scheduleBackup(ctx); } catch (Throwable ignored) { }
            // Всё сразу после старта машины, по очереди:
            // ADB → режим → климат → бронь (бронь ставит BookService).
            start(ctx, true, true, false);
            // Озвучка событий зарядки — отдельный долгоживущий сервис.
            VoiceService.start(ctx);
            // Внешний канал управления (ntfy) — тоже долгоживущий.
            RemoteService.start(ctx);
            // Сторож: раз в час проверяет, что озвучка жива.
            Watch.schedule(ctx);
        } else if (retry) {
            // только аварийный повтор брони
            start(ctx, true, false, true);
        }
    }

    private static void start(Context ctx, boolean auto, boolean immediate, boolean retry) {
        Intent svc = new Intent(ctx, BookService.class);
        svc.putExtra("auto", auto);
        svc.putExtra("immediate", immediate);
        svc.putExtra("retry", retry);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(svc);
            } else {
                ctx.startService(svc);
            }
        } catch (Throwable t) {
            Booker.appendLog("не смог запустить сервис: " + t);
        }
    }

    /** Однократный (не каскадный) повтор установки брони. */
    public static void scheduleAfterBoot(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = pending(ctx);
        long at = System.currentTimeMillis() + DELAY_MIN * 60_000L;
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            Booker.appendLog("повтор брони через " + DELAY_MIN + " мин (" +
                    new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                            .format(new java.util.Date(at)) + ")");
        } catch (Throwable t) {
            Booker.appendLog("не смог поставить будильник: " + t);
        }
    }

    public static PendingIntent pending(Context ctx) {
        Intent i = new Intent(ctx, BookReceiver.class);
        i.putExtra("retry", true);
        return PendingIntent.getBroadcast(ctx, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Снять отложенный повтор, если бронь уже встала или отменена. */
    public static void cancelPending(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent i = new Intent(ctx, BookReceiver.class);
        i.putExtra("retry", true);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 0, i,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pi != null) {
            am.cancel(pi);
            pi.cancel();
        }
    }
}
