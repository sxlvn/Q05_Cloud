package ru.q05cloud.app;

import java.lang.reflect.Method;

/**
 * Подъём сотового канала после глубокого сна.
 *
 * После suspend T-Box остаётся «спящим», и ccmni1 не получает адрес — сеть есть
 * только после явного пробуждения. стороннего приложения Авто делает это так (класс
 * ChanganNetHealer в их APK, разобрано 24.11.2026):
 *
 *   1. проверить свойство sys.tbox.sleep;
 *   2. рефлексией вызвать vendor.mediatek.hardware.tbox.V1_0.ITeleService
 *      .getService().setupDataCall(1);
 *   3. если адрес на ccmni1 не появился — restartNetwork();
 *   4. запасной APN 'internet'.
 *
 * Здесь повторено то же самое, но без их кода: HIDL-класс берём по имени,
 * чтобы не тащить vendor-зависимости в сборку.
 */
public final class Tbox {

    private static final String IFACE = "ccmni1";
    private static final String SERVICE = "vendor.mediatek.hardware.tbox.V1_0.ITeleService";

    private Tbox() { }

    /** Разбудить T-Box и попросить data call. Возвращает отчёт для журнала. */
    public static String wakeNetwork() {
        StringBuilder sb = new StringBuilder();
        try {
            String sleep = Booker.sh("getprop sys.tbox.sleep").trim();
            sb.append("sleep=").append(sleep.isEmpty() ? "?" : sleep);
            Booker.sh("setprop sys.tbox.sleep 0");
        } catch (Throwable t) {
            sb.append(" sleep ERR ").append(t);
        }
        try {
            Class<?> c = Refl.forName(SERVICE);
            Method get = c.getMethod("getService");
            Object svc = get.invoke(null);
            if (svc == null) {
                sb.append(" svc=null");
                return sb.toString();
            }
            sb.append(" svc=ok");
            sb.append(" ").append(call(svc, "setupDataCall"));
            sb.append(" ").append(call(svc, "restartNetwork"));
        } catch (Throwable t) {
            sb.append(" ERR ").append(t);
        }
        return sb.toString();
    }

    /** Вызвать метод HIDL-сервиса с аргументом 1 или без него. */
    private static String call(Object svc, String name) {
        try {
            Method m;
            try {
                m = svc.getClass().getMethod(name, int.class);
                m.invoke(svc, 1);
                return name + "(1)=ok";
            } catch (NoSuchMethodException e) {
                m = svc.getClass().getMethod(name);
                m.invoke(svc);
                return name + "()=ok";
            }
        } catch (Throwable t) {
            return name + "=" + shortErr(t);
        }
    }

    private static String shortErr(Throwable t) {
        Throwable c = t.getCause() != null ? t.getCause() : t;
        String s = c.getClass().getSimpleName() + ": " + c.getMessage();
        return s.length() > 60 ? s.substring(0, 60) : s;
    }

    /** Есть ли адрес на сотовом интерфейсе (имя канала может быть ccmni0 или ccmni1). */
    public static boolean hasIp() {
        try {
            return !Net.cellIfaces().isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Подождать адрес до timeoutMs. */
    public static boolean waitIp(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            if (hasIp()) return true;
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                return hasIp();
            }
        }
        return hasIp();
    }
}
