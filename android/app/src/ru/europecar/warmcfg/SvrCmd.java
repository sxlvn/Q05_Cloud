package ru.q05cloud.app;

import android.os.IBinder;
import android.os.Parcel;

/**
 * Вызов команд T-Box «со стороны ГУ» — тем же путём, что и штатный vehiclecenter:
 *   ISvrManager (com.incall.SVR_MNG_SERVICE).getServer("com.incall.tbox.service")
 *   → ITSManager.controlTboxWithCmd(cmd, arg, listener)   (transaction 78)
 *
 * T-Box сам считает счётчик и аутентификатор кадров 0x395, поэтому нам не нужно
 * ничего подделывать в CAN.
 */
public final class SvrCmd {
    private static final String SVR_SERVICE = "com.incall.SVR_MNG_SERVICE";
    private static final String SVR_DESC = "com.incall.serversdk.server.ISvrManager";
    private static final String TBOX_ACTION = "com.incall.tbox.service";
    private static final String ITS_DESC = "com.incall.serversdk.tbox.ITSManager";

    private SvrCmd() { }

    private static IBinder service(String name) throws Exception {
        Class<?> sm = Refl.forName("android.os.ServiceManager");
        java.lang.reflect.Method get = sm.getDeclaredMethod("getService", String.class);
        get.setAccessible(true);
        return (IBinder) get.invoke(null, name);
    }

    public static IBinder tbox() throws Exception {
        IBinder svr = service(SVR_SERVICE);
        if (svr == null) return null;
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(SVR_DESC);
            d.writeString(TBOX_ACTION);
            svr.transact(6, d, r, 0);
            r.readException();
            return r.readStrongBinder();
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    public static String diag() {
        try {
            IBinder svr = service(SVR_SERVICE);
            if (svr == null) return "no svr manager";
            String svrDesc = null;
            try { svrDesc = svr.getInterfaceDescriptor(); } catch (Throwable ignored) { }
            IBinder b = tbox();
            if (b == null) return "svr=" + svrDesc + " tbox=null";
            String desc = null;
            try { desc = b.getInterfaceDescriptor(); } catch (Throwable t) { desc = "ERR " + t; }
            return "svr=" + svrDesc + " tbox=" + desc + " alive=" + b.isBinderAlive();
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    /** Проверка, что биндер вообще отвечает: getHardWareVersion (transaction 41). */
    public static String hw() {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            IBinder b = tbox();
            if (b == null) return "no tbox binder";
            d.writeInterfaceToken(ITS_DESC);
            boolean ok = b.transact(41, d, r, 0);
            r.readException();
            String v = r.readString();
            return "ok=" + ok + " hw=" + v;
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    /** Регистрация как клиента сервера: ISvrManager.registerSvrListener(name, binder) — transaction 2. */
    public static String register() {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            IBinder svr = service(SVR_SERVICE);
            if (svr == null) return "no svr manager";
            d.writeInterfaceToken(SVR_DESC);
            d.writeString(TBOX_ACTION);
            d.writeStrongBinder(new android.os.Binder());
            boolean ok = svr.transact(2, d, r, 0);
            r.readException();
            return "ok=" + ok;
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    /** queryTboxPropertyInfo(id, callback) — transaction 76; ответ приходит в колбэк. */
    public static String query(final int id) {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            IBinder b = tbox();
            if (b == null) return "no tbox binder";
            android.os.Binder cb = new android.os.Binder() {
                @Override
                protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                    StringBuilder sb = new StringBuilder("[tbox] cb id=" + id + " code=" + code);
                    try {
                        data.setDataPosition(0);
                        data.readString(); // дескриптор интерфейса
                        if (code == 1) sb.append(" ok=").append(data.readString());
                        else if (code == 2) sb.append(" err=").append(data.readInt());
                    } catch (Throwable t) {
                        sb.append(" ERR ").append(t);
                    }
                    Booker.appendLog(sb.toString());
                    return true;
                }
            };
            d.writeInterfaceToken(ITS_DESC);
            d.writeInt(id);
            d.writeStrongBinder(cb);
            boolean ok = b.transact(76, d, r, 0);
            r.readException();
            Booker.appendLog("[tbox] query " + id + " ok=" + ok);
            return "ok=" + ok;
        } catch (Throwable t) {
            Booker.appendLog("[tbox] query " + id + " ERR " + t);
            return "ERR " + t;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    public static String cmd(String command, String arg) {
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            IBinder b = tbox();
            if (b == null) return "no tbox binder";
            String desc;
            try { desc = b.getInterfaceDescriptor(); } catch (Throwable t) { desc = "?"; }
            d.writeInterfaceToken(ITS_DESC);
            d.writeString(command);
            d.writeString(arg == null ? "{}" : arg);
            d.writeStrongBinder(new android.os.Binder());
            boolean ok;
            try {
                ok = b.transact(78, d, r, 0);
            } catch (Throwable t) {
                return "transact ERR " + t + " desc=" + desc;
            }
            return "ok=" + ok + " size=" + r.dataSize() + " desc=" + desc;
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            r.recycle();
            d.recycle();
        }
    }
}
