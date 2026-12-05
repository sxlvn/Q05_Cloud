package ru.q05cloud.app;

/**
 * Автовыключение звука на малой скорости (AVAS) при старте машины.
 * Флаг-файл /data/local/tmp/avas-auto: "0" — не трогать, иначе (или файла нет) — гасить.
 */
public final class AvasAuto {

    public static final String CONF = "/data/local/tmp/avas-auto";

    private AvasAuto() { }

    public static boolean isEnabled() {
        String v = Booker.sh("cat " + CONF + " 2>/dev/null").trim();
        return !"0".equals(v);
    }

    public static void setEnabledAsync(final boolean on) {
        Booker.bg(new Runnable() {
            public void run() { setEnabled(on); }
        });
    }

    public static void setEnabled(boolean on) {
        Booker.sh("echo " + (on ? "1" : "0") + " > " + CONF + "; chmod 666 " + CONF);
    }
}
