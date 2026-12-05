package ru.q05cloud.app;

import android.content.Context;

import java.util.Locale;

/**
 * Климат через штатный Car API — без тапов и без участия экрана.
 *
 * Проверено на машине 19.11.2026:
 *   - запись 0x15400510 = 3 — это НЕ «включить», а нажатие кнопки питания:
 *     поверх включённого климата она его выключает;
 *   - запись температуры 0x15600503 — идемпотентная команда «включить климат
 *     и задать температуру»: выключенный включает, включённый не трогает;
 *   - чтение 0x15400510 всегда отдаёт -1 (заглушка). Состояние читается из
 *     0x15400514: 0 = выкл, 2/3 = вкл (проверено переключением кнопки).
 *
 * Отсюда правило: включаем ТОЛЬКО температурой, кнопку питания не жмём никогда,
 * кроме явного stop().
 */
public final class Climate {

    public static final String CONF = "/data/local/tmp/climate-conf";
    public static final String AC_CONF = "/data/local/tmp/ac-allowed";

    private static final int PROP_POWER_KEY = Protocol.POWER_KEY;  // area 15: запись = нажатие вкл/выкл
    private static final int PROP_STATE = Protocol.STATE;      // area 15: 0 = выкл, >0 = вкл
    private static final int PROP_TEMP = Protocol.TEMP;       // area 1, float: запись = вкл + температура
    private static final int PROP_SEAT = Protocol.HVAC_AIRFLOW_STATE;       // area 15, уровень 0..3

    private static final int AREA_AC = Protocol.HVAC_AREA;
    private static final int AREA_AC_ALT = 240;

    private Climate() { }

    public static boolean isEnabled() {
        return "1".equals(Booker.sh("cat " + CONF + " 2>/dev/null | grep '^enabled=' | cut -d= -f2").trim());
    }

    public static float temp() {
        try {
            return Float.parseFloat(Booker.sh("cat " + CONF + " 2>/dev/null | grep '^temp=' | cut -d= -f2").trim());
        } catch (Exception e) {
            return 24.0f;
        }
    }

    public static int seat() {
        try {
            return Integer.parseInt(Booker.sh("cat " + CONF + " 2>/dev/null | grep '^seat=' | cut -d= -f2").trim());
        } catch (Exception e) {
            return 0;
        }
    }

    public static void saveAsync(final boolean enabled, final float temp, final int seat) {
        Booker.bg(new Runnable() {
            public void run() { save(enabled, temp, seat); }
        });
    }

    // ---- Живая установка температуры -------------------------------------
    // Запись 0x15600503 включает климат, если он был выключен. Поэтому именно
    // эту запись делаем при каждом изменении температуры в интерфейсе, а не
    // только сохраняем значение в конфиг (иначе выключенная печка не стартует).
    private static final Object APPLY_LOCK = new Object();
    private static float applyTemp = Float.NaN;
    private static boolean applyRunning = false;

    /** Ставит температуру в машину; серия быстрых нажатий схлопывается в одну запись. */
    public static void applyTempAsync(final Context ctx, final float temp) {
        final Context app = ctx.getApplicationContext();
        synchronized (APPLY_LOCK) {
            applyTemp = temp;
            if (applyRunning) return;
            applyRunning = true;
        }
        new Thread(new Runnable() {
            public void run() {
                while (true) {
                    float v;
                    synchronized (APPLY_LOCK) {
                        v = applyTemp;
                        applyTemp = Float.NaN;
                        if (Float.isNaN(v)) {
                            applyRunning = false;
                            return;
                        }
                    }
                    // даём серии нажатий ±0,5 собраться в одно значение
                    sleep(150);
                    synchronized (APPLY_LOCK) {
                        if (!Float.isNaN(applyTemp)) continue;
                    }
                    CarProbe.writeFloat(app, PROP_TEMP, 1, v);
                }
            }
        }, "climate-temp").start();
    }

    public static void save(boolean enabled, float temp, int seat) {
        Booker.sh("printf 'enabled=" + (enabled ? 1 : 0) + "\\ntemp="
                + String.format(Locale.US, "%.1f", temp) + "\\nseat=" + seat + "\\n' > " + CONF
                + "; chmod 666 " + CONF);
    }

