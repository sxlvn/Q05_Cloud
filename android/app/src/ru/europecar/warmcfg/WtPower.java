package ru.q05cloud.app;

import android.os.IBinder;
import android.os.Parcel;

/**
 * Вендорский сервис питания WTPowerManager.
 *
 * стороннего приложения Авто (класс VehicleController, разобрано 24.11.2026) держит машину
 * включённой не только wakelock'ом, а вызовом «важной задачи»:
 *
 *   IBinder b = ServiceManager.getService("WTPowerManager");
 *   data.writeInterfaceToken("com.incall.serversdk.power.IPowerManager");
 *   data.writeString("com.incall.apps.softmanager");
 *   data.writeInt(state);          // 1 — задача идёт, 0 — отпустить
 *   b.transact(10, data, reply, 0);
 *
 * Они же умеют гасить/включать экран через transact(5).
 */
public final class WtPower {

    private static final String SERVICE = "WTPowerManager";
    private static final String DESC = "com.incall.serversdk.power.IPowerManager";
    private static final String CLIENT = "com.incall.apps.softmanager";

    private WtPower() { }

    private static IBinder service() {
        try {
            Class<?> sm = Refl.forName("android.os.ServiceManager");
            java.lang.reflect.Method get = sm.getDeclaredMethod("getService", String.class);
            get.setAccessible(true);
            return (IBinder) get.invoke(null, SERVICE);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 1 — «идёт важная задача» (не выключать), 0 — отпустить. */
    public static String setEssentialTask(int state) {
        IBinder b = service();
        if (b == null) return "нет " + SERVICE;
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC);
            d.writeString(CLIENT);
            d.writeInt(state);
            boolean ok = b.transact(10, d, r, 0);
            r.readException();
            return "essential(" + state + ") ok=" + ok;
        } catch (Throwable t) {
            return "essential ERR " + t;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    /** Сигнал экрана: transact(5), как setWtScreenSignal у стороннего приложения. */
    public static String setScreenSignal(int a, int b2) {
        IBinder b = service();
        if (b == null) return "нет " + SERVICE;
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC);
            d.writeInt(a);
            d.writeInt(b2);
            boolean ok = b.transact(5, d, r, 0);
            r.readException();
            return "screen(" + a + "," + b2 + ") ok=" + ok;
        } catch (Throwable t) {
            return "screen ERR " + t;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    /**
     * Выход из IPO (глубокого сна) — скрытая транзакция системного PowerManager.
     * Разобрано по smali стороннего приложения, VehicleController.exitIpoStateIfNeeded:
     *
     *   IBinder b = ServiceManager.getService("power");
     *   data.writeInterfaceToken("android.os.IPowerManager");
     *   data.writeInt(1);
     *   b.transact(43, data, reply, 0);   // LowPowerStopIPO
     */
    public static String lowPowerStopIpo() {
        try {
            Class<?> sm = Refl.forName("android.os.ServiceManager");
            java.lang.reflect.Method get = sm.getDeclaredMethod("getService", String.class);
            get.setAccessible(true);
            Object o = get.invoke(null, "power");
            if (!(o instanceof IBinder)) return "IPO: нет binder power";
            IBinder b = (IBinder) o;
            Parcel d = Parcel.obtain();
            Parcel r = Parcel.obtain();
            try {
                d.writeInterfaceToken("android.os.IPowerManager");
                d.writeInt(1);
                boolean ok = b.transact(43, d, r, 0);
                r.readException();
                return "IPO exit ok=" + ok;
            } finally {
                r.recycle();
                d.recycle();
            }
        } catch (Throwable t) {
            return "IPO exit ERR " + t;
        }
    }

    public static String state() {
        return "ipo_state=" + Booker.sh("getprop sys.vehicle.ipo_state").trim()
                + " hu_status=" + Booker.sh("getprop sys.hu.status").trim()
                + " wtcore=" + Booker.sh("getprop sys.wtcorepower.status").trim();
    }
}
