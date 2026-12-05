package ru.q05cloud.app;

import android.content.Context;

import java.util.Calendar;
import java.util.Locale;

/**
 * Два таймера климата: утренний и вечерний, с выбором дней недели.
 *
 * Формат файла /data/local/tmp/climate-timers (по строке на таймер):
 *   t1=07:30|12345|1|22.5
 * где 07:30 — время, 12345 — дни (1=пн … 7=вс), 1/0 — включён, 22.5 — температура.
 */
public final class Timers {

    public static final String FILE = "/data/local/tmp/climate-timers";
    private static final String AUTO_OFF = "/data/local/tmp/climate-autooff";
    private static final String FIRED = "/data/local/tmp/climate-lastfired";
    private static String firedCache = "";
    private static long dbgAt = 0;
    private static long firedReadAt = 0;

    private static void Bookerrun(String key) {
        Booker.sh("echo " + key + " > " + FIRED + " 2>/dev/null");
    }

    private Timers() { }

    /** Значение по индексу 1 или 2: "07:30|12345|1|22.5" или null. */
    public static String get(int idx) {
        try {
            String out = Booker.sh("cat " + FILE + " 2>/dev/null | grep '^t" + idx + "=' | cut -d= -f2");
            out = out == null ? "" : out.trim();
            return out.isEmpty() ? null : out;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Разобрать строку таймера в поля. */
    public static String[] parse(String raw) {
        if (raw == null) return null;
        String[] p = raw.split("\\|");
        if (p.length < 4) return null;
        return p;
    }

    /** Сохранить таймер: hhmm, дни (например "12345"), вкл/выкл, температура. */
    public static String set(int idx, String hhmm, String days, boolean on, float temp) {
        return set(idx, hhmm, days, on, temp, 30);
    }

    /** Сохранить таймер с длительностью работы климата в минутах. */
    public static String set(int idx, String hhmm, String days, boolean on, float temp, int minutes) {
        String line = hhmm + "|" + (days == null || days.isEmpty() ? "1234567" : days)
                + "|" + (on ? 1 : 0) + "|" + String.format(Locale.US, "%.1f", temp)
                + "|" + Math.max(5, Math.min(180, minutes));
        try {
            String cur = Booker.sh("cat " + FILE + " 2>/dev/null");
            StringBuilder sb = new StringBuilder();
            if (cur != null) {
                for (String l : cur.split("\n")) {
                    if (l == null) continue;
                    String s = l.trim();
                    if (s.isEmpty() || s.startsWith("t" + idx + "=")) continue;
                    sb.append(s).append("\n");
                }
            }
            sb.append("t").append(idx).append("=").append(line).append("\n");
            String b64 = android.util.Base64.encodeToString(
                    sb.toString().getBytes("UTF-8"), android.util.Base64.NO_WRAP);
            Booker.sh("echo " + b64 + " | base64 -d > " + FILE + " 2>/dev/null");
            return "таймер " + idx + ": " + hhmm + " дни " + days + (on ? "" : " (выкл)");
        } catch (Throwable t) {
            return "таймер " + idx + ": ошибка " + t;
        }
    }

    public static String off(int idx) {
        return set(idx, "07:30", "1234567", false, Climate.temp());
    }

    /** Проверка расписания; вызывается в цикле сервиса. */
    public static void check(Context ctx) {
        try {
            Calendar c = Calendar.getInstance();
            int dow = c.get(Calendar.DAY_OF_WEEK);            // 1=вс … 7=сб
            int iso = dow == Calendar.SUNDAY ? 7 : dow - 1;   // 1=пн … 7=вс
            String now = String.format(Locale.US, "%02d:%02d",
                    c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
            String date = String.format(Locale.US, "%04d-%02d-%02d",
                    c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));

            for (int idx = 1; idx <= 2; idx++) {
                String[] p = parse(get(idx));
                if (p == null) continue;
                String hhmm = p[0].trim();
                String days = p[1].trim();
                boolean enabled = "1".equals(p[2].trim());
                if (!enabled) continue;
                if (!days.contains(String.valueOf(iso))) continue;

                // Не ждём точного совпадения минуты: машина может проснуться позже.
                // Срабатываем, если время таймера наступило не более часа назад.
                int target;
                try {
                    String[] hm = hhmm.split(":");
                    target = Integer.parseInt(hm[0].trim()) * 60 + Integer.parseInt(hm[1].trim());
                } catch (Throwable t) {
                    continue;
                }
                int nowMin = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
                int late = nowMin - target;
                if (System.currentTimeMillis() - dbgAt > 60000) {
                    dbgAt = System.currentTimeMillis();
                    Booker.appendLog("[timer] проверка " + idx + ": " + hhmm + " days=" + days
                            + " now=" + now + " late=" + late + " fired=" + firedCache);
                }
                if (late < 0 || late > 60) continue;

                String key = "t" + idx + "@" + date + " " + hhmm;
                long nowMs = System.currentTimeMillis();
                if (nowMs - firedReadAt > 60000) {
                    firedCache = Booker.sh("cat " + FIRED + " 2>/dev/null").trim();
                    firedReadAt = nowMs;
                }
                if (key.equals(firedCache)) continue;
                // Как у стороннего приложения: при низком заряде прогреваем машину только
                // когда разрешит владелец, а не по расписанию.
                if (SocGuard.blocked(ctx)) {
                    Booker.appendLog("[timer] заряд " + SocGuard.known(ctx) + "% — прогрев пропущен");
                    continue;
                }
                firedCache = key;
                firedReadAt = nowMs;
                Bookerrun(key);

                float temp;
                try { temp = Float.parseFloat(p[3].trim()); } catch (Throwable t) { temp = Climate.temp(); }
                Climate.save(true, temp, Climate.seat());
                String r = Climate.start(ctx);
                int mins = 30;
                try { mins = Integer.parseInt(p[4].trim()); } catch (Throwable ignored) { }
                long stopAt = System.currentTimeMillis() / 1000 + Math.max(5, Math.min(180, mins)) * 60L;
                Booker.sh("echo " + stopAt + " > " + AUTO_OFF + " 2>/dev/null");
                Booker.appendLog("[timer] климат " + idx + " в " + now + " на " + mins + " мин: " + r);
            }
        } catch (Throwable t) {
            Booker.appendLog("[timer] ERR " + t);
        }
    }

    /** Выключить климат, когда истекла заданная длительность. */
    public static void checkAutoOff(Context ctx) {
        try {
            String raw = Booker.sh("cat " + AUTO_OFF + " 2>/dev/null").trim();
            if (raw.isEmpty()) return;
            long stopAt = Long.parseLong(raw);
            if (System.currentTimeMillis() / 1000 < stopAt) return;
            Booker.sh("rm -f " + AUTO_OFF + " 2>/dev/null");
            String r = Climate.stop(ctx);
            Booker.appendLog("[timer] климат выключен по времени: " + r);
        } catch (Throwable ignored) { }
    }

    /** Сводка для приложения: "1|07:30|12345|1|22.5;2|18:30|12345|1|22.5". */
    public static String summary() {
        StringBuilder sb = new StringBuilder();
        for (int idx = 1; idx <= 2; idx++) {
            String raw = get(idx);
            if (raw == null) continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(idx).append('|').append(raw);
        }
        return sb.toString();
    }
}
