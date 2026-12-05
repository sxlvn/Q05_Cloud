package ru.q05cloud.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Будильник канала: пока машина спит (PM: suspend entry deep), Android не работает
 * и канал молчит. RTC-будильник поднимает систему на несколько секунд — этого
 * хватает, чтобы опросить тему, исполнить команду и снова уснуть.
 *
 * Ставится из RemoteService при каждом старте, если в remote-conf задано
 * wake=<минуты>.
 */
public class WakeReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        try { Booker.init(ctx); } catch (Throwable ignored) { }
        // Сначала планируем следующий подъём: если дальше что-то упадёт,
        // цепочка будильников не оборвётся (как heartbeat у стороннего приложения).
        try { schedule(ctx); } catch (Throwable ignored) { }
        try {
            Booker.appendLog("[remote] будильник: просыпаюсь");
            SocGuard.refresh(ctx);
            if (SocGuard.blocked(ctx)) {
                Booker.appendLog("[remote] заряд " + SocGuard.known(ctx) + "% — подъём пропущен");
                return;
            }
            // Как у стороннего приложения: на стоянке не гасим сервис после пробуждения,
            // иначе система тут же засыпает и команда ждёт минуты.
            Boolean ignition = Body.ignitionOn(ctx);
            if (Boolean.FALSE.equals(ignition) && !SocGuard.blocked(ctx)) {
                RemoteService.start(ctx);
            } else {
                RemoteService.startOnce(ctx);
            }
        } catch (Throwable t) {
            Booker.appendLog("[remote] будильник ERR " + t);
        }
    }

    /** Поставить следующий будильник (или снять, если wake=0). */
    public static void schedule(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent i = new Intent(ctx, WakeReceiver.class);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 42, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        int min = Remote.wakeMin();
        if (min <= 0) {
            am.cancel(pi);
            pi.cancel();
            return;
        }
        // При низком заряде поднимаемся реже, чтобы не высаживать батарею.
        if (SocGuard.blocked(ctx)) min = Math.max(min, 30);
        // Как RTC_HEARTBEAT у стороннего приложения: относительный будильник (ELAPSED),
        // он продолжает идти и во сне, и при смене системного времени.
        long at = android.os.SystemClock.elapsedRealtime() + min * 60_000L;
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            Booker.appendLog("[remote] следующий подъём через " + min + " мин");
        } catch (Throwable t) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
                Booker.appendLog("[remote] подъём (неточный) через " + min + " мин");
            } catch (Throwable t2) {
                Booker.appendLog("[remote] будильник не поставился: " + t2);
            }
        }
    }
}
