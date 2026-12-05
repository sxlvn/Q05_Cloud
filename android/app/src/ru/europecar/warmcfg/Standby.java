package ru.q05cloud.app;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * Выживание процесса на выключенной машине — теми же способами, что у стороннего приложения Авто
 * (разобрано по их APK 24.11.2026, класс NetworkHealer.ensureSystemStandbyConfig).
 *
 * 1. Штатный белый список процессов, которые переживают выключение ГУ:
 *    системное свойство persist.ipo.shutdown.process.wl, значения через "/".
 *    Свой пакет надо туда дописать — иначе вендорский shutdown его гасит.
 * 2. sys.tbox.sleep=0 — не отдавать T-Box в сон.
 */
public final class Standby {

    private static final String WL_PROP = "persist.ipo.shutdown.process.wl";
    private static final String TBOX_SLEEP = "sys.tbox.sleep";

    private Standby() { }

    /** Применить настройки выживания. Возвращает отчёт для журнала. */
    public static String apply(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            String pkg = ctx.getPackageName();
            String cur = Booker.sh("getprop " + WL_PROP).trim();
            List<String> list = new ArrayList<>();
            if (!cur.isEmpty()) {
                for (String p : cur.split("/")) {
                    String t = p.trim();
                    if (!t.isEmpty() && !list.contains(t)) list.add(t);
                }
            }
            boolean changed = false;
            for (String add : new String[]{pkg, "ru.q05cloud.app"}) {
                if (!list.contains(add)) {
                    list.add(add);
                    changed = true;
                }
            }
            if (changed) {
                StringBuilder v = new StringBuilder();
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) v.append('/');
                    v.append(list.get(i));
                }
                Booker.sh("setprop " + WL_PROP + " '" + v.toString() + "'");
                sb.append("wl: ").append(v);
            } else {
                sb.append("wl: уже есть");
            }
            String sleep = Booker.sh("getprop " + TBOX_SLEEP).trim();
            if ("1".equals(sleep)) {
                Booker.sh("setprop " + TBOX_SLEEP + " 0");
                sb.append(" | tbox.sleep: 1->0");
            } else {
                sb.append(" | tbox.sleep=").append(sleep.isEmpty() ? "?" : sleep);
            }
        } catch (Throwable t) {
            sb.append(" ERR ").append(t);
        }
        return sb.toString();
    }

    /** Текущее значение белого списка — для диагностики. */
    public static String info() {
        try {
            return WL_PROP + "=" + Booker.sh("getprop " + WL_PROP).trim()
                    + " | " + TBOX_SLEEP + "=" + Booker.sh("getprop " + TBOX_SLEEP).trim();
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }
}
