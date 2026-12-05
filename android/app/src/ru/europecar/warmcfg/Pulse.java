package ru.q05cloud.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/**
 * Импульс пробуждения по RTC-будильнику, как «SchedAlarm» у демона стороннего приложения.
 *
 * Зачем: даже если канал порвался и система усыпила процесс, точный будильник
 * поднимает голову, приложение выходит на связь, отчитывается в облако и снова
 * спит. Период задаётся в remote-conf ключом pulse (минуты), 0 выключает.
 */
final class Pulse {

    static final String ACTION = "ru.q05cloud.app.PULSE";
    private static final int REQ = 57;

    private Pulse() { }

    static void schedule(Context ctx) {
        int minutes = Cloud.pulseMinutes();
        // Как у стороннего приложения: при низком заряде батареи не будим машину часто.
        if (SocGuard.blocked(ctx)) {
            int soc = SocGuard.known(ctx);
            minutes = Math.max(minutes, 60);
            Booker.appendLog("[pulse] заряд " + soc + "% — бужу реже (раз в " + minutes + " мин)");
        }
        schedule(ctx, minutes);
    }

    static void schedule(Context ctx, int minutes) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = pending(ctx);
            if (minutes <= 0) {
                am.cancel(pi);
                return;
            }
            long at = System.currentTimeMillis() + minutes * 60000L;
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            Booker.appendLog("[pulse] следующий через " + minutes + " мин");
        } catch (Throwable t) {
            Booker.appendLog("[pulse] ERR " + t);
        }
    }

    /** Страховочный неточный повторяющийся будильник: не теряется после
     *  падения процесса и переживает сбой приложения. */
    static void scheduleBackup(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(ctx, PulseReceiver.class).setAction("ru.q05cloud.app.BACKUP");
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 58, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    android.os.SystemClock.elapsedRealtime() + 5 * 60_000L, 5 * 60_000L, pi);
        } catch (Throwable ignored) { }
    }

    private static PendingIntent pending(Context ctx) {
        Intent i = new Intent(ctx, PulseReceiver.class).setAction(ACTION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, REQ, i, flags);
    }
}