    /** Разрешён ли A/C. По умолчанию разрешён. */
    public static boolean acAllowed() {
        return !"0".equals(Booker.sh("cat " + AC_CONF + " 2>/dev/null").trim());
    }

    public static void saveAcAllowed(boolean on) {
        Booker.sh("echo " + (on ? 1 : 0) + " > " + AC_CONF + "; chmod 666 " + AC_CONF);
    }

    /** Последнее состояние климата из журнала лаунчера: "true" / "false" / null. */
    public static String lastPowerFromLog() {
        // -t 5000: последние строки, полный дамп буфера на этой машине идёт ~4 с
        String s = Booker.sh("logcat -d -b all -t 5000 2>/dev/null | grep -a 'isHvacPowerOn=' "
                + "| grep -o 'isHvacPowerOn=[a-z]*' | tail -1").trim();
        int i = s.indexOf('=');
        return i < 0 ? null : s.substring(i + 1);
    }

    /**
     * Состояние климата, которое читается: 0x15400514 (проверено 19.11.2026 —
     * 0 после выключения, 2/3 после включения, меняется ровно вместе с кнопкой питания).
     * null — если свойство недоступно.
     */
    public static Integer state(Context ctx) {
        Integer v = CarProbe.readInt(ctx, PROP_STATE, AREA_AC);
        if (v == null) v = CarProbe.readInt(ctx, PROP_STATE, AREA_AC_ALT);
        if (v != null && v < 0) v = null;   // -1 = «нет данных»
        return v;
    }

    /** true/false; null — состояние неизвестно (нет ни свойства, ни строки в журнале). */
    public static Boolean isOn(Context ctx) {
        Integer v = state(ctx);
        if (v != null) return v > 0;
        String s = lastPowerFromLog();
        if ("true".equals(s)) return Boolean.TRUE;
        if ("false".equals(s)) return Boolean.FALSE;
        return null;
    }

    /**
     * Включает климат: пишет только температуру. Это безопасно при любом
     * исходном состоянии — включённый климат остаётся включённым.
     */
    /** Свойства «комфорта» — как applyComfortAndTboxWake у стороннего приложения. */
    private static void applyComfort(Context ctx, float t) {
        CarProbe.writeInt(ctx, Protocol.UNLOCK_CLIMATE_VIRT, 0, 1);
        CarProbe.writeInt(ctx, Protocol.COMF_A, 0, 1);
        CarProbe.writeInt(ctx, Protocol.CLIMATE_OFF_VIRT, 4, 30);
        CarProbe.writeInt(ctx, Protocol.COMF_B, 0, 1);
        CarProbe.writeInt(ctx, Protocol.COMF_C, 0, 1);
        CarProbe.writeInt(ctx, Protocol.COMF_D, 0, tboxTempStep(t));
        CarProbe.writeInt(ctx, Protocol.COMF_E, 0, 1);
        CarProbe.writeInt(ctx, Protocol.COMF_F, 0, 1);
        CarProbe.writeInt(ctx, Protocol.COMF_G, 0, 1);
        CarProbe.writeInt(ctx, 0x2140416A, 0, 1);
        CarProbe.writeInt(ctx, Protocol.COMF_H, 0, 1);
    }

    /** Как encodeTboxTempStep у стороннего приложения: 1..31 с шагом 0.5 °C от 17.5. */
    private static int tboxTempStep(float c) {
        float v = Math.max(17.5f, Math.min(32.5f, c));
        int step = Math.round((v - 17.5f) * 2f) + 1;
        return Math.max(1, Math.min(31, step));
    }

    /** Выключение комфорта — обратные значения, как у стороннего приложения. */
    private static void applyComfortOff(Context ctx) {
        CarProbe.writeInt(ctx, Protocol.UNLOCK_CLIMATE_VIRT, 0, 1);
        CarProbe.writeInt(ctx, Protocol.COMF_A, 0, 1);
        CarProbe.writeInt(ctx, Protocol.CLIMATE_OFF_VIRT, 4, 0);
        CarProbe.writeInt(ctx, Protocol.COMF_OFF, 4, 0);
        CarProbe.writeInt(ctx, Protocol.COMF_B, 0, 0);
        CarProbe.writeInt(ctx, Protocol.COMF_C, 0, 2);
        CarProbe.writeInt(ctx, Protocol.COMF_E, 0, 0);
        CarProbe.writeInt(ctx, Protocol.COMF_F, 0, 0);
        CarProbe.writeInt(ctx, Protocol.COMF_G, 0, 0);
        CarProbe.writeInt(ctx, Protocol.COMF_H, 0, 0);
        CarProbe.writeInt(ctx, 0x2140416A, 0, 0);
    }


