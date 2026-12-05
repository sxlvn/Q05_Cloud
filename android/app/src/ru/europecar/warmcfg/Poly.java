package ru.q05cloud.app;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.IBinder;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import dalvik.system.PathClassLoader;

/**
 * Полимерный сервис платформы (тот же, через который стороннего приложения управляет
 * лимитом заряда, окнами и сиденьями).
 *
 * Устройство:
 *   ServiceManager.getService("polymeric_service") → IPolymericService$Stub.asInterface
 *   WTRequestModel$Build.create(code1, code2, map) → callMethod(...) → результат.getData()
 *
 * Классы берутся из чужого APK через PathClassLoader.
 */
public final class Poly {

    private static Object svc;
    private static Object builder;
    private static Method createMethod;
    private static Method callMethod;
    private static ClassLoader loader;

    private Poly() { }

    private static boolean init(Context ctx) {
        if (svc != null) return true;
        try {
            Class<?> sm = Refl.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) sm.getMethod("getService", String.class)
                    .invoke(null, "polymeric_service");
            if (binder == null) {
                Booker.appendLog("[poly] polymeric_service нет");
                return false;
            }
            String pkg = "com.wt.vehiclecenter";
            ApplicationInfo ai;
            try {
                ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            } catch (Throwable t) {
                pkg = "com.wt.tinnovecoreservice";
                ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            }
            loader = new PathClassLoader(ai.sourceDir, ClassLoader.getSystemClassLoader());
            Class<?> stub = loader.loadClass("com.tinnove.polymericservice.IPolymericService$Stub");
            svc = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);

            Class<?> buildCls = loader.loadClass("com.tinnove.polymericservice.base.model.WTRequestModel$Build");
            builder = buildCls.getField("INSTANCE").get(null);
            createMethod = buildCls.getMethod("create", int.class, int.class, Map.class);

            Class<?> reqCls = loader.loadClass("com.tinnove.polymericservice.base.model.WTRequestModel");
            callMethod = svc.getClass().getMethod("callMethod", reqCls);
            Booker.appendLog("[poly] подключён (" + pkg + ")");
            return svc != null && createMethod != null && callMethod != null;
        } catch (Throwable t) {
            Booker.appendLog("[poly] init ERR " + (t.getCause() != null ? t.getCause() : t));
            svc = null;
            return false;
        }
    }


    /** Загрузчик классов вендор-сервиса (после init). */
    static ClassLoader vendorLoader() {
        return loader;
    }

    /** Готов ли polymeric (для внешних модулей). */
    static boolean ready(Context ctx) {
        return init(ctx);
    }

    /** Вызов метода сервиса: код группы, код метода, параметры. */
    public static Object call(Context ctx, int group, int code, Map<String, Object> params) {
        try {
            if (!init(ctx)) return null;
            Object request = createMethod.invoke(builder, group, code,
                    params == null ? Collections.emptyMap() : params);
            Object result = callMethod.invoke(svc, request);
            if (result == null) return null;
            return result.getClass().getMethod("getData").invoke(result);
        } catch (Throwable t) {
            Booker.appendLog("[poly] call(" + group + "," + code + ") ERR "
                    + (t.getCause() != null ? t.getCause() : t));
            return null;
        }
    }

    /** Сырой объект по алиасу: массивы/композитные значения (распределение энергии). */
    static Object aliasRaw(Context ctx, String name) {
        Map<String, Object> p = new HashMap<>();
        p.put("request_params_vs_alias", name);
        return call(ctx, 1101, 1014, p);
    }

    /** Чтение состояния по псевдониму (vc_alias_...), как делает стороннего приложения. */
    public static String alias(Context ctx, String name) {
        Map<String, Object> p = new HashMap<>();
        p.put("request_params_vs_alias", name);
        Object data = call(ctx, 1101, 1014, p);
        return data == null ? null : String.valueOf(data);
    }

    static Double numberAlias(Context ctx, String name) {
        String value = alias(ctx, name);
        if (value == null) return null;
        try {
            double parsed = Double.parseDouble(value.trim().replace(',', '.'));
            return Double.isFinite(parsed) ? parsed : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static org.json.JSONObject chargingMetrics(Context ctx) throws org.json.JSONException {
        Double volts = numberAlias(ctx, "vc_alias_charge_input_voltage");
        if (volts == null || volts <= 0) {
            Double output = numberAlias(ctx, "vc_alias_charge_output_voltage");
            if (output != null && output >= 0) volts = output;
        }
        Double amps = numberAlias(ctx, "vc_alias_charge_input_current");
        Double kw = null;
        if (volts != null && volts > 50 && amps != null && amps > 0.5) {
            kw = volts * amps / 1000.0;
        } else {
            Double power = numberAlias(ctx, "vc_alias_charge_power");
            if (power != null && power >= 0) kw = power / 10.0;
        }
        return new org.json.JSONObject().put("volts", volts).put("amps", amps).put("kw", kw);
    }

    /** Сводка состояния зарядки из полимерного сервиса. */
    public static String chargeState(Context ctx) {
        return "charger_state=" + alias(ctx, "vc_alias_charger_state")
                + " connect_state=" + alias(ctx, "vc_alias_connect_state")
                + " voltage=" + alias(ctx, "vc_alias_charge_input_voltage");
    }

    /** Лимит заряда, проценты. 0 — не удалось прочитать. */    public static int chargeLimit(Context ctx) {
        Object data = call(ctx, 1101, 2227, null);
        try {
            if (data instanceof Number) return ((Number) data).intValue();
            if (data != null) return Integer.parseInt(data.toString().trim());
        } catch (Throwable ignored) { }
        return 0;
    }

    /** Установить лимит заряда: основной вызов и дубль через псевдоним. */
    public static String setChargeLimit(Context ctx, int pct) {
        int v = Math.max(50, Math.min(100, pct));
        Map<String, Object> p = new HashMap<>();
        p.put("request_params_value", v);
        Object r1 = call(ctx, 1101, 2226, p);

        Map<String, Object> p2 = new HashMap<>();
        p2.put("request_params_vs_alias", "vc_alias_charge_max_limit");
        p2.put("request_params_value", v);
        Object r2 = call(ctx, 1101, 1004, p2);

        Booker.appendLog("[poly] лимит " + v + "% → " + r1 + " / " + r2);
        return "лимит заряда: " + v + "%";
    }
}
