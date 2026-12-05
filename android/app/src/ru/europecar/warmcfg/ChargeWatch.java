package ru.q05cloud.app;

import android.content.Context;

/**
 * События зарядки по автомобильным свойствам (CarPropertyManager).
 *
 * Пистолет/зарядка — стандартные свойства Android Automotive:
 *   0x1120030A EV_CHARGE_PORT_OPEN          (флаг открытого лючка)
 *   0x1120030B EV_CHARGE_PORT_CONNECTED     (пистолет вставлен)
 *   0x1160030C EV_BATTERY_INSTANTANEOUS_CHARGE_RATE  (кВт, >0 — идёт зарядка)
 *   0x11600309 EV_BATTERY_LEVEL             (сырое значение, у этой машины не проценты)
 *
 * Логика намеренно простая и с запасом по времени: зарядка — медленный процесс,
 * дребезг в пару опросов не должен превращаться в лишние фразы.
 */
public final class ChargeWatch {

    public static final int EV_PORT_OPEN = 0x1120030A;
    public static final int EV_PORT_CONNECTED = 0x1120030B;
    public static final int EV_LEVEL = 0x11600309;
    public static final int EV_RATE = 0x1160030C;

    /** Сырое значение уровня: у C281MCA2 приходит в тысячных долях процента (150000 = 150.0). */
    private static final float LEVEL_SCALE = 1000f;

    private static final float RATE_ON = 0.3f;   // кВт — зарядка идёт
    private static final float RATE_OFF = 0.1f;  // кВт — зарядка встала

    public static final String EV_PLUG = "plug";
    public static final String EV_START = "start";
    public static final String EV_END = "end";
    public static final String EV_CUT = "cut";

    public static String text(String ev) {
        return text(ev, VCar.soc(), VCar.chargeMinutes(), Reserve.chargingLimit());
    }

    public static String text(String ev, int soc) {
        return text(ev, soc, VCar.chargeMinutes(), Reserve.chargingLimit());
    }

    /** Текст фразы (для сетевого фолбэка и предпросмотра). */
    public static String text(String ev, int soc, int edte) {
        return text(ev, soc, edte, Reserve.chargingLimit());
    }

    public static String text(String ev, int soc, int edte, int limit) {
        String pct = soc >= 0 ? " " + soc + " " + percentWord(soc) + "." : "";
        if (EV_PLUG.equals(ev)) {
            return "Пистолет подключён." + (soc >= 0 ? " Заряд" + pct : "");
        }
        if (EV_START.equals(ev)) {
            StringBuilder sb = new StringBuilder("Зарядка началась.");
            if (edte > 0) sb.append(" До окончания ").append(minutesText(edte)).append('.');
            if (limit > 0 && limit <= 100) {
                sb.append(" Лимит ").append(limit).append(' ').append(percentWord(limit)).append('.');
            }
            return sb.toString();
        }
        if (EV_END.equals(ev)) return "Зарядка завершена." + (soc >= 0 ? " Заряд " + soc + " " + percentWord(soc) + "." : "");
        if (EV_CUT.equals(ev)) return "Зарядка остановлена." + (soc >= 0 ? " Заряд " + soc + " " + percentWord(soc) + "." : "");
        return null;
    }

    /** «1 процент», «2 процента», «5 процентов». */
    static String percentWord(int n) {
        int n10 = n % 10;
        int n100 = n % 100;
        if (n10 == 1 && n100 != 11) return "процент";
        if (n10 >= 2 && n10 <= 4 && (n100 < 12 || n100 > 14)) return "процента";
        return "процентов";
    }

    static String minutesText(int min) {
        if (min <= 0) return "";
        if (min >= 960) return "больше пятнадцати часов";
        if (min < 60) return min + " " + minuteWord(min);
        int h = min / 60;
        int m = min % 60;
        String hs = h + " " + hourWord(h);
        return m == 0 ? hs : hs + " " + m + " " + minuteWord(m);
    }

    static String hourWord(int h) {
        return h == 1 ? "час" : (h >= 2 && h <= 4 ? "часа" : "часов");
    }

    static String minuteWord(int n) {
        int n10 = n % 10;
        int n100 = n % 100;
        if (n10 == 1 && n100 != 11) return "минута";
        if (n10 >= 2 && n10 <= 4 && (n100 < 12 || n100 > 14)) return "минуты";
        return "минут";
    }

    // ---------- состояние ----------
    private static boolean initialized;
    private static boolean prevConn;
    private static boolean prevCharging;
    private static int onCount;
    private static int connOnCount;
    private static int connOffCount;
    private static int offCount;
    private static long lastEventAt;
    private static String lastEvent;

