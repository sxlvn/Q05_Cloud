package ru.q05cloud.app;

import android.content.Context;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;

/**
 * Предпрогрев тяговой батареи — по наблюдаемому поведению стороннего приложения:
 *  - polymeric 1101/2210 — инициализация/синхронизация сервиса прогрева;
 *  - polymeric 1101/2205 — задача DeepalTaskEntity (расписание).
 * Все вендорские классы берём из com.wt.vehiclecenter через PathClassLoader,
 * который уже держит Poly.
 */
final class BatteryPreheat {

    private BatteryPreheat() { }

    /** Инициализация сервиса прогрева (2210 с пустыми параметрами). */
    static String init(Context ctx) {
        try {
            if (!Poly.ready(ctx)) return "polymeric недоступен";
            Poly.call(ctx, 1101, 2210, new HashMap<String, Object>());
            return "инициализация 2210 отправлена";
        } catch (Throwable t) {
            return "ошибка инициализации: " + t;
        }
    }

    /**
     * Расписание прогрева на час:минуту (как setBatteryPreheatSchedule).
     * timeOnce = ближайшее наступление этого времени (сегодня или завтра).
     */
    static String schedule(Context ctx, boolean enabled, int hour, int minute) {
        try {
            int h = Math.max(0, Math.min(23, hour));
            int m = Math.max(0, Math.min(59, minute));
            if (!enabled) {
                String r = Reserve.cancelPreheat();
                Booker.appendLog("[preheat] отмена расписания -> " + r);
                return "прогрев: расписание отменено (" + r + ")";
            }
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.set(java.util.Calendar.HOUR_OF_DAY, h);
            cal.set(java.util.Calendar.MINUTE, m);
            cal.set(java.util.Calendar.SECOND, 0);
            cal.set(java.util.Calendar.MILLISECOND, 0);
            long fireAt = cal.getTimeInMillis();
            if (fireAt <= System.currentTimeMillis()) fireAt += 24L * 3600_000L;
            String r = Reserve.setPreheat(fireAt);
            Booker.appendLog("[preheat] setBatteryPreheatSchedule(" + String.format("%02d:%02d", h, m)
                    + ", timeOnceMs=" + fireAt + ") -> " + r);
            return "прогрев: на " + String.format("%02d:%02d", h, m)
                    + (r != null && r.contains("code=000000") ? " принято" : " ответ: " + r);
        } catch (Throwable t) {
            Booker.appendLog("[preheat] ERR " + (t.getCause() != null ? t.getCause() : t));
            return "прогрев: ошибка " + (t.getCause() != null ? t.getCause() : t);
        }
    }

    /** Состояние прогрева (виртуальный алиас стороннего приложения). */
    static String state(Context ctx) {
        try {
            String pre = Poly.alias(ctx, "vc_alias_battery_preheating");
            if (pre == null) return "прогрев: нет данных";
            String v = pre.trim();
            return "прогрев: " + (v.equals("1") || v.equalsIgnoreCase("true") ? "включён"
                    : v.equals("0") || v.equalsIgnoreCase("false") ? "выключен" : v);
        } catch (Throwable t) {
            return "прогрев: нет данных";
        }
    }

    private static Object newInstance(Class<?> cls) throws Exception {
        Constructor<?> c = cls.getConstructor();
        return c.newInstance();
    }

    private static void call(Object target, String name, Class<?> type, Object value) {
        try {
            Method m = target.getClass().getMethod(name, type);
            m.invoke(target, value);
        } catch (Throwable ignored) { }
    }

    private static void setIfPossible(Object target, String name, Object value) {
        try {
            for (Method m : target.getClass().getMethods()) {
                if (!m.getName().equals(name) || m.getParameterCount() != 1) continue;
                Class<?> p = m.getParameterTypes()[0];
                if (p.isInstance(value) || (p == int.class && value instanceof Integer)
                        || (p == long.class && value instanceof Long)
                        || (p == boolean.class && value instanceof Boolean)) {
                    m.invoke(target, value);
                    return;
                }
            }
        } catch (Throwable ignored) { }
    }
}