    private static final int DEFROST_VIRT = Protocol.DEFROST_VIRT;
    private static final int DEFROST_PROP = Protocol.DEFROST_PROP;

    /** setClimateDefrost: area 1 — лобовое стекло (как у стороннего приложения). */
    public static String defrost(final android.content.Context ctx, final boolean on) {
        final int val = on ? 2 : 1;
        if (on && Boolean.TRUE.equals(isOn(ctx))) {
            String r = start(ctx);
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!Integer.valueOf(2).equals(VCar.intValue(DEFROST_VIRT, 1))) {
                        VCar.setInt(ctx, DEFROST_VIRT, 1, 2);
                    }
                }
            }, 700L);
            return "обдув лобового: " + r;
        }
        Body.wakeVehicle(ctx);
        Integer cur = VCar.intValue(DEFROST_VIRT, 1);
        if (on && cur != null && cur == 2) return "обдув лобового: уже включён";
        VCar.setInt(ctx, DEFROST_VIRT, 1, val);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (on && Integer.valueOf(2).equals(VCar.intValue(DEFROST_VIRT, 1))) {
                    CarProbe.writeInt(ctx, DEFROST_PROP, 1, 3);
                }
            }
        }, 650L);
        return on ? "обдув лобового: включён" : "обдув лобового: выключен";
    }

    /** setClimateMirrorHeat: area 2 — заднее стекло и зеркала (как у стороннего приложения). */
    public static String mirrorHeat(final android.content.Context ctx, final boolean on) {
        Body.wakeVehicle(ctx);
        Integer cur = VCar.intValue(DEFROST_VIRT, 2);
        if (on && cur != null && cur == 2) return "обогрев зеркал: уже включён";
        VCar.setInt(ctx, DEFROST_VIRT, 2, on ? 2 : 1);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (on && Integer.valueOf(2).equals(VCar.intValue(DEFROST_VIRT, 2))) {
                    CarProbe.writeInt(ctx, DEFROST_PROP, 1, 3);
                }
            }
        }, 650L);
        return on ? "обогрев зеркал и заднего стекла: включён"
                : "обогрев зеркал и заднего стекла: выключен";
    }


    /**
     * Проверка запуска HVAC по таймингам стороннего приложения 4.0.0: через 1200, 1400 и 6000 мс.
     * Если HVAC не поднялся — полное пробуждение T-Box и повторный старт.
     */
    static void verifyOnAsync(final android.content.Context ctx) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                long[] delays = {1200L, 1400L, 6000L};
                for (int i = 0; i < delays.length; i++) {
                    try { Thread.sleep(delays[i]); } catch (Throwable ignored) { }
                    if (Boolean.TRUE.equals(isOn(ctx))) {
                        Booker.appendLog("[climate] HV" + "AC подтверждён на шаге " + (i + 1));
                        return;
                    }
                    Booker.appendLog("[climate] HVAC не запустился на шаге " + (i + 1)
                            + " -> полное пробуждение и повтор");
                    try { Body.wakeVehicle(ctx); } catch (Throwable ignored) { }
                    String r = start(ctx);
                    Booker.appendLog("[climate] повтор: " + r);
                }
                Booker.appendLog("[climate] HVAC так и не запустился после проверки");
            }
        }, "q05-climate-on-check").start();
    }

    /** Выключение: через 2500 мс проверить и при необходимости погасить принудительно. */
    static void verifyOffAsync(final android.content.Context ctx, final String stopResult) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try { Thread.sleep(2500L); } catch (Throwable ignored) { }
                if (Boolean.TRUE.equals(isOn(ctx))) {
                    Booker.appendLog("[climate] через 2.5 с HVAC ещё включён -> гашу принудительно");
                    try { Body.wakeVehicle(ctx); } catch (Throwable ignored) { }
                    Booker.appendLog("[climate] повторное выключение: " + stop(ctx));
                } else {
                    Booker.appendLog("[climate] выключение подтверждено");
                }
            }
        }, "q05-climate-off-check").start();
    }

    /** Питание отопителя: сначала виртуальное свойство (без «переключателя»). */
    private static void applyPower(Context ctx) {
        CarProbe.writeInt(ctx, Protocol.HVAC_POWER, 1, 2);
        CarProbe.writeInt(ctx, Protocol.HVAC_AUTO, 1, 2);   // AUTO
        CarProbe.writeInt(ctx, Protocol.HVAC_FAN, 1, 5);   // вентилятор
    }

    /** Температура: виртуальное свойство и Car API. */
    private static void applyTemp(Context ctx, float t) {
        CarProbe.writeFloat(ctx, Protocol.HVAC_TEMP, 1, t);
        CarProbe.writeFloat(ctx, PROP_TEMP, 1, t);
    }

    /**
     * Включает климат полной последовательностью, как стороннего приложения:
     * comfort → питание/AUTO/вентилятор → температура, с повторами
     * 800, 1600, 2600, 3800, 4800, 6200, 8500, 11000 мс и проверкой состояния.
     */
    public static String start(Context ctx) {
        float t = temp();
        Integer before = state(ctx);
        StringBuilder sb = new StringBuilder("климат: было " + (before != null ? before : "?"));
        int[] steps = {0, 800, 1600, 2600, 3800, 4800, 6200, 8500, 11000};
        Integer after = before;
        int used = -1;
        for (int i = 0; i < steps.length; i++) {
            if (i > 0) sleep(steps[i] - steps[i - 1]);
            applyComfort(ctx, t);
            applyPower(ctx);
            applyTemp(ctx, t);
            after = state(ctx);
            if (after != null && after != 0) { used = steps[i]; break; }
        }
        if (after == null || after == 0) {
            // последняя попытка: «кнопка» питания Car API
            CarProbe.writeInt(ctx, PROP_POWER_KEY, AREA_AC, 3);
            sleep(2500);
            applyComfort(ctx, t);
            applyTemp(ctx, t);
            after = state(ctx);
            sb.append("; через кнопку питания");
        }
        sb.append("; стал ").append(after != null ? after : "нет данных");
        if (after != null && after != 0) {
            sb.append(used >= 0 ? (" (запуск на " + used + " мс)") : " (запуск)");
        } else {
            sb.append(" (НЕ запустился)");
        }
        return sb.toString();
    }

    /**
     * Выключает климат. Внимание: 0x15400510 — переключатель, поэтому выключение
     * возможно только «вслепую» и возвращает состояние. В обычной работе не используется.
     */
    public static String stop(Context ctx) {
        Integer before = state(ctx);
        int[] steps = {0, 800, 1800, 2500};
        Integer after = before;
        for (int i = 0; i < steps.length; i++) {
            if (i > 0) sleep(steps[i] - steps[i - 1]);
            CarProbe.writeInt(ctx, Protocol.HVAC_POWER, 1, 1);          // питание выключить
            if (i == 0) CarProbe.writeInt(ctx, PROP_POWER_KEY, AREA_AC, 3);
            applyComfortOff(ctx);
            after = state(ctx);
            if (after != null && after == 0) break;
        }
        // последняя попытка: виртуальное питание = 1 ещё раз
        if (after == null || after != 0) {
            CarProbe.writeInt(ctx, Protocol.HVAC_POWER, 1, 1);
            sleep(1200);
            after = state(ctx);
        }
        return "климат: было " + (before != null ? before : "?")
                + "; стал " + (after != null ? after : "нет данных")
                + (after != null && after == 0 ? " (выключен)" : " (НЕ выключился)");
    }

    /** Ждёт состояние «включён» (не 0) до ms; возвращает последнее прочитанное. */
    private static Integer waitOn(Context ctx, long ms) {
        long t0 = System.currentTimeMillis();
        Integer last = state(ctx);
        while (System.currentTimeMillis() - t0 < ms) {
            if (last != null && last != 0) return last;
            sleep(500);
            last = state(ctx);
        }
        return last;
    }

    private static String nz(String s) {
        return s == null ? "?" : s;
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }
}
