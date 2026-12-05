package ru.q05cloud.app;

import android.content.Context;
import android.os.IBinder;
import android.os.Parcel;

/**
 * Удержание ГУ в момент выключения — последовательность стороннего приложения
 * (VehicleController.exitIpoStateIfNeeded + keepSoCAndCanBusAwake).
 *
 * Вызывается по broadcast ACTION_SHUTDOWN_HU. Порядок как у них:
 *   sys.tbox.sleep = 0
 *   power.transact(43, keepHeadless ? 0 : 1)   // отмена перехода в IPO
 *   setEssentialTaskState(1)
 *   CAR: 0x21403537=1, 0x2140F061=0, 0x214035B4=1, 0x21403698=1, 0x2140416A=1
 *
 * По умолчанию ВЫКЛЮЧЕНО: работает только если существует файл-флаг
 * /data/local/tmp/q05-hold. Включается командой  hold on.
 */
public final class Hold {

    public static final String FLAG = "/data/local/tmp/q05-hold";

    private Hold() { }

    public static boolean enabled() {
        return Booker.sh("ls " + FLAG + " 2>/dev/null").contains("q05-hold");
    }

    public static String setEnabled(boolean on) {
        if (on) {
            Booker.sh("touch " + FLAG);
        } else {
            Booker.sh("rm -f " + FLAG);
        }
        return "удержание при выключении: " + (enabled() ? "включено" : "выключено");
    }

    /** Отмена перехода в IPO. arg = keepHeadless ? 0 : 1 (как у стороннего приложения). */
    public static String stopIpo(int arg) {
        try {
            Class<?> sm = Refl.forName("android.os.ServiceManager");
            java.lang.reflect.Method get = sm.getDeclaredMethod("getService", String.class);
            get.setAccessible(true);
            Object o = get.invoke(null, "power");
            if (!(o instanceof IBinder)) return "IPO: нет binder";
            Parcel d = Parcel.obtain();
            Parcel r = Parcel.obtain();
            try {
                d.writeInterfaceToken("android.os.IPowerManager");
                d.writeInt(arg);
                boolean ok = ((IBinder) o).transact(43, d, r, 0);
                r.readException();
                return "IPO stop(" + arg + ") ok=" + ok;
            } finally {
                r.recycle();
                d.recycle();
            }
        } catch (Throwable t) {
            return "IPO stop ERR " + t;
        }
    }

    /** Полная последовательность удержания. */
    public static String apply(Context ctx, String reason) {
        if (!enabled()) return "удержание выключено";
        boolean locked = Booker.sh("grep -c 'locked=1' /data/local/tmp/body-state 2>/dev/null").trim().equals("1");
        boolean keepHeadless = locked;
        StringBuilder sb = new StringBuilder("[hold] " + reason);
        sb.append(" | sleep=0:").append(Booker.sh("setprop sys.tbox.sleep 0; getprop sys.tbox.sleep").trim());
        sb.append(" | ").append(stopIpo(keepHeadless ? 0 : 1));
        if (keepHeadless) {
            Booker.sh("setprop sys.request.screen 1");
        }
        sb.append(" | ").append(WtPower.setEssentialTask(1));
        Body.keepAliveProps(ctx, true);
        return sb.toString();
    }
}
