package ru.q05cloud.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

import java.lang.reflect.Method;

/**
 * Кузов: замки, окна, багажник.
 *
 * Источник поведения — стороннее приложение; реализация использует штатные свойства прошивки. См. PROVENANCE.md.
 *  - замки через системный broadcast vswidget.to.doorlock (2 — закрыть, 1 — открыть)
 *    и через автомобильные свойства;
 *  - окна через свойство Protocol.WINDOW_PROP (area 0x550 = все окна, значение 0..100 %).
 */
public final class Body {

    /** Двери: Protocol.DOOR_LOCK, boolean, площадки 85/1/4/16/64. */
    private static final int DOOR_LOCK = Protocol.DOOR_LOCK;
    private static final int[] DOOR_AREAS = {85, 1, 4, 16, 64};

    /** Общее состояние замка: Protocol.LOCK_PROP2, 1 — закрыто, 2 — открыто. */
    private static final int LOCK_STATE = Protocol.LOCK_PROP2;

    /** Окна на запись: Protocol.WINDOW_PROP, проценты 0..100, area 0x550 — все четыре. */
    private static final int WINDOW = Protocol.WINDOW_PROP;
    private static final int WINDOW_ALL = Protocol.WINDOW_ALL;
    /** Окна на чтение: Protocol.WINDOW_VIRT, по зонам 16/64/256/1024 (перед-лево … зад-право). */
    private static final int WINDOW_READ = Protocol.WINDOW_VIRT;
    private static final int[] WINDOW_AREAS = {16, 64, 256, 1024};

    /** Багажник: Protocol.TRUNK_VIRT — положение крышки. */
    private static final int TRUNK = Protocol.TRUNK_VIRT;

    /** Файл управления MCU (импульс пробуждения). */
    static final String FayCtrl = "/proc/fayctrl";

    private Body() { }

    /** Broadcast в системный виджет-сервис (как у стороннего приложения). */
    static boolean widget(Context ctx, String action, int value) {
        try {
            Intent i = new Intent(action);
            i.setComponent(new ComponentName("com.wt.tinnovecoreservice",
                    "com.tinnove.polymericservice.vehiclecenter.widgetreceiver"
                            + ".WidgetUserIntentHandleReceiver"));
            i.putExtra("vehiclecenter_widget_event_key", value);
            i.addFlags(0x11000000);
            ctx.sendBroadcast(i);

            Intent i2 = new Intent(action);
            i2.setPackage("com.wt.tinnovecoreservice");
            i2.putExtra("vehiclecenter_widget_event_key", value);
            i2.addFlags(0x11000000);
            ctx.sendBroadcast(i2);
            return true;
        } catch (Throwable t) {
            Booker.appendLog("[body] broadcast " + action + " ERR " + t);
            return false;
        }
    }

    private static Object propManager(Context ctx) throws Exception {
        return CarLink.manager(ctx, "property");
    }

    static boolean setInt(Context ctx, int id, int area, int value) {
        try {
            Object pm = propManager(ctx);
            Method m = pm.getClass().getMethod("setIntProperty", int.class, int.class, int.class);
            m.invoke(pm, id, area, value);
            return true;
        } catch (Throwable t) {
            Booker.appendLog("[body] setInt 0x" + Integer.toHexString(id) + " ERR " + cause(t));
            return false;
        }
    }

    static boolean setBool(Context ctx, int id, int area, boolean value) {
        try {
            Object pm = propManager(ctx);
            Method m = pm.getClass().getMethod("setBooleanProperty", int.class, int.class, boolean.class);
            m.invoke(pm, id, area, value);
            return true;
        } catch (Throwable t) {
            Booker.appendLog("[body] setBool 0x" + Integer.toHexString(id) + " ERR " + cause(t));
            return false;
        }
    }