    // ---------- доступ к Car API ----------
    private static Object pm(Context ctx) {
        try {
            return CarLink.manager(ctx, "property");
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object value(Context ctx, int id) {
        return value(ctx, id, 0);
    }

    static Object value(Context ctx, int id, int area) {
        Object pm = pm(ctx);
        if (pm == null) return null;
        try {
            Object v = pm.getClass().getMethod("getProperty", int.class, int.class).invoke(pm, id, area);
            if (v == null) return null;
            return v.getClass().getMethod("getValue").invoke(v);
        } catch (Throwable t) {
            return null;
        }
    }

    /** int-свойство в произвольной области (для дверей). */
    static Integer intProp(Context ctx, int id, int area) {
        Object v = value(ctx, id, area);
        return v instanceof Number ? Integer.valueOf(((Number) v).intValue()) : null;
    }

    /** float-свойство (для скорости). */
    static Float floatProp(Context ctx, int id, int area) {
        Object v = value(ctx, id, area);
        return v instanceof Number ? Float.valueOf(((Number) v).floatValue()) : null;
    }

    private static Boolean bool(Context ctx, int id) {
        Object v = value(ctx, id);
        return v instanceof Boolean ? (Boolean) v : null;
    }

    /** Один опрос; возвращает событие (EV_*) или null. */
    public static synchronized String poll(Context ctx) {
        // Штатные EV_* свойства у C281MCA2 не обновляются (connected всегда false,
        // rate = 0), поэтому берём сигналы virtualcar_service:
        // ACgun/DCgun — пистолет, PWR — мощность заряда, CHR — статус зарядки.
        Integer ac = VCar.intValue(VCar.AC_GUN);
        Integer dc = VCar.intValue(VCar.DC_GUN);
        Integer chr = VCar.intValue(VCar.CHARGE_STATUS, 0);
        Integer pwr = VCar.intValue(VCar.EXT_PWR);
        if (ac == null && dc == null && chr == null) return null;   // сервис не готов

        boolean connected = (ac != null && ac >= 1) || (dc != null && dc >= 1);
        if (!connected) {
            Boolean legacy = bool(ctx, EV_PORT_CONNECTED);
            if (Boolean.TRUE.equals(legacy)) connected = true;
        }
        boolean power = pwr != null && pwr > 0;
        boolean chargingNow = connected && (power || (chr != null && chr == 1));

        // При старте сервиса просто запоминаем состояние, ничего не объявляем.
        if (!initialized) {
            initialized = true;
            prevConn = connected;
            prevCharging = chargingNow;
            Booker.appendLog("[зарядка] старт: conn=" + connected + " charge=" + chargingNow
                    + " AC=" + ac + " DC=" + dc + " CHR=" + chr + " PWR=" + pwr
                    + " soc=" + VCar.soc());
            return null;
        }

        // антидребезг: зарядка считается начавшейся после 2 опросов подряд
        if (chargingNow) onCount++; else onCount = 0;
        if (!chargingNow) offCount++; else offCount = 0;
        boolean charging = prevCharging ? offCount < 3 : onCount >= 2;
        // Запоминаем, шла ли зарядка до отключения: при выдёргивании пистолета
        // chargingNow уже false, и без этого «остановлена» не сработает.
        boolean wasCharging = prevCharging;
        if (!connected) charging = false;

        // антидребезг самого пистолета: подключение/отключение — 3 опроса подряд
        if (connected) connOnCount++; else connOnCount = 0;
        if (!connected) connOffCount++; else connOffCount = 0;
        boolean connStable = prevConn ? connOffCount < 3 : connOnCount >= 2;

        String ev = null;
        if (connStable && !prevConn) {
            ev = EV_PLUG;
        } else if (!connStable && prevConn) {
            // Пистолет выдернули. Для водителя это завершение сессии, а не
            // аварийное прерывание: говорим «Зарядка завершена. Заряд N %».
            if (wasCharging) ev = EV_END;
        } else if (charging && !prevCharging) {
            ev = EV_START;
        } else if (!charging && prevCharging && connected) {
            int soc = VCar.soc();
            int limit = Reserve.chargingLimit();
            // «Завершена» — если дошли до лимита зарядки (или до 95 %, если лимит неизвестен).
            boolean full = limit > 0 ? soc >= limit - 1 : soc >= 95;
            ev = full ? EV_END : EV_CUT;
            Booker.appendLog("[зарядка] остановилась: soc=" + soc + " limit=" + limit
                    + " pwr=" + pwr + " chr=" + chr);
        }

        prevConn = connStable;
        if (connected || !connStable) {
            // Пока отключение не подтверждено, не теряем prevCharging=true:
            // иначе к третьему опросу уже не знаем, что зарядка шла.
            prevCharging = charging;
        }

        // не чаще одной фразы за 5 секунд
        if (ev != null) {
            long now = System.currentTimeMillis();
            // не повторяем одну и ту же фразу чаще раза в 5 секунд, но
            // разные события (пистолет → старт) не теряем
            if (ev.equals(lastEvent) && now - lastEventAt < 5000L) return null;
            lastEvent = ev;
            lastEventAt = now;
            Booker.appendLog("[зарядка] " + ev + " (AC=" + ac + " DC=" + dc + " CHR=" + chr
                    + " PWR=" + pwr + " soc=" + VCar.soc() + ")");
        }
        return ev;
    }

    /** Для отладки: сбросить состояние (например, после ручной проверки). */
    public static synchronized void reset() {
        initialized = false;
        prevConn = false;
        prevCharging = false;
        onCount = 0;
        offCount = 0;
        connOnCount = 0;
        connOffCount = 0;
        lastEvent = null;
    }

    /** Диагностика: сейчас видимые значения. */
    public static String status(Context ctx) {
        return "conn=" + prevConn + " charging=" + prevCharging
                + " initialized=" + initialized + " soc=" + VCar.soc()
                + " limit=" + Reserve.chargingLimit() + " | " + VCar.probe();
    }
}
