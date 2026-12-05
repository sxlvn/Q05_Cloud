package ru.q05cloud.app;

import android.content.Context;
import android.os.PowerManager;

/**
 * Периодическое удержание головы, как у стороннего приложения.
 *
 * Их демон держит PARTIAL_WAKE_LOCK без таймаута и раз в ~120 секунд заново
 * утверждает состояние: сбрасывает sys.tbox.sleep, ставит «важную задачу» и
 * свойства CAN. Наш прежний hold был разовым — после него система засыпала.
 *
 * Включается флагом /data/local/tmp/q05-keepawake, команда keepawake on|off.
 */
final class KeepAwake {

    static final String FLAG = "/data/local/tmp/q05-keepawake";
    private static final long PERIOD_MS = 60000L;
    private static volatile boolean running;
    private static PowerManager.WakeLock lock;

    private KeepAwake() { }

    static boolean enabled() {
        return Booker.sh("ls " + FLAG + " 2>/dev/null").contains("q05-keepawake");
    }

    static synchronized String setEnabled(Context ctx, boolean on) {
        if (on) {
            Booker.sh("touch " + FLAG);
            start(ctx);
            return "удержание: включено (периодическое)";
        }
        Booker.sh("rm -f " + FLAG);
        stop(ctx);
        return "удержание: выключено";
    }

    static synchronized void start(Context ctx) {
        if (running) return;
        running = true;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                loop(app);
            }
        }, "q05-keepawake").start();
    }

    static synchronized void stop(Context ctx) {
        running = false;
        try {
            if (lock != null && lock.isHeld()) lock.release();
        } catch (Throwable ignored) { }
        lock = null;
        try {
            WtPower.setEssentialTask(0);
        } catch (Throwable ignored) { }
        Booker.appendLog("[keepawake] остановлено");
    }

    /** Вызывается при старте сервиса: если флаг стоит — продолжаем удержание. */
    static void resumeIfEnabled(Context ctx) {
        if (enabled()) start(ctx);
    }

    private static void loop(Context ctx) {
        Booker.appendLog("[keepawake] старт, период " + (PERIOD_MS / 1000) + " с");
        while (running) {
            try {
                // При низком заряде не держим машину бодрой: как у стороннего приложения,
                // сначала батарея, потом мгновенный отклик.
                if (SocGuard.blocked(ctx)) {
                    Booker.appendLog("[keepawake] заряд " + SocGuard.known(ctx)
                            + "% — отпускаю удержание");
                    stop(ctx);
                    return;
                }
                acquire(ctx);
                Booker.sh("setprop sys.tbox.sleep 0");
                WtPower.setEssentialTask(1);
                // Раз в минуту подтверждаем удержание, как стороннего приложения:
                // иначе система может позже уйти в IPO и погасить фреймворк.
                try {
                    if (Hold.enabled() && Boolean.FALSE.equals(Body.ignitionOn(ctx))) {
                        Hold.apply(ctx, "подтверждение удержания");
                    }
                } catch (Throwable ignored) { }
                // CAN-свойства пишем только по явному флагу: в прошлый раз
                // похоже, что одно из них включало климат.
                if (Cloud.keepCanProps()) Body.keepAliveProps(ctx, true);
                Booker.appendLog("[keepawake] состояние подтверждено"
                        + (Cloud.keepCanProps() ? " (can)" : ""));
            } catch (Throwable t) {
                Booker.appendLog("[keepawake] ERR " + t);
            }
            try { Thread.sleep(PERIOD_MS); } catch (Throwable ignored) { }
        }
    }

    private static void acquire(Context ctx) {
        try {
            if (lock == null) {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm == null) return;
                lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "q05:keepawake");
                lock.setReferenceCounted(false);
            }
            if (!lock.isHeld()) lock.acquire();
        } catch (Throwable t) {
            Booker.appendLog("[keepawake] wakelock ERR " + t);
        }
    }
}
