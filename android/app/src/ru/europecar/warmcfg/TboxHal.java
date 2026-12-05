package ru.q05cloud.app;

import dalvik.system.PathClassLoader;

/**
 * Доступ к вендорскому телематическому API T-Box — так же, как это делает
 * стороннего приложения Авто (класс NetworkHealer, разобрано 24.11.2026).
 *
 * Их приём: HIDL-классы лежат не в нашем classpath, а внутри системного APK
 * /system/priv-app/MtkTboxAfDc/MtkTboxAfDc.apk. Они грузят его через
 * PathClassLoader и оттуда вызывают:
 *
 *   INetwork.getService("net_slot1", true)
 *     .networkSwitchToHU(true)   — отдать сотовую сеть головному устройству
 *     .setRoute()                — перестроить маршруты
 *     .setDnsServer("8.8.8.8")   — прописать DNS
 *
 *   ITeleService.getService()
 *     .setupDataCall(1)          — поднять data call
 *     .restartNetwork()          — перезапустить сеть, если не помогло
 */
public final class TboxHal {

    private static final String TBOX_APK = "/system/priv-app/MtkTboxAfDc/MtkTboxAfDc.apk";
    private static final String INETWORK = "vendor.mediatek.hardware.tbox.V1_0.INetwork";
    private static final String ITELESERVICE = "vendor.mediatek.hardware.tbox.V1_0.ITeleService";

    private static ClassLoader loader;

    private TboxHal() { }

    private static synchronized ClassLoader loader() {
        if (loader != null) return loader;
        try {
            java.io.File f = new java.io.File(TBOX_APK);
            if (!f.exists()) return null;
            loader = new PathClassLoader(TBOX_APK, ClassLoader.getSystemClassLoader());
            return loader;
        } catch (Throwable t) {
            Booker.appendLog("[tboxhal] нет загрузчика: " + t);
            return null;
        }
    }

    /** Переключить сотовую сеть на ГУ и прописать маршруты/DNS. */
    public static String refreshRouting() {
        try {
            ClassLoader cl = loader();
            if (cl == null) return "нет " + TBOX_APK;
            Class<?> c = Refl.forName(INETWORK, false, cl);
            Object svc = c.getMethod("getService", String.class, boolean.class)
                    .invoke(null, "net_slot1", true);
            if (svc == null) return "INetwork.getService=null";
            StringBuilder sb = new StringBuilder();
            sb.append("hu=").append(call(svc, "networkSwitchToHU", boolean.class, true));
            sb.append(" route=").append(call(svc, "setRoute"));
            sb.append(" dns=").append(call(svc, "setDnsServer", String.class, "8.8.8.8"));
            return sb.toString();
        } catch (Throwable t) {
            return "ERR " + shortErr(t);
        }
    }

    /** Попросить data call; при неудаче — restartNetwork. */
    public static String setupDataCall() {
        try {
            ClassLoader cl = loader();
            if (cl == null) return "нет " + TBOX_APK;
            Class<?> c = Refl.forName(ITELESERVICE, false, cl);
            Object svc = c.getMethod("getService").invoke(null);
            if (svc == null) return "ITeleService=null";
            return call(svc, "setupDataCall", int.class, 1) + " " + call(svc, "restartNetwork");
        } catch (Throwable t) {
            return "ERR " + shortErr(t);
        }
    }

    private static String call(Object svc, String name, Class<?> type, Object arg) {
        try {
            svc.getClass().getMethod(name, type).invoke(svc, arg);
            return name + "=ok";
        } catch (Throwable t) {
            return name + "=" + shortErr(t);
        }
    }

    private static String call(Object svc, String name) {
        try {
            svc.getClass().getMethod(name).invoke(svc);
            return name + "=ok";
        } catch (Throwable t) {
            return name + "=" + shortErr(t);
        }
    }

    private static String shortErr(Throwable t) {
        Throwable c = t.getCause() != null ? t.getCause() : t;
        String s = c.getClass().getSimpleName() + ": " + c.getMessage();
        return s.length() > 70 ? s.substring(0, 70) : s;
    }
}
