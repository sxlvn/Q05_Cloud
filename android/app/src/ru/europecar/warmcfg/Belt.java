package ru.q05cloud.app;

import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Method;
import java.util.HashMap;

/**
 * Напоминание о ремне заднего ряда через vehiclecenter:
 *   ability 1101
 *   get method 1014 {request_params_vs_alias=vc_alias_rear_belt_warning}
 *   set method 1004 {request_params_vs_alias=..., request_params_value=Boolean}
 *
 * Это именно задний ряд (HU_RearSeatbeltWarningEnable). Передний ремень
 * штатно управляется блоком IP и через этот alias недоступен.
 */
public final class Belt {

    private static final String SERVICE = "polymeric_service";
    private static final String DESCRIPTOR = "com.tinnove.polymericservice.IPolymericService";
    private static final String ALIAS_KEY = "request_params_vs_alias";
    private static final String VALUE_KEY = "request_params_value";
    public static final String ALIAS = "vc_alias_rear_belt_warning";
    private static final int ABILITY = 1101;
    private static final int M_GET = 1014;
    private static final int M_SET = 1004;
    private static final int SDK = 1001;

    private Belt() { }

    private static IBinder binder() throws Exception {
        Class<?> sm = Refl.forName("android.os.ServiceManager");
        Method get = sm.getDeclaredMethod("getService", String.class);
        get.setAccessible(true);
        return (IBinder) get.invoke(null, SERVICE);
    }

    private static String call(int method, HashMap<String, Object> params) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            IBinder b = binder();
            if (b == null) return "no polymeric_service";
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(1);
            data.writeInt(ABILITY);
            data.writeInt(method);
            data.writeMap(params);
            data.writeInt(SDK);
            if (!b.transact(1, data, reply, 0)) return "transact=false";
            reply.readException();
            String code = null, msg = null;
            Object val = null;
            if (reply.readInt() != 0) {
                code = reply.readString();
                msg = reply.readString();
                val = reply.readValue(Belt.class.getClassLoader());
            }
            return "code=" + code + " msg=" + msg + " data=" + val;
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    public static String getRaw() {
        HashMap<String, Object> p = new HashMap<>();
        p.put(ALIAS_KEY, ALIAS);
        return call(M_GET, p);
    }

    public static String set(boolean enabled) {
        HashMap<String, Object> p = new HashMap<>();
        p.put(ALIAS_KEY, ALIAS);
        p.put(VALUE_KEY, Boolean.valueOf(enabled));
        return call(M_SET, p);
    }

    public static Boolean enabledFromReply(String reply) {
        if (reply == null) return null;
        int i = reply.indexOf("data=");
        if (i < 0) return null;
        String v = reply.substring(i + 5).trim();
        if (v.startsWith("true") || v.startsWith("1")) return Boolean.TRUE;
        if (v.startsWith("false") || v.startsWith("0")) return Boolean.FALSE;
        return null;
    }

    public static Boolean isEnabled() {
        return enabledFromReply(getRaw());
    }

    public static boolean ok(String reply) {
        return reply != null && reply.contains("code=000000");
    }
}
