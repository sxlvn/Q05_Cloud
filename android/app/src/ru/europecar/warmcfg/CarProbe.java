package ru.q05cloud.app;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;

/** Выгрузка списка автомобильных свойств (CarPropertyManager) — работает под системным UID. */
public final class CarProbe {

    private CarProbe() { }

    private static final int[][] READ_PROPS = {
            {0x15400510, 15}, {0x15400510, 240},
            {0x15400501, 15}, {0x15400501, 240},
            {0x1540050b, 1}, {0x1540050b, 15},
            {0x15400513, 1}, {0x15400513, 15},
    };

    /** Чтение нескольких свойств (для отладки). */
    public static String readSome(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            Object pm = CarLink.manager(ctx, "property");
            Method getInt = pm.getClass().getMethod("getIntProperty", int.class, int.class);
            for (int[] p : READ_PROPS) {
                try {
                    Object v = getInt.invoke(pm, p[0], p[1]);
                    sb.append(String.format("0x%08x area=%d = %s%n", p[0], p[1], v));
                } catch (Throwable t) {
                    Throwable c = t.getCause() != null ? t.getCause() : t;
                    sb.append(String.format("0x%08x area=%d ERR %s%n", p[0], p[1], c));
                }
            }
        } catch (Throwable t) {
            sb.append("ERR ").append(t);
        }
        Booker.appendLog("read: " + sb.toString().replace("\n", " | "));
        return sb.toString();
    }

    /** Чтение одного int-свойства. */
    public static String readOne(Context ctx, int propId, int area) {
        try {
            Object pm = CarLink.manager(ctx, "property");
            Method getInt = pm.getClass().getMethod("getIntProperty", int.class, int.class);
            Object v = getInt.invoke(pm, propId, area);
            return String.format("0x%08x area=%d = %s", propId, area, v);
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return String.format("0x%08x area=%d ERR %s", propId, area, c);
        }
    }

    // Менеджер свойств создаётся один раз на 30 секунд: раньше Car.createCar
    // вызывался на каждое чтение, а за один отчёт их десятки.
    private static volatile Object cachedPm;
    private static volatile long cachedPmAt;

    private static Object propManager(Context ctx) throws Exception {
        return CarLink.manager(ctx, "property");
    }

    private static void dropCache() {
        CarLink.reset();
    }

    /** Чтение int-свойства через Car API; null — если свойство недоступно. */
    public static Integer readInt(Context ctx, int propId, int area) {
        try {
            Object pm = propManager(ctx);
            Method get = pm.getClass().getMethod("getIntProperty", int.class, int.class);
            Object v = get.invoke(pm, propId, area);
            return v instanceof Integer ? (Integer) v : null;
        } catch (Throwable t) {
            dropCache();
            return null;
        }
    }

    /** Чтение float-свойства через Car API; null — если свойство недоступно. */
    public static Float readFloat(Context ctx, int propId, int area) {
        try {
            Object pm = propManager(ctx);
            Method get = pm.getClass().getMethod("getFloatProperty", int.class, int.class);
            Object v = get.invoke(pm, propId, area);
            return v instanceof Float ? (Float) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Запись int-свойства. */
    public static String writeInt(Context ctx, int propId, int area, int value) {
        String err = "";
        for (int i = 0; i < 8; i++) {
            try {
                Object pm = propManager(ctx);
                Method set = pm.getClass().getMethod("setIntProperty", int.class, int.class, int.class);
                set.invoke(pm, propId, area, value);
                return String.format("set 0x%08x area=%d = %d OK", propId, area, value);
            } catch (Throwable t) {
                Throwable c = t.getCause() != null ? t.getCause() : t;
                err = String.valueOf(c);
                try { Thread.sleep(2000); } catch (InterruptedException ignored) { }
            }
        }
        return String.format("set 0x%08x area=%d = %d ERR %s", propId, area, value, err);
    }

    /** Запись float-свойства. */
    public static String writeFloat(Context ctx, int propId, int area, float value) {
        String err = "";
        for (int i = 0; i < 8; i++) {
            try {
                Object pm = CarLink.manager(ctx, "property");
                Method set = pm.getClass().getMethod("setFloatProperty", int.class, int.class, float.class);
                set.invoke(pm, propId, area, value);
                return String.format("setf 0x%08x area=%d = %.1f OK", propId, area, value);
            } catch (Throwable t) {
                Throwable c = t.getCause() != null ? t.getCause() : t;
                err = String.valueOf(c);
                try { Thread.sleep(2000); } catch (InterruptedException ignored) { }
            }
        }
        return String.format("setf 0x%08x area=%d = %.1f ERR %s", propId, area, value, err);
    }

    /** Кандидаты на температуру тяговой батареи. */
    static final int[] BATTERY_PROPS = {
            0x294036aa, // BATT_INFO (7 областей)
            0x29403705, // TEMPERATURE_INFO (4 области)
            0x21403491, // BCM_T_BATT_DATA
            0x21403687, // BATT_OVER_HEAT
            0x2140368a, // BMS_BATT_RESID_PWR
            0x214036be, // BMS_SOC_INFO
            0x217034a7, // PCU_BATT_HEAT_SLP_TI
            0x11600309, // EV_BATTERY_LEVEL (контроль)
    };

    /** Читает произвольное свойство (сначала float, потом int, потом byte[]) и пишет в журнал. */
    public static String readAny(Context ctx, int propId, int area) {
        String r;
        try {
            Object pm = CarLink.manager(ctx, "property");
            if (pm == null) return "no property manager";
            r = String.format("0x%08x area=%d ", propId, area);
            try {
                Object v = pm.getClass().getMethod("getFloatProperty", int.class, int.class).invoke(pm, propId, area);
                r += "float " + v;
            } catch (Throwable t1) {
                try {
                    Object v = pm.getClass().getMethod("getIntProperty", int.class, int.class).invoke(pm, propId, area);
                    r += "int " + v;
                } catch (Throwable t2) {
                    Object v = pm.getClass().getMethod("getProperty", int.class, int.class).invoke(pm, propId, area);
                    r += "obj " + (v == null ? "null" : v + " / " + v.getClass().getSimpleName());
                }
            }
        } catch (Throwable t) {
            Throwable c = t;
            while (c.getCause() != null) c = c.getCause();
            r = String.format("0x%08x area=%d ERR %s", propId, area, c);
        }
        Booker.appendLog("cr " + r);
        return r;
    }

    /** Запись float-свойства по номеру (для экспериментов). */
    public static String writeAnyFloat(Context ctx, int propId, int area, float value) {
        String r = writeFloat(ctx, propId, area, value);
        Booker.appendLog("cw " + r);
        return r;
    }

    /** Слушает изменения свойств и пишет каждое в журнал (до отписки). */
    private static Object sCb;
    private static Object sCbPm;

    public static String subscribe(Context ctx, int[] props) {
        try {
            final Object pm = CarLink.manager(ctx, "property");
            if (pm == null) return "no property manager";

            Class<?> cbCls = Refl.forName("android.car.hardware.CarPropertyManager$CarPropertyEventCallback");
            InvocationHandler h = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) {
                    String name = method.getName();
                    if ("onChangeEvent".equals(name) && args != null && args.length == 1 && args[0] != null) {
                        try {
                            Object ev = args[0];
                            Class<?> evCls = ev.getClass();
                            int id = (Integer) evCls.getMethod("getPropertyId").invoke(ev);
                            int area = (Integer) evCls.getMethod("getAreaId").invoke(ev);
                            Object val = evCls.getMethod("getValue").invoke(ev);
                            long ts = (Long) evCls.getMethod("getTimestamp").invoke(ev);
                            Booker.appendLog(String.format("[шина] 0x%08x area=%d = %s (t=%d)",
                                    id, area, val, ts / 1_000_000_000L));
                        } catch (Throwable ignored) { }
                    } else if ("onErrorEvent".equals(name) && args != null && args.length == 2) {
                        Booker.appendLog("[шина] ошибка 0x" + Integer.toHexString((Integer) args[0])
                                + " код " + args[1]);
                    }
                    return null;
                }
            };
            Object cb = Proxy.newProxyInstance(CarProbe.class.getClassLoader(), new Class<?>[]{cbCls}, h);
            Method reg = pm.getClass().getMethod("registerCallback", cbCls, float.class);
            StringBuilder sb = new StringBuilder();
            for (int p : props) {
                try {
                    reg.invoke(pm, cb, 1.0f);
                    sb.append(String.format("0x%08x ", p));
                } catch (Throwable t) {
                    Throwable c = t.getCause() != null ? t.getCause() : t;
                    sb.append(String.format("0x%08x ERR(%s) ", p, c));
                }
            }
            sCb = cb;
            sCbPm = pm;
            Booker.appendLog("[шина] подписка: " + sb);
            return "subscribed " + sb;
        } catch (Throwable t) {
            Throwable c = t;
            while (c.getCause() != null) c = c.getCause();
            Booker.appendLog("[шина] подписка ERR " + c);
            return "ERR " + c;
        }
    }

    public static String unsubscribe(Context ctx) {
        try {
            if (sCb != null && sCbPm != null) {
                Class<?> cbCls = Refl.forName("android.car.hardware.CarPropertyManager$CarPropertyEventCallback");
                sCbPm.getClass().getMethod("unregisterCallback", cbCls).invoke(sCbPm, sCb);
                sCb = null;
                sCbPm = null;
                Booker.appendLog("[шина] отписка выполнена");
                return "unsubscribed";
            }
            return "not subscribed";
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    /**
     * Сканирует все автомобильные свойства и выводит те, чьи значения похожи
     * на температуру (-40..80 °C или 0..800 в десятых) — так ищем температуру
     * тяговой батареи, не зная точного имени свойства.
     */
    public static String scanTemps(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            Object pm = CarLink.manager(ctx, "property");
            if (pm == null) return "no property manager";
            Class<?> cfgCls = Refl.forName("android.car.hardware.CarPropertyConfig");
            @SuppressWarnings("unchecked")
            List<Object> list = (List<Object>) pm.getClass().getMethod("getPropertyList").invoke(pm);
            Method getFloat = pm.getClass().getMethod("getFloatProperty", int.class, int.class);
            Method getInt = pm.getClass().getMethod("getIntProperty", int.class, int.class);
            int scanned = 0;
            for (Object cfg : list) {
                int id = Integer.parseInt(String.valueOf(cfgCls.getMethod("getPropertyId").invoke(cfg)));
                Object typeObj = cfgCls.getMethod("getPropertyType").invoke(cfg);
                String type = typeObj instanceof Class ? ((Class<?>) typeObj).getSimpleName() : "";
                int[] areas = (int[]) cfgCls.getMethod("getAreaIds").invoke(cfg);
                int[] use = (areas == null || areas.length == 0) ? new int[]{0} : areas;
                for (int area : use) {
                    scanned++;
                    try {
                        Number num = null;
                        if ("Float".equals(type)) {
                            Object v = getFloat.invoke(pm, id, area);
                            if (v instanceof Float) num = (Float) v;
                        } else if ("Integer".equals(type)) {
                            Object v = getInt.invoke(pm, id, area);
                            if (v instanceof Integer) num = (Integer) v;
                        }
                        if (num == null) continue;
                        double d = num.doubleValue();
                        // -1 у вендора означает «нет данных»; такие пропускаем.
                        if (d == -1.0) continue;
                        boolean looksTemp = (d >= -40.0 && d <= 80.0);
                        boolean looksTenths = (d > 80.0 && d <= 800.0);
                        if (looksTemp || looksTenths) {
                            if (sb.indexOf(String.format("0x%08x", id)) < 0) {
                                sb.append(String.format("0x%08x %s areas=%d = %s%s%n",
                                        id, type, use.length, num,
                                        looksTenths ? " (десятые)" : ""));
                            }
                        }
                    } catch (Throwable ignored) { }
                }
            }
            sb.append("проверено свойств: ").append(scanned);
            return sb.toString();
        } catch (Throwable t) {
            return "scanTemps ERR " + t;
        }
    }

    /** Читает все кандидаты на температуру батареи и пишет их в журнал. */
    public static String probeBattery(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            Object pm = CarLink.manager(ctx, "property");
            if (pm == null) return "no property manager";

            Class<?> cfgCls = Refl.forName("android.car.hardware.CarPropertyConfig");
            @SuppressWarnings("unchecked")
            List<Object> list = (List<Object>) pm.getClass().getMethod("getPropertyList").invoke(pm);

            Method getFloat = pm.getClass().getMethod("getFloatProperty", int.class, int.class);
            Method getInt = pm.getClass().getMethod("getIntProperty", int.class, int.class);

            for (int want : BATTERY_PROPS) {
                Object found = null;
                for (Object cfg : list) {
                    Object idObj = cfgCls.getMethod("getPropertyId").invoke(cfg);
                    int id = Integer.parseInt(String.valueOf(idObj));
                    if (id == want) { found = cfg; break; }
                }
                if (found == null) {
                    sb.append(String.format("0x%08x: нет в списке свойств%n", want));
                    continue;
                }
                Object typeObj = cfgCls.getMethod("getPropertyType").invoke(found);
                String type = typeObj instanceof Class ? ((Class<?>) typeObj).getSimpleName() : String.valueOf(typeObj);
                int[] areas = (int[]) cfgCls.getMethod("getAreaIds").invoke(found);
                sb.append(String.format("0x%08x (%s) areas=%s%n", want, type,
                        areas == null ? "[]" : Arrays.toString(areas)));
                int[] use = (areas == null || areas.length == 0) ? new int[]{0} : areas;
                for (int area : use) {
                    try {
                        Object v;
                        if ("Float".equals(type)) v = getFloat.invoke(pm, want, area);
                        else if ("Integer".equals(type)) v = getInt.invoke(pm, want, area);
                        else v = "type " + type + " не читается";
                        sb.append(String.format("    area %d = %s%n", area, v));
                    } catch (Throwable t) {
                        Throwable c = t.getCause() != null ? t.getCause() : t;
                        sb.append(String.format("    area %d ERR %s%n", area, c));
                    }
                }
            }
        } catch (Throwable t) {
            Throwable c = t;
            while (c.getCause() != null) c = c.getCause();
            sb.append("ERR ").append(c);
        }
        Booker.appendLog("battery: " + sb.toString().replace("\n", " | "));
        return sb.toString();
    }

    /** Чтение «сенсора» авто (CarSensorManager) — отдельный API от CarPropertyManager. */
    public static String sensor(Context ctx, int id) {
        try {
            Object sm = CarLink.manager(ctx, "sensor");
            if (sm == null) return "нет CarSensorManager";
            Object ev = sm.getClass().getMethod("getLatestSensorEvent", int.class).invoke(sm, id);
            if (ev == null) return String.format("sensor 0x%08x: null", id);
            Class<?> ec = ev.getClass();
            Object ts = field(ec, ev, "timestamp");
            Object iv = field(ec, ev, "intValues");
            Object fv = field(ec, ev, "floatValues");
            return String.format("sensor 0x%08x ts=%s int=%s float=%s", id, ts,
                    iv instanceof int[] ? Arrays.toString((int[]) iv) : iv,
                    fv instanceof float[] ? Arrays.toString((float[]) fv) : fv);
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return String.format("sensor 0x%08x ERR %s", id, c);
        }
    }

    private static Object field(Class<?> c, Object o, String name) throws Exception {
        try {
            return c.getField(name).get(o);
        } catch (Throwable t) {
            java.lang.reflect.Field f = c.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(o);
        }
    }

    /** Сводка: откуда можно взять процент заряда. */
    public static String soc(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("EV_LEVEL=").append(readAnyQuiet(ctx, 0x11600309, 0));
        for (int id : SOC_SENSORS) {
            sb.append(" | ").append(sensor(ctx, id));
        }
        return sb.toString();
    }

    static final int[] SOC_SENSORS = {
            826278488,  // SENSOR_TYPE_POWER_BATTERY_REMAIN_SOC
            826279194,  // SENSOR_TYPE_BMS_CHRHSTS
            826278538,  // SENSOR_TYPE_BODY_MIX_INFO_CHRGSTS
            557855924,  // SENSOR_TYPE_EV_REMAINING
            291504905,  // EV_BATTERY_LEVEL (как сенсор)
    };

    private static String readAnyQuiet(Context ctx, int propId, int area) {
        try {
            Object pm = CarLink.manager(ctx, "property");
            Method getF = pm.getClass().getMethod("getFloatProperty", int.class, int.class);
            return String.valueOf(getF.invoke(pm, propId, area));
        } catch (Throwable t) {
            return "ERR";
        }
    }

    /** Чтение int-свойства напрямую (getIntProperty), без подбора типа. */
    public static String readIntRaw(Context ctx, int propId, int area) {
        try {
            Object pm = CarLink.manager(ctx, "property");
            Method get = pm.getClass().getMethod("getIntProperty", int.class, int.class);
            Object v = get.invoke(pm, propId, area);
            return String.format("0x%08x area=%d int %s", propId, area, v);
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return String.format("0x%08x area=%d ERR %s", propId, area, c);
        }
    }

    /** Короткий ответ для журнала: полный список лежит в файле. */
    public static String dumpShort(Context ctx) {
        String all = dump(ctx);
        int lines = all.split("\n").length;
        return "carprops: " + lines + " строк, " + all.length() + " символов -> cache/carprops.txt";
    }

    public static String dump(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            Object pm = CarLink.manager(ctx, "property");
            if (pm == null) return "no property manager";

            Method getList = pm.getClass().getMethod("getPropertyList");
            List<?> list = (List<?>) getList.invoke(pm);
            sb.append("properties: ").append(list == null ? 0 : list.size()).append("\n");

            if (list != null) {
                for (Object cfg : list) {
                    Class<?> c = cfg.getClass();
                    Object idObj = c.getMethod("getPropertyId").invoke(cfg);
                    int id = idObj instanceof Integer ? (Integer) idObj : Integer.parseInt(String.valueOf(idObj));
                    Object typeObj = c.getMethod("getPropertyType").invoke(cfg);
                    String type = typeObj instanceof Class ? ((Class<?>) typeObj).getSimpleName()
                            : String.valueOf(typeObj);
                    int[] areas = (int[]) c.getMethod("getAreaIds").invoke(cfg);
                    sb.append(String.format("0x%08x type=%s areas=%s%n", id, type,
                            areas == null ? "[]" : Arrays.toString(areas)));
                }
            }
        } catch (Throwable t) {
            Throwable c = t;
            while (c.getCause() != null) c = c.getCause();
            sb.append("ERR ").append(c);
            for (StackTraceElement el : c.getStackTrace()) {
                sb.append("\n  at ").append(el);
            }
        }

        try {
            File f = new File(ctx.getCacheDir(), "carprops.txt");
            FileWriter w = new FileWriter(f, false);
            w.write(sb.toString());
            w.close();
            Booker.appendLog("carprops: " + f.getAbsolutePath() + " (" + sb.length() + " chars)");
        } catch (Throwable t) {
            Booker.appendLog("carprops write err: " + t);
        }
        return sb.toString();
    }
}
