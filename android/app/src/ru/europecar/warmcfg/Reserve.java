package ru.q05cloud.app;

import android.os.IBinder;
import android.os.Parcel;

import com.tinnove.polymericservice.bean.DeepalTaskEntity;

import java.util.HashMap;

/**
 * Прямой вызов polymeric_service (com.tinnove.polymericservice.IPolymericService),
 * как это делает com.wt.vehiclecenter (ApiManager -> ability 1101):
 *
 *   2205 setReserveTask   {energy_reserve_type=5, request_params_value=DeepalTaskEntity}
 *   2206 getReserveTask   {}
 *   2215 setReserveScheme {result_params_value=1}
 *
 * energy_reserve_type: 1 зарядка (P13), 3 разрядка, 4 зарядка (Deepal), 5 подогрев батареи (Deepal).
 * Для подогрева entity: type=3, operation=1, job{type=3, repeatFlag=0, timeOnce=<время выезда, мс>}.
 * Отмена: operation=0, job=null.
 */
public final class Reserve {
    private static final String SERVICE = "polymeric_service";
    private static final String DESCRIPTOR = "com.tinnove.polymericservice.IPolymericService";
    private static final int ABILITY = 1101;
    private static final int SDK = 1001;

    public static final int M_SET = 2205;
    public static final int M_GET = 2206;
    public static final int M_SCHEME = 2215;
    /** Максимальный уровень заряда (лимит зарядки), % — 获取最大充电量. */
    public static final int M_CHARGING_LIMIT = 2227;

    private Reserve() { }

    /** Лимит зарядки в процентах (например, 80); -1 если не прочитался. */
    public static int chargingLimit() {
        String s = call(M_CHARGING_LIMIT, new HashMap<String, Object>());
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(" i(\\d+)").matcher(s);
        int last = -1;
        while (m.find()) {
            try { last = Integer.parseInt(m.group(1)); } catch (Throwable ignored) { }
        }
        return last >= 0 && last <= 100 ? last : -1;
    }

    public static String scheme() {
        HashMap<String, Object> p = new HashMap<>();
        p.put("result_params_value", Integer.valueOf(1));
        return call(M_SCHEME, p);
    }

    public static String get() {
        return call(M_GET, new HashMap<String, Object>());
    }

    /** Подогрев батареи к времени выезда (мс). */
    public static String setPreheat(long timeOnceMs) {
        return call(M_SET, preheatParams(timeOnceMs));
    }

    public static String cancelPreheat() {
        return call(M_SET, preheatParams(0L));
    }

    private static HashMap<String, Object> preheatParams(long timeOnceMs) {
        int seq = (int) ((System.currentTimeMillis() / 1000L) % 200L) + 1;
        DeepalTaskEntity e = new DeepalTaskEntity();
        e.seq = seq;
        e.type = 3;
        if (timeOnceMs > 0L) {
            e.operation = 1;
            DeepalTaskEntity.Job job = new DeepalTaskEntity.Job();
            job.seq = seq;
            job.type = 3;
            job.repeatFlag = 0;
            job.timeOnce = timeOnceMs;
            e.job = job;
        } else {
            e.operation = 0;
            e.job = null;
        }
        HashMap<String, Object> p = new HashMap<>();
        p.put("energy_reserve_type", Integer.valueOf(5));
        p.put("request_params_value", e);
        return p;
    }

    public static String call(int method, HashMap<String, Object> params) {
        return call(ABILITY, method, params);
    }

    public static String call(int ability, int method, HashMap<String, Object> params) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            IBinder b = binder();
            if (b == null) return "no polymeric_service";
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(1);                    // WTRequestModel != null
            data.writeInt(ability);
            data.writeInt(method);
            data.writeMap(params);
            data.writeInt(SDK);
            boolean ok = b.transact(1, data, reply, 0);
            StringBuilder sb = new StringBuilder("ok=" + ok + " size=" + reply.dataSize());
            if (reply.dataSize() > 0) {
                reply.readException();
                int has = reply.readInt();
                if (has == 1) {
                    sb.append(" code=").append(reply.readString());
                    sb.append(" msg=").append(reply.readString());
                }
                // хвост ответа (для get-методов): best-effort, тип не документирован
                while (reply.dataAvail() > 0) {
                    int pos = reply.dataPosition();
                    try {
                        sb.append(" i").append(reply.readInt());
                    } catch (Throwable t) {
                        try {
                            reply.setDataPosition(pos);
                            sb.append(" s=").append(reply.readString());
                        } catch (Throwable t2) {
                            reply.setDataPosition(pos);
                            break;
                        }
                    }
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static IBinder binder() throws Exception {
        Class<?> sm = Refl.forName("android.os.ServiceManager");
        java.lang.reflect.Method get = sm.getDeclaredMethod("getService", String.class);
        get.setAccessible(true);
        return (IBinder) get.invoke(null, SERVICE);
    }
}
