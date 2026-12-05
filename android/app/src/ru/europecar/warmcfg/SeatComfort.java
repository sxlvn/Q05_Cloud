package ru.q05cloud.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/**
 * Автозапуск подогрева/вентиляции сидений с таймером.
 *
 * Конфиг: /data/local/tmp/seat-comfort
 *   enabled=1
 *   driver_heat=0..3 driver_vent=0..3 driver_min=0..60
 *   passenger_heat=0..3 passenger_vent=0..3 passenger_min=0..60
 *
 * Водитель — area 1, пассажир — area 4 (как в com.wt.airconditioner).
 * Таймер 0 — не выключать автоматически.
 */
public final class SeatComfort {

    public static final String CONF = "/data/local/tmp/seat-comfort";
    public static final int DRIVER = 1;
    public static final int PASSENGER = 4;

    private SeatComfort() { }

    public static final class Cfg {
        public boolean enabled = false;
        public int driverHeat = 0;
        public int driverVent = 0;
        public int driverMin = 0;
        public int passengerHeat = 0;
        public int passengerVent = 0;
        public int passengerMin = 0;
    }

    public static Cfg load() {
        Cfg c = new Cfg();
        String s = Booker.sh("cat " + CONF + " 2>/dev/null").trim();
        if (s.isEmpty()) return c;
        for (String line : s.split("\\n")) {
            int i = line.indexOf('=');
            if (i < 0) continue;
            String k = line.substring(0, i).trim();
            String v = line.substring(i + 1).trim();
            try {
                if ("enabled".equals(k)) c.enabled = !"0".equals(v);
                else if ("driver_heat".equals(k)) c.driverHeat = clampLevel(v);
                else if ("driver_vent".equals(k)) c.driverVent = clampLevel(v);
                else if ("driver_min".equals(k)) c.driverMin = clampMin(v);
                else if ("passenger_heat".equals(k)) c.passengerHeat = clampLevel(v);
                else if ("passenger_vent".equals(k)) c.passengerVent = clampLevel(v);
                else if ("passenger_min".equals(k)) c.passengerMin = clampMin(v);
            } catch (Throwable ignored) { }
        }
        return c;
    }

    public static void saveAsync(final Cfg c) {
        final Cfg copy = new Cfg();
        copy.enabled = c.enabled;
        copy.driverHeat = c.driverHeat;
        copy.driverVent = c.driverVent;
        copy.driverMin = c.driverMin;
        copy.passengerHeat = c.passengerHeat;
        copy.passengerVent = c.passengerVent;
        copy.passengerMin = c.passengerMin;
        Booker.bg(new Runnable() {
            public void run() { save(copy); }
        });
    }

    public static void save(Cfg c) {
        Booker.sh("printf 'enabled=" + (c.enabled ? 1 : 0)
                + "\\ndriver_heat=" + clamp(c.driverHeat, 0, 3)
                + "\\ndriver_vent=" + clamp(c.driverVent, 0, 3)
                + "\\ndriver_min=" + clamp(c.driverMin, 0, 60)
                + "\\npassenger_heat=" + clamp(c.passengerHeat, 0, 3)
                + "\\npassenger_vent=" + clamp(c.passengerVent, 0, 3)
                + "\\npassenger_min=" + clamp(c.passengerMin, 0, 60)
                + "\\n' > " + CONF + "; chmod 666 " + CONF);
    }

    public static String applyAndSchedule(Context ctx) {
        return apply(ctx, load(), true);
    }

    public static String applyNow(Context ctx, Cfg c) {
        return apply(ctx, c, true);
    }

    private static String apply(Context ctx, Cfg c, boolean schedule) {
        if (!c.enabled) {
            cancel(ctx, DRIVER);
            cancel(ctx, PASSENGER);
            return "выключено";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(one(ctx, "водитель", DRIVER, c.driverHeat, c.driverVent,
                c.driverMin, schedule));
        sb.append("; ").append(one(ctx, "пассажир", PASSENGER, c.passengerHeat,
                c.passengerVent, c.passengerMin, schedule));
        return sb.toString();
    }

    private static String one(Context ctx, String name, int area, int heat, int vent,
                              int minutes, boolean schedule) {
        StringBuilder sb = new StringBuilder(name).append(": ");
        String h = Air.setSeatHeatLevel(area, clamp(heat, 0, 3));
        String v = Air.setSeatVentLevel(area, clamp(vent, 0, 3));
        boolean hOk = ok(h), vOk = ok(v);
        sb.append("подогрев=").append(hOk ? heat : "ошибка")
          .append(" вентиляция=").append(vOk ? vent : "ошибка");
        if (schedule) {
            if ((hOk || vOk) && minutes > 0 && (heat > 0 || vent > 0)) {
                schedule(ctx, area, minutes);
                sb.append(" таймер=").append(minutes).append("м");
            } else {
                cancel(ctx, area);
                sb.append(" без таймера");
            }
        }
        return sb.toString();
    }

    private static boolean ok(String reply) {
        return reply != null && reply.contains("code=000000");
    }

    private static void schedule(Context ctx, int area, int minutes) {
        Intent i = new Intent(ctx, SeatOffReceiver.class).putExtra("area", area);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 700 + area, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long at = System.currentTimeMillis() + minutes * 60000L;
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (Throwable t) {
            am.set(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    private static void cancel(Context ctx, int area) {
        Intent i = new Intent(ctx, SeatOffReceiver.class).putExtra("area", area);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 700 + area, i,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am != null && pi != null) {
            am.cancel(pi);
            pi.cancel();
        }
    }

    private static int clampLevel(String s) {
        return clamp(Integer.parseInt(s.trim()), 0, 3);
    }

    private static int clampMin(String s) {
        return clamp(Integer.parseInt(s.trim()), 0, 60);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
