package ru.q05cloud.app;

import android.content.Context;

/** Режим вождения: 1 = NORMAL, 2 = Эко, 3 = Спорт. */
public final class DriveMode {

    public static final String CONF = "/data/local/tmp/drive-conf";
    private static final int PROP_MODE = 0x294034b7;
    private static final int AREA = 1;

    private DriveMode() { }

    public static boolean isEnabled() {
        return "1".equals(Booker.sh("cat " + CONF + " 2>/dev/null | grep '^enabled=' | cut -d= -f2").trim());
    }

    public static int mode() {
        try {
            return Integer.parseInt(Booker.sh("cat " + CONF + " 2>/dev/null | grep '^mode=' | cut -d= -f2").trim());
        } catch (Exception e) {
            return 1;
        }
    }

    public static void saveAsync(final boolean enabled, final int mode) {
        Booker.bg(new Runnable() {
            public void run() { save(enabled, mode); }
        });
    }

    public static void save(boolean enabled, int mode) {
        Booker.sh("printf 'enabled=" + (enabled ? 1 : 0) + "\\nmode=" + mode + "\\n' > " + CONF
                + "; chmod 666 " + CONF);
    }

    public static String apply(Context ctx) {
        int want = mode();
        Integer cur = CarProbe.readInt(ctx, PROP_MODE, AREA);
        if (cur != null && cur == want) return "уже " + want + " — не трогаю";
        return "было " + (cur == null ? "?" : cur.toString()) + "; "
                + CarProbe.writeInt(ctx, PROP_MODE, AREA, want);
    }
}