    static Integer getInt(Context ctx, int id, int area) {
        try {
            Object pm = propManager(ctx);
            Method m = pm.getClass().getMethod("getIntProperty", int.class, int.class);
            Object v = m.invoke(pm, id, area);
            return v instanceof Integer ? (Integer) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static final int HVAC_AREA = Protocol.HVAC_AREA;
    private static final int HVAC_FAN_READ = Protocol.STATE;
    private static final int HVAC_FAN_WRITE = Protocol.FAN;
    private static final int HVAC_RECIRC = Protocol.HVAC_RECIRC_STATE;

    static Integer climateFan(Context ctx) {
        Integer value = getInt(ctx, HVAC_FAN_READ, HVAC_AREA);
        return value != null && value >= 0 && value <= 8 ? value : null;
    }

    static Boolean climateRecirc(Context ctx) {
        Integer value = getInt(ctx, HVAC_RECIRC, HVAC_AREA);
        return value != null && (value == 0 || value == 1) ? value == 0 : null;
    }

    static String setClimateFan(Context ctx, int level) {
        return setInt(ctx, HVAC_FAN_WRITE, HVAC_AREA, level)
                ? "вентилятор: запрошен уровень " + level : "вентилятор: команда не принята";
    }

    static String setClimateRecirc(Context ctx, boolean on) {
        return setInt(ctx, HVAC_RECIRC, HVAC_AREA, on ? 0 : 1)
                ? "рециркуляция: команда принята" : "рециркуляция: команда не принята";
    }

    private static final Integer[] tireTemperatures = new Integer[4];
    private static final long[] tireTemperatureAt = new long[4];

    /**
     * Температуры четырёх колёс — как у стороннего приложения: одно чтение за отчёт,
     * потому что машина присылает по одному колесу за раз.
     *
     * Отличие от них: кэш сохраняем на диск. Их значения живут только в памяти
     * процесса и обнуляются при перезапуске, из-за чего в интерфейсе появляются
     * свежие «20/19/19/19» — выдуманные числа. Мы вместо этого помним реальные.
     */
    static org.json.JSONArray tireTemperatures(Context ctx) {
        long now = android.os.SystemClock.elapsedRealtime();
        loadTireCache(ctx);
        // Машина присылает по одному колесу за чтение. Раньше мы читали один раз
        // за отчёт, поэтому полный набор собирался минутами. Теперь за один отчёт
        // делаем несколько быстрых чтений подряд, пока не соберём все четыре.
        for (int attempt = 0; attempt < 14; attempt++) {
            boolean updated = readTireOnce(ctx, now);
            if (countRecent(now) >= 4) break;
            if (updated) {
                try {
                    Thread.sleep(120L);
                } catch (Throwable ignored) { }
            }
        }
        org.json.JSONArray result = new org.json.JSONArray();
        for (int i = 0; i < tireTemperatures.length; i++) {
            result.put(tireTemperatures[i] != null && now - tireTemperatureAt[i] < 3600000L
                    ? tireTemperatures[i] : org.json.JSONObject.NULL);
        }
        return result;
    }

    /** Одно чтение температуры: обновляет одно колесо. true — значение обновилось. */
    private static boolean readTireOnce(Context ctx, long now) {
        try {
            Integer wheel = VCar.intValue(826279462, 0);
            if (wheel == null || wheel < 1 || wheel > 4) wheel = getInt(ctx, 692073537, 53);
            Integer temperature = VCar.intValue(826278657, 0);
            if (temperature == null || temperature < -40 || temperature > 150) {
                Integer raw = getInt(ctx, 692073537, 38);
                if (raw != null && raw >= 0 && raw <= 255) temperature = raw - 40;
            }
            if (wheel != null && wheel >= 1 && wheel <= 4 && temperature != null
                    && temperature >= -40 && temperature <= 120) {
                tireTemperatures[wheel - 1] = temperature;
                tireTemperatureAt[wheel - 1] = now;
                saveTireCache(ctx);
                return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /** Сколько колёс имеют значение, прочитанное в этом же отчёте (за последние 15 с). */
    private static int countRecent(long now) {
        int n = 0;
        for (int i = 0; i < tireTemperatureAt.length; i++) {
            if (tireTemperatures[i] != null && now - tireTemperatureAt[i] < 15000L) n++;
        }
        return n;
    }

    private static void loadTireCache(Context ctx) {
        try {
            android.content.SharedPreferences sp = ctx.getSharedPreferences("q05", 0);
            if (!sp.getBoolean("tireLoaded", false)) {
                for (int i = 0; i < 4; i++) {
                    int v = sp.getInt("tire" + i, Integer.MIN_VALUE);
                    if (v != Integer.MIN_VALUE) tireTemperatures[i] = v;
                    tireTemperatureAt[i] = sp.getLong("tireAt" + i, 0L);
                }
                sp.edit().putBoolean("tireLoaded", true).apply();
            }
        } catch (Throwable ignored) { }
    }

    private static void saveTireCache(Context ctx) {
        try {
            android.content.SharedPreferences sp = ctx.getSharedPreferences("q05", 0);
            android.content.SharedPreferences.Editor e = sp.edit();
            for (int i = 0; i < 4; i++) {
                if (tireTemperatures[i] != null) e.putInt("tire" + i, tireTemperatures[i]);
                e.putLong("tireAt" + i, tireTemperatureAt[i]);
            }
            e.apply();
        } catch (Throwable ignored) { }
    }

    private static final int HVAC_AC = Protocol.HVAC_AC;
    private static final int HVAC_AUTO = Protocol.HVAC_AUTO;
    private static final int HVAC_GLASS_HEAT = Protocol.DEFROST_VIRT;
    private static final int HVAC_AIRFLOW = Protocol.HVAC_AIRFLOW;

    static org.json.JSONObject climateModes() throws org.json.JSONException {
        org.json.JSONObject modes = new org.json.JSONObject();
        modes.put("ac", climateMode(HVAC_AC, 1));
        modes.put("auto", climateMode(HVAC_AUTO, 1));
        modes.put("defrost", climateMode(HVAC_GLASS_HEAT, 1));
        modes.put("rearheat", climateMode(HVAC_GLASS_HEAT, 2));
        Integer airflow = VCar.intValue(HVAC_AIRFLOW, 1);
        if (airflow != null && airflow >= 1 && airflow <= 7) modes.put("airflow", airflow);
        return modes;
    }

    private static Boolean climateMode(int property, int area) {
        Integer value = VCar.intValue(property, area);
        return value != null && (value == 1 || value == 2) ? value == 2 : null;
    }

    static String setClimateMode(Context ctx, String mode, boolean on) {
        int property;
        int area = 1;
        switch (mode) {
            case "ac": property = HVAC_AC; break;
            case "auto":
                if (!on && !Boolean.TRUE.equals(ignitionOn(ctx)) && !Boolean.FALSE.equals(locked(ctx))) {
                    return "климат: ручной режим недоступен при выключенном зажигании и запертом автомобиле";
                }
                property = HVAC_AUTO;
                break;
            case "defrost": property = HVAC_GLASS_HEAT; break;
            case "rearheat": property = HVAC_GLASS_HEAT; area = 2; break;
            default: return "климат: неизвестный режим";
        }
        return VCar.setInt(ctx, property, area, on ? 2 : 1)
                ? "климат: команда режима принята" : "климат: команда режима не принята";
    }

    static String setClimateAirflow(Context ctx, int mode) {
        int[][] sequence = {{1}, {3, 8}, {3}, {4}, {1, 10}, {3, 8, 10}, {1, 10, 9}};
        for (int i = 0; i < sequence[mode - 1].length; i++) {
            if (i > 0) {
                android.os.SystemClock.sleep(700);
                if (!Boolean.TRUE.equals(Climate.isOn(ctx))) return "климат: обдув не изменён, климат выключен";
            }
            if (!VCar.setInt(ctx, HVAC_AIRFLOW, 1, sequence[mode - 1][i])) {
                return "климат: команда направления не принята";
            }
        }
        return "климат: направление запрошено";
    }

    static Boolean ignitionOn(Context ctx) {
        Integer ignition = getInt(ctx, 289408009, 0);
        Integer powerMode = getInt(ctx, 826278401, 0);
        if ((ignition != null && ignition >= 3) || (powerMode != null && powerMode >= 3)) {
            return true;
        }
        if ((ignition != null && ignition >= 1) || (powerMode != null && powerMode >= 0)) {
            return false;
        }
        return null;
    }

    private static Boolean getBool(Context ctx, int id, int area) {
        try {
            Object pm = propManager(ctx);
            Method m = pm.getClass().getMethod("getBooleanProperty", int.class, int.class);
            Object v = m.invoke(pm, id, area);
            return v instanceof Boolean ? (Boolean) v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Throwable cause(Throwable t) {
        return t.getCause() != null ? t.getCause() : t;
    }

    /** CAN-keep-alive на время работы климата (как keepSoCAndCanBusAwake у стороннего приложения). */
    /** То же, что canKeepAlive — для последовательности удержания. */
    public static void keepAliveProps(Context ctx, boolean on) {
        canKeepAlive(ctx, on);
    }

    public static void canKeepAlive(Context ctx, boolean on) {
        if (on) {
            setInt(ctx, 557903969, 0, 0);
            setInt(ctx, 557856055, 0, 1);
            setInt(ctx, 557856408, 0, 1);
            setInt(ctx, 557856180, 0, 1);
            setInt(ctx, 557859178, 0, 1);
            setInt(ctx, 692074025, 0, 1);
        } else {
            setInt(ctx, 557856180, 0, 0);
            setInt(ctx, 557859178, 0, 0);
        }
    }

    /** Отладка: прочитать автомобильное свойство. */
    public static String cget(Context ctx, int id, int area) {
        Integer v = getInt(ctx, id, area);
        String r = "cget 0x" + Integer.toHexString(id) + " area=" + area + " = " + (v == null ? "нет" : String.valueOf(v));
        Booker.appendLog("[body] " + r);
        return r;
    }

    /** Отладка: записать автомобильное свойство. */
    public static String cprop(Context ctx, int id, int area, int value) {
        wakeMcu();
        boolean ok = setInt(ctx, id, area, value);
        Booker.appendLog("[body] cprop 0x" + Integer.toHexString(id) + " area=" + area + " = " + value + " -> " + ok);
        return "cprop 0x" + Integer.toHexString(id) + " area=" + area + " = " + value + (ok ? " ok" : " fail");
    }

    /** Разбудить MCU: без этого команды кузова не исполняются (как у стороннего приложения). */
    private static final Object MCU_LOCK = new Object();
    private static long lastMcuWakeMs;
    private static volatile long holdCanUntilMs;

    /**
     * Импульс G4_Wake_MCU с проверкой результата и ограничением частоты.
     * Как у стороннего приложения: читаем /proc/fayctrl до и после, повторяем не больше трёх раз
     * и не чаще, чем раз в 4 секунды, чтобы не спамить контроллер.
     */
    /**
     * Импульс G4_Wake_MCU, ровно как у стороннего приложения: пишем "0 1" в /proc/fayctrl,
     * ждём 80 мс, читаем состояние, гасим "0 0". Наш прежний импульс был 900 мс —
     * контроллер на такой длительности не просыпался.
     */
    public static boolean wakeMcu() {
        synchronized (MCU_LOCK) {
            long now = System.currentTimeMillis();
            if (now - lastMcuWakeMs < 4000L) return true;

            String before = fayctrlState();
            if (isMcuAwake(before)) {
                lastMcuWakeMs = now;
                Booker.appendLog("[mcu] уже проснулся, fayctrl=" + before);
                return true;
            }
            if (before != null && before.startsWith("0_")) {
                Booker.appendLog("[mcu] спит (fayctrl=" + before + ") -> импульс G4_Wake_MCU");
            }
            String after = pulseG4();
            if (!isMcuAwake(after)) {
                try { Thread.sleep(250); } catch (Throwable ignored) { }
                after = pulseG4();
            }
            lastMcuWakeMs = System.currentTimeMillis();
            boolean ok = isMcuAwake(after);
            Booker.appendLog("[mcu] импульс: woke=" + ok + ", fayctrl=" + after);
            return ok;
        }
    }

    /** Один импульс: "0 1" → 80 мс → чтение → "0 0". */
    private static String pulseG4() {
        writeFayctrl("0 1\n");
        try { Thread.sleep(80L); } catch (Throwable ignored) { }
        String state = fayctrlState();
        writeFayctrl("0 0\n");
        return state;
    }

    private static boolean isMcuAwake(String state) {
        if (state == null || state.isEmpty()) return false;
        return state.equals("1_0_0") || state.startsWith("1_");
    }

    /** Прямая запись в /proc/fayctrl (как у стороннего приложения), с запасным путём через su. */
    private static boolean writeFayctrl(String value) {
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(FayCtrl);
            try {
                out.write(value.getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
            return true;
        } catch (Throwable t) {
            try {
                Booker.sh("printf '" + value.replace("\n", "\\n") + "' > " + FayCtrl + " 2>/dev/null");
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    private static String fayctrlState() {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(FayCtrl));
            try {
                String line = r.readLine();
                return line == null ? "" : line.trim();
            } finally {
                r.close();
            }
        } catch (Throwable t) {
            String v = safeRead(FayCtrl);
            return v == null ? "" : v.trim();
        }
    }

    /**
     * Полное пробуждение машины перед командой кузова — последовательность стороннего приложения
     * из wakeUpVehicleMcuIfNeeded: импульс MCU, выход из IPO, essential task,
     * затем пробуждающие CAN-свойства.
     */
    public static String wakeVehicle(Context ctx) {
        StringBuilder sb = new StringBuilder();
        boolean woke = wakeMcu();
        sb.append("mcu=").append(woke);
        try {
            WtPower.setEssentialTask(1);
        } catch (Throwable ignored) { }
        try {
            String ipo = systemProperty("sys.vehicle.ipo_state");
            if (ipo != null && !ipo.isEmpty() && !"0".equals(ipo)) {
                setInt(ctx, Protocol.WAKE_IPO_EXIT, 0, 0);
                try { Thread.sleep(300L); } catch (Throwable ignored) { }
                sb.append(" | ipo_exit=").append(ipo);
            }
        } catch (Throwable ignored) { }
        int ok = 0;
        int[][] props = {
                {Protocol.WAKE_A, 1},
                {Protocol.WAKE_B, 0},
                {Protocol.WAKE_C, 1},
                {Protocol.WAKE_D, 1},
                {Protocol.WAKE_E, 1},
                {Protocol.WAKE_F, 1},
        };
        for (int[] prop : props) {
            if (setInt(ctx, prop[0], 0, prop[1])) ok++;
        }
        sb.append(" | пробуждение ").append(ok).append("/").append(props.length);
        Booker.appendLog("[wake] " + sb);
        return sb.toString();
    }

    private static String systemProperty(String key) {
        try {
            Class<?> cls = Refl.forName("android.os.SystemProperties");
            java.lang.reflect.Method get = cls.getMethod("get", String.class);
            Object v = get.invoke(null, key);
            return v == null ? null : v.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String safeRead(String path) {
        try {
            String v = Booker.sh("cat " + path + " 2>/dev/null");
            return v == null ? null : v.trim();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Держим CAN ещё немного после команды кузову, как стороннего приложения (около минуты). */
    public static void holdCan(long ms) {
        holdCanUntilMs = System.currentTimeMillis() + Math.max(0L, ms);
    }

    public static boolean canHoldNow() {
        return System.currentTimeMillis() < holdCanUntilMs;
    }

    /** Закрыть или открыть двери. */
    public static String lock(Context ctx, boolean close) {
        wakeMcu();
        StringBuilder sb = new StringBuilder(close ? "замки: закрываю" : "замки: открываю");
        widget(ctx, "vswidget.to.doorlock", close ? 2 : 1);
        int ok = 0;
        for (int area : DOOR_AREAS) {
            if (setBool(ctx, DOOR_LOCK, area, close)) ok++;
        }
        boolean alt = setInt(ctx, LOCK_STATE, 0, close ? 1 : 2);
        sb.append(" | свойств ").append(ok).append("/5");
        sb.append(" | состояние ").append(alt ? "ok" : "нет");
        if (canControlHeadlights(ctx)) {
            boolean mirrorsAccepted = requestMirrors(ctx, close);
            sb.append(" | зеркала: ").append(mirrorsAccepted ? "запрос принят" : "запрос не принят");
        } else {
            sb.append(" | зеркала: только в P");
        }
        return sb.toString();
    }

    static String window(Context ctx, int index, int percent) {
        if (index < 0 || index >= WINDOW_AREAS.length || percent < 0 || percent > 100) {
            return "стекло: неверное положение или номер";
        }
        return setInt(ctx, WINDOW, WINDOW_AREAS[index], percent)
                ? "стекло: запрошено " + percent + "%" : "стекло: команда не принята";
    }

    /** Окна: 0 — закрыть, 100 — открыть, 25 — проветрить. */
    public static String windows(Context ctx, int pct) {
        wakeMcu();
        int v = Math.max(0, Math.min(100, pct));
        boolean ok = setInt(ctx, WINDOW, WINDOW_ALL, v);
        for (int area : WINDOW_AREAS) setInt(ctx, WINDOW, area, v);
        if (!ok) return "окна: команда не принята";
        for (int attempt = 0; attempt < 12; attempt++) {
            int matching = 0;
            for (int reading : windowsEach(ctx)) {
                if (reading >= 0 && Math.abs(reading - v) <= (v == 0 ? 0 : 3)) matching++;
            }
            if (matching >= 3) return "окна: " + v + "% по трём датчикам";
            android.os.SystemClock.sleep(400);
        }
        return "окна: запрошено " + v + "%, положение ещё не подтверждено";
    }

    /** Открытие каждого стекла: [перед-лево, перед-право, зад-лево, зад-право]; -1 — нет данных.
     *  Сначала реальное свойство кузова, затем виртуальное (как у стороннего приложения). */
    public static int[] windowsEach(Context ctx) {
        int[] out = {-1, -1, -1, -1};
        // Опыт на этой машине: реальные позиции отдаёт свойство команд 322964416
        // (запросили 30 % — в нём появилось 30, окно физически приоткрылось).
        // Прежний источник 859833089 на этой прошивке всегда отдаёт нули,
        // поэтому читаем основной, а к запасному откатываемся, только если он пуст.
        // Зона 1024 не менялась вместе с правым задним стеклом. Для него
        // штатное приложение кузова использует отдельный алиас Poly.
        int[] areas = {16, 64, 256, 1024};
        for (int i = 0; i < areas.length; i++) {
            Integer v = getInt(ctx, WINDOW, areas[i]);
            // 255 — стекло в движении (положение ещё не определено), это не ошибка.
            if (v != null && v >= 0 && v <= 100) out[i] = v;
        }
        // Правое заднее: если канал молчит, пробуем штатный алиас кузова.
        if (out[3] < 0) {
            Double rearRight = Poly.numberAlias(ctx, "vc_alias_window_pos_right_back");
            if (rearRight != null && rearRight >= 0 && rearRight <= 100) {
                out[3] = (int) Math.round(rearRight);
            }
        }
        return out;
    }

    /** Максимальное открытие стёкол в процентах; null — если не читается. */
    public static Integer windowsPct(Context ctx) {
        int max = -1;
        for (int v : windowsEach(ctx)) if (v > max) max = v;
        return max >= 0 ? max : null;
    }


    /** Состояние замков. Живое свойство читается только когда машина бодрствует,
     *  иначе берём последнее известное (его ставит наша же команда). */
    public static Boolean locked(Context ctx) {
        Boolean b = getBool(ctx, DOOR_LOCK, 1);
        if (b != null) return b;
        Integer v = getInt(ctx, LOCK_STATE, 0);
        if (v != null && v == 1) return Boolean.TRUE;
        if (v != null && v == 2) return Boolean.FALSE;
        return null;
    }

    /** Есть ли электропривод крышки (как у стороннего приложения). */
    public static boolean hasElectricTailgate(Context ctx) {
        Integer a8 = getInt(ctx, 692121656, 8);
        Integer a5 = getInt(ctx, 692121656, 5);
        Integer a1 = getInt(ctx, 692121656, 1);
        return (a8 != null && a8 == 1)
                || (a5 != null && a5 >= 1 && a5 <= 5)
                || (a1 != null && a1 >= 1 && a1 <= 101);
    }

    /** Багажник: открытие — broadcast, закрытие — только при электроприводе. */
    public static String trunk(Context ctx, boolean open) {
        // У стороннего приложения багажник открывается без проверки селектора: проверка P
        // нужна фарам. У нас из-за неё команда отказывала, когда машина
        // выключена и положение селектора не читается.
        wakeMcu();
        final boolean electric = hasElectricTailgate(ctx);
        if (!open && !electric) return "багажник: электропривод не обнаружен";
        if (open) {
            // Открытие на закрытой машине поднимает штатную сигнализацию.
            // Сначала снимаем с охраны, как это делает штатное приложение,
            // и даём блоку кузова время проснуться.
            try {
                if (Sentinel.isEnabled()) {
                    Sentinel.set(false);
                    android.os.SystemClock.sleep(600);
                }
                if (Boolean.TRUE.equals(locked(ctx))) {
                    lock(ctx, false);
                    android.os.SystemClock.sleep(1500);
                }
            } catch (Throwable ignored) { }
        }
        if (Boolean.valueOf(open).equals(trunkOpen(ctx))) return open ? "багажник уже открыт" : "багажник уже закрыт";
        boolean accepted;
        if (electric) {
            int mode = open ? 2 : 1;
            accepted = VCar.setInt(ctx, 826278675, 0, mode);
            if (!accepted) accepted = setInt(ctx, 692121656, 0, mode);
        } else {
            accepted = widget(ctx, "vswidget.to.luggageunlock", 1);
            accepted |= VCar.setInt(ctx, 910164753, 536870912, 2);
            accepted |= setInt(ctx, 692121656, 6, 1);
        }
        if (!accepted) return "багажник: команда не принята";
        for (int attempt = 0; attempt < 12; attempt++) {
            if (Boolean.valueOf(open).equals(trunkOpen(ctx))) {
                return open ? "багажник: открытие подтверждено" : "багажник: закрытие подтверждено";
            }
            android.os.SystemClock.sleep(250);
        }
        return open ? "багажник: открытие не подтверждено датчиком" : "багажник: закрытие не подтверждено датчиком";
    }

    /** Открыт ли багажник: Protocol.TRUNK_VIRT (2 — закрыт, 0 — нет данных, иначе открыт). */
    public static Boolean trunkOpen(Context ctx) {
        Integer v = VCar.intValue(Protocol.TRUNK_VIRT, 0);
        if (v == null) return null;
        if (v == 0) return null;
        return v != 2;
    }

    /** «Найти»: мигаем аварийкой 4 раза (свойство 692073592, зона 4). */
    static Boolean headlights(Context ctx) {
        Integer actual = VCar.intValue(826278785, 0);
        Integer left = getInt(ctx, 289410576, 0);
        Integer right = getInt(ctx, 289410560, 0);
        if (Integer.valueOf(2).equals(actual) || Integer.valueOf(1).equals(left) || Integer.valueOf(1).equals(right)) return true;
        if (Integer.valueOf(1).equals(actual) || (Integer.valueOf(0).equals(left) && Integer.valueOf(0).equals(right))) return false;
        return null;
    }

    static boolean canControlHeadlights(Context ctx) {
        Integer gear = getInt(ctx, Protocol.IGNITION_PROP, 0);
        // 4 — селектор в P. Если положение не читается (машина выключена,
        // блок кузова спит), это не повод отказывать: стороннего приложения в таком
        // состоянии команды принимает.
        // 0 у вендора тоже означает «неизвестно»: на выключенной машине
        // селектор не читается, но команды должны отправляться.
        if (gear == null || gear == 0) return true;
        return Integer.valueOf(4).equals(gear);
    }

    static String setHeadlights(Context ctx, boolean on) {
        if (!canControlHeadlights(ctx)) return "фары: управление доступно в положении P";
        if (Boolean.valueOf(on).equals(headlights(ctx))) {
            return on ? "фары: ближний свет уже включён" : "фары: ближний свет уже выключен";
        }
        int mode = on ? 3 : 1;
        wakeMcu();
        boolean accepted = false;
        for (int attempt = 0; attempt < (on ? 2 : 1); attempt++) {
            if (!canControlHeadlights(ctx)) return "фары: команда прервана, селектор вышел из P";
            accepted |= requestLightMode(ctx, mode);
            for (int check = 0; check < 8; check++) {
                if (Boolean.valueOf(on).equals(headlights(ctx))) {
                    if (on) {
                        // При выключенном зажигании машина может погасить
                        // фары сама через секунду. Проверяем и говорим честно.
                        android.os.SystemClock.sleep(2500);
                        if (!Boolean.TRUE.equals(headlights(ctx))) {
                            return "фары: включились, но машина погасила "
                                    + "(при выключенном зажигании не держатся)";
                        }
                    }
                    return on ? "фары: включение подтверждено" : "фары: выключение подтверждено";
                }
                android.os.SystemClock.sleep(250);
            }
        }
        return accepted ? "фары: изменение не подтверждено датчиками" : "фары: команда не принята";
    }

    private static boolean requestLightMode(Context ctx, int mode) {
        // Как у стороннего приложения: при режимах 2 и 3 поднимаем Protocol.WAKE_E в 4.
        if (mode == 2 || mode == 3) setInt(ctx, Protocol.WAKE_E, 0, 1);
        boolean accepted = widget(ctx, "vswidget.to.alllightsetting", mode);
        accepted |= VCar.setInt(ctx, Protocol.LIGHT_VIRT, 0, mode);
        accepted |= setInt(ctx, Protocol.LIGHT_PROP, 11, mode);
        directHeadlamps(ctx, mode, false);
        // Как writeHazardFlash(false): после смены режима гасим аварийку.
        if (mode != 2 && mode != 3) {
            VCar.setInt(ctx, Protocol.HAZARD_VIRT, 0, 1);
            setInt(ctx, Protocol.LIGHT_PROP, 4, 1);
        }
        return accepted;
    }

    /**
     * Прямое управление лампами, реализация по поведению writeDirectHeadlamps стороннего приложения; прямых заимствований не найдено. См. PROVENANCE.md.
     * виртуальные Protocol.LAMP_IDS[0]..Protocol.LAMP_IDS[3] и свойство Protocol.LIGHT_PROP области 5..8.
     */
    private static void directHeadlamps(Context ctx, int mode, boolean quiet) {
        int val34 = mode == 3 ? 2 : 1;                       // лампы 5,6
        int val78 = (mode == 2 || mode == 3) ? 1 : 2;        // лампы 7,8
        int[][] lamps = {
                {Protocol.LAMP_IDS[0], 5, val34},
                {Protocol.LAMP_IDS[1], 6, val34},
                {Protocol.LAMP_IDS[2], 7, val78},
                {Protocol.LAMP_IDS[3], 8, val78},
        };
        for (int[] lamp : lamps) {
            VCar.setInt(ctx, lamp[0], 0, lamp[2]);
            setInt(ctx, Protocol.LIGHT_PROP, lamp[1], lamp[2]);
        }
    }

    /** Текущий режим света машины: 1 — выкл, 2 — габариты, 3 — ближний, 4 — авто.
     *  Читаем то же свойство, что и стороннего приложения (826278866). */
    static Integer lightModeState(Context ctx) {
        Integer mode = getInt(ctx, 826278866, 0);
        if (mode == null || mode < 1 || mode > 4) return null;
        return mode;
    }

    static String lightMode(Context ctx, int mode) {
        if (!canControlHeadlights(ctx)) return "фары: управление доступно в положении P";
        wakeMcu();
        boolean accepted = requestLightMode(ctx, mode);
        return accepted ? "режим фар: команда принята" : "режим фар: команда не принята";
    }

    static String domeLight(Context ctx, boolean on) {
        if (!canControlHeadlights(ctx)) return "свет салона: управление доступно в положении P";
        wakeMcu();
        int value = on ? 1 : 2;
        boolean accepted = setInt(ctx, 557855913, 0, value);
        accepted |= VCar.setInt(ctx, 826278869, 0, value);
        return accepted ? "свет салона: команда принята" : "свет салона: команда не принята";
    }

    /** Положение зеркал: true — сложены, false — разложены, null — не читается.
     *  Свойство то же, что и для команды (826278740): 1 — сложены, 2 — разложены. */
    static Boolean mirrorsFolded(Context ctx) {
        Integer v = getInt(ctx, 826278740, 0);
        if (v == null) return null;
        if (v == 1) return Boolean.TRUE;
        if (v == 2) return Boolean.FALSE;
        return null;
    }

    static String mirrors(Context ctx, boolean fold) {
        // стороннего приложения складывает зеркала без проверки селектора: иначе на
        // выключенной машине команда отказывает.
        wakeMcu();
        return requestMirrors(ctx, fold) ? "зеркала: команда принята" : "зеркала: команда не принята";
    }

    private static boolean requestMirrors(Context ctx, boolean fold) {
        int value = fold ? 1 : 2;
        boolean accepted = widget(ctx, "vswidget.to.foldmirror", value);
        accepted |= VCar.setInt(ctx, 826278740, 0, value);
        accepted |= setInt(ctx, 692073685, 7, value);
        return accepted;
    }

    static String controlSeat(Context ctx, int area, boolean heat, int level) {
        if (!canControlHeadlights(ctx)) return "сиденья: управление доступно в положении P";
        wakeMcu();
        if (heat) Air.setSeatHeatLevel(area, level);
        else Air.setSeatVentLevel(area, level);
        for (int attempt = 0; attempt < 4; attempt++) {
            Integer reported = Air.intFromReply(heat ? Air.seatHeatLevel(area) : Air.seatVentLevel(area));
            if (Integer.valueOf(level).equals(reported)) return "сиденье: уровень " + level + " подтверждён";
            android.os.SystemClock.sleep(250);
        }
        return "сиденье: уровень не подтверждён";
    }

    public static String find(Context ctx) {
        wakeMcu();
        boolean accepted = true;
        for (int i = 0; i < 4; i++) {
            accepted = hazard(ctx, 2) || accepted;
            try { Thread.sleep(700); } catch (Throwable ignored) { }
            accepted = hazard(ctx, 1) || accepted;
            try { Thread.sleep(500); } catch (Throwable ignored) { }
        }
        return accepted ? "поиск: команды на 4 мигания приняты" : "поиск: ошибка записи команды аварийки";
    }

    /** Аварийка: ровно как writeHazardFlash у стороннего приложения (2 — вкл, 1 — выкл). */
    private static boolean hazard(Context ctx, int value) {
        boolean ok = VCar.setInt(ctx, Protocol.HAZARD_VIRT, 0, value);
        ok |= setInt(ctx, Protocol.LIGHT_PROP, 4, value);
        return ok;
    }

    /** Подогрев сиденья: зона 1 — перед, 2 — зад, уровень 0..3. */
    public static String seat(Context ctx, int area, int level) {
        wakeMcu();
        int lv = Math.max(0, Math.min(3, level));
        boolean ok = setInt(ctx, 692073612, area == 2 ? 2 : 1, lv + 1);
        return "сиденье " + (area == 2 ? "зад" : "перед") + ": уровень " + lv + (ok ? "" : " (не принято)");
    }

    /**
     * Охрана (сентри) — точно как у стороннего приложения:
     * настройки persist.gard.mode и .entrance, broadcast 1/0,
     * виртуальное свойство 826278889/9 и свойство 692073549/9.
     */
    public static String sentry(Context ctx, boolean on) {
        wakeMcu();
        int v = on ? 1 : 0;
        boolean setMain = false, setEnt = false;
        try {
            setMain = android.provider.Settings.Global.putInt(
                    ctx.getContentResolver(), "persist.gard.mode", v);
            setEnt = android.provider.Settings.Global.putInt(
                    ctx.getContentResolver(), "persist.gard.mode.entrance", 1);
        } catch (Throwable t) {
            Booker.appendLog("[body] gard.mode ERR " + t);
        }
        boolean bc = widget(ctx, "vswidget.to.sentinelmode", v);
        boolean vc = setInt(ctx, 826278889, 9, v);
        boolean cp = setInt(ctx, 692073549, 9, v);
        Booker.appendLog("[body] охрана=" + v + " настр=" + setMain + "/" + setEnt
                + " broadcast=" + bc + " virt=" + vc + " prop=" + cp);
        Boolean reported = sentryVehicle(ctx);
        if (Boolean.valueOf(on).equals(reported)) {
            return on ? "охрана: включение подтверждено автомобилем" : "охрана: выключение подтверждено автомобилем";
        }
        return setMain || bc || vc || cp ? "охрана: запрос принят, автомобиль не подтвердил режим"
                : "охрана: команда не принята";
    }

    /** Лимит заряда: Protocol.CHARGE_SOC, проценты 50..100. */
    public static String chargeLimit(Context ctx, int pct) {
        int v = Math.max(50, Math.min(100, pct));
        boolean ok = setInt(ctx, Protocol.CHARGE_SOC, 0, v);
        return ok ? "лимит заряда: " + v + "%" : "лимит заряда: не удалось";
    }

    /** Охрана: сначала настройка persist.gard.mode, затем свойства (как у стороннего приложения). */
    public static Boolean sentryOn(Context ctx) {
        try {
            int g = android.provider.Settings.Global.getInt(ctx.getContentResolver(), "persist.gard.mode", -1);
            if (g >= 0) return g != 0;
        } catch (Throwable ignored) { }
        Integer v = getInt(ctx, 826278889, 9);
        if (v != null && v >= 0) return v != 0;
        Integer v2 = getInt(ctx, 692073549, 9);
        if (v2 != null) return v2 > 0;
        return null;
    }

    static Boolean sentryVehicle(Context ctx) {
        Integer value = getInt(ctx, 692073549, 9);
        return value == null || value < 0 || value > 1 ? null : value == 1;
    }

    static int sentryModeResult(Context ctx) {
        try {
            return android.provider.Settings.Global.getInt(ctx.getContentResolver(), "persist.gard.mode.result", -1);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** Положение крышки багажника для статуса. */
    public static Integer trunkPos(Context ctx) {
        return getInt(ctx, TRUNK, 0);
    }
}
