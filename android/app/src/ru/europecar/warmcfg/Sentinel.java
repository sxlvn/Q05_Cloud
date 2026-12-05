package ru.q05cloud.app;

import java.util.HashMap;

/**
 * «Караул» (sentinel / однократный режим охраны).
 * polymeric_service: 1602 setSentinelStatus {"persist.gard.mode"=1/0},
 * 1603 getSentinelStatus, 1606 setSentinelSenStatus {"persist.shake.level.state"=N}.
 */
public final class Sentinel {
    public static final String CONF = "/data/local/tmp/guard";

    private Sentinel() { }

    public static boolean isEnabled() {
        return "1".equals(Booker.sh("cat " + CONF + " 2>/dev/null").trim());
    }

    public static void saveAsync(final boolean on) {
        Booker.bg(new Runnable() {
            public void run() { save(on); }
        });
    }

    public static void save(boolean on) {
        Booker.sh("echo " + (on ? 1 : 0) + " > " + CONF);
    }

    public static String set(boolean on) {
        HashMap<String, Object> p = new HashMap<>();
        p.put("persist.gard.mode", Integer.valueOf(on ? 1 : 0));
        return Reserve.call(1602, p);
    }

    public static String get() {
        return Reserve.call(1603, new HashMap<String, Object>());
    }
}
