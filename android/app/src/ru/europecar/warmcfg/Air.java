package ru.q05cloud.app;

import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Method;
import java.util.HashMap;

/**
 * Климат через polymeric_service, ability 1102.
 *
 * В com.wt.airconditioner:
 *   getVirtualCarValueForAir -> method 3003, params {action, data?}
 *   setVirtualCarValueForAir -> method 3004, params {action, area?, data}
 *
 * Ответ WTResultModel: code (String), msg (String), data (writeValue).
 */
public final class Air {

    private static final String SERVICE = "polymeric_service";
    private static final String DESCRIPTOR = "com.tinnove.polymericservice.IPolymericService";
    private static final int ABILITY = Protocol.POLY_SEAT_ABILITY;
    private static final int M_GET = Protocol.POLY_GET;
    private static final int M_SET = Protocol.POLY_SET;
    private static final int M_SEAT_GET = Protocol.POLY_SEAT_GET;
    private static final int M_SEAT_SET = Protocol.POLY_SEAT_SET;
    private static final int SDK = Protocol.POLY_SDK;

    private Air() { }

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
                val = reply.readValue(Air.class.getClassLoader());
            }
            return "code=" + code + " msg=" + msg + " data=" + val;
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    public static String set(String action, Object data) {
        HashMap<String, Object> p = new HashMap<>();
        p.put("action", action);
        p.put("data", data);
        return call(M_SET, p);
    }

    public static String get(String action) {
        HashMap<String, Object> p = new HashMap<>();
        p.put("action", action);
        return call(M_GET, p);
    }

    public static String setAcPower(boolean on) {
        return set("setACPower", Boolean.valueOf(on));
    }

    public static String setAuto(boolean on) {
        return set("setAuto", Boolean.valueOf(on));
    }

    public static String readAc() {
        return get("isACPowerOn");
    }

    public static String readAuto() {
        return get("isAuto");
    }

    /** data=true/false или data=2 (вкл) / 0,1 (выкл); null — не разобрали. */
    public static Boolean boolFromReply(String reply) {
        if (reply == null) return null;
        String s = reply.trim();
        if (s.contains("ERR") || s.contains("no polymeric") || s.contains("transact=false")) return null;
        int i = s.indexOf("data=");
        if (i < 0) return null;
        String v = s.substring(i + 5).trim();
        if (v.startsWith("true")) return Boolean.TRUE;
        if (v.startsWith("false")) return Boolean.FALSE;
        if (v.startsWith("null")) return null;
        int end = 0;
        while (end < v.length() && (Character.isDigit(v.charAt(end)) || v.charAt(end) == '-')) end++;
        if (end == 0) return null;
        try {
            return Integer.parseInt(v.substring(0, end)) == 2;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Boolean isAcOn() {
        return boolFromReply(readAc());
    }

    public static Boolean isAuto() {
        return boolFromReply(readAuto());
    }

    private static String seatGet(String action, int area) {
        HashMap<String, Object> p = new HashMap<>();
        p.put("action", action);
        p.put("data", Integer.valueOf(area));
        return call(M_SEAT_GET, p);
    }

    private static String seatSet(String action, int area, int level) {
        HashMap<String, Object> p = new HashMap<>();
        p.put("action", action);
        p.put("area", Integer.valueOf(area));
        p.put("data", Integer.valueOf(level));
        return call(M_SEAT_SET, p);
    }

    public static String seatHeatLevel(int area) {
        return seatGet("getSeatHeatLevel", area);
    }

    public static String seatVentLevel(int area) {
        return seatGet("getSeatVentLevel", area);
    }

    public static String setSeatHeatLevel(int area, int level) {
        return seatSet("setSeatHeatLevel", area, level);
    }

    public static String setSeatVentLevel(int area, int level) {
        return seatSet("setSeatVentLevel", area, level);
    }

    public static Integer intFromReply(String reply) {
        if (reply == null) return null;
        int i = reply.indexOf("data=");
        if (i < 0) return null;
        String v = reply.substring(i + 5).trim();
        int end = 0;
        while (end < v.length() && (Character.isDigit(v.charAt(end)) || v.charAt(end) == '-')) end++;
        if (end == 0) return null;
        try {
            return Integer.valueOf(v.substring(0, end));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Стартовая логика климата.
     *
     * Если A/C запрещён — не трогаем ни AUTO, ни A/C: включение AUTO само
     * поднимает A/C, а последующее выключение A/C на этой машине гасит печку.
     * Приложение в этом режиме только задаёт температуру (Climate.start).
     *
     * Если A/C разрешён — включаем AUTO (если он ещё не включён) и оставляем A/C
     * как есть.
     */
    public static String startup(boolean allowed) {
        if (!allowed) {
            return "A/C запрещён — AUTO и A/C не трогаю";
        }
        StringBuilder sb = new StringBuilder();
        Boolean auto = isAuto();
        if (auto == null) {
            String r = setAuto(true);
            sb.append(ok(r) ? "AUTO вкл (нет чтения)" : "AUTO ошибка").append("; ");
        } else if (auto.booleanValue()) {
            sb.append("AUTO уже включён; ");
        } else {
            String r = setAuto(true);
            sb.append(ok(r) ? "AUTO вкл" : "AUTO ошибка").append("; ");
        }
        sb.append("A/C разрешён");
        return sb.toString();
    }

    private static boolean ok(String reply) {
        return reply != null && reply.contains("code=000000");
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }
}
