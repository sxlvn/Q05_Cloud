package ru.q05cloud.app;

import android.content.Context;

/**
 * Команды, восстановленные по наблюдаемому поведению стороннего приложения (VehicleController); прямых заимствований не найдено. См. PROVENANCE.md.
 * Все ID, areas и значения взяты из дизассемблера (PROVENANCE.md).
 */
final class BodyExact {

    // Замки
    private static final int DOOR_LOCK = Protocol.DOOR_LOCK;
    private static final int DOOR_VIRT = Protocol.DOOR_VIRT;
    private static final int LOCK_PROP2 = Protocol.LOCK_PROP2;
    private static final int LOCK_VIRT2 = Protocol.LOCK_VIRT2;
    private static final int MIRROR_VIRT = Protocol.MIRROR_VIRT;
    private static final int MIRROR_PROP = Protocol.MIRROR_PROP;
    private static final int CLIMATE_OFF_VIRT = Protocol.CLIMATE_OFF_VIRT;
    private static final int UNLOCK_CLIMATE_VIRT = Protocol.UNLOCK_CLIMATE_VIRT;
    private static final int[] DOOR_AREAS = {85, 1, 4, 16, 64};

    // Свет
    private static final int LIGHT_VIRT = Protocol.LIGHT_VIRT;
    private static final int LIGHT_PROP = Protocol.LIGHT_PROP;
    private static final int LIGHT_AUX = Protocol.LIGHT_AUX;
    private static final int[] LAMP_IDS = {0x31400506, 0x31400507, 0x31400508, 0x31400509};
    private static final int[] LAMP_AREAS = {5, 6, 7, 8};

    // Аварийка и «найти авто»
    private static final int HAZARD_VIRT = Protocol.HAZARD_VIRT;
    private static final int HAZARD_PROP_AREA = Protocol.HAZARD_PROP_AREA;
    private static final int HORN_A = Protocol.HORN_A;
    private static final int HORN_B = Protocol.HORN_B;
    private static final int LAMP_A = Protocol.LAMP_A;
    private static final int LAMP_B = Protocol.LAMP_B;

    // Люк и шторка
    private static final int SUNROOF_VIRT = Protocol.SUNROOF_VIRT;
    private static final int SUNROOF_PROP = Protocol.SUNROOF_PROP;
    private static final int SUNSHADE_VIRT = Protocol.SUNSHADE_VIRT;
    private static final int SUNSHADE_PROP = Protocol.SUNSHADE_PROP;

    // Плафон, сиденья
    private static final int DOME_VIRT = Protocol.DOME_VIRT;
    private static final int DOME_PROP = Protocol.DOME_PROP;
    private static final int SEAT_VIRT = Protocol.SEAT_VIRT;
    private static final int SEAT_PROP = Protocol.SEAT_PROP;

    // Багажник
    private static final int TRUNK_VIRT = Protocol.TRUNK_VIRT;
    private static final int TRUNK_PROP = Protocol.TRUNK_PROP;
    private static final int TRUNK_ALT_VIRT = Protocol.TRUNK_ALT_VIRT;

    // Окна
    private static final int WINDOW_PROP = Protocol.WINDOW_PROP;
    private static final int WINDOW_VIRT = Protocol.WINDOW_VIRT;
    private static final int[] WINDOW_AREAS = {16, 64, 256, 1024};
    private static final int WINDOW_ALL = Protocol.WINDOW_ALL;

    private static volatile int lightSeq;
    private static volatile int findSeq;
    private static volatile int windowSeq;

    private BodyExact() { }

    // ---------- Замки ----------

    static boolean sendDoorActuators(Context ctx, boolean close) {
        boolean ok = Body.widget(ctx, "vswidget.to.doorlock", close ? 2 : 1);
        ok |= VCar.setInt(ctx, DOOR_VIRT, 0, close ? 2 : 1);
        for (int area : DOOR_AREAS) {
            ok |= Body.setBool(ctx, DOOR_LOCK, area, close);
        }
        ok |= Body.setInt(ctx, LOCK_PROP2, 0, close ? 1 : 2);
        ok |= VCar.setInt(ctx, LOCK_VIRT2, 0, close ? 2 : 1);
        ok |= Body.widget(ctx, "vswidget.to.foldmirror", close ? 1 : 2);
        ok |= VCar.setInt(ctx, MIRROR_VIRT, 0, close ? 1 : 2);
        if (close) ok |= Body.setInt(ctx, MIRROR_PROP, 7, 1);
        return ok;
    }

    static String lockDoors(Context ctx) {
        Body.wakeVehicle(ctx);
        boolean ok = sendDoorActuators(ctx, true);
        VCar.setInt(ctx, CLIMATE_OFF_VIRT, 4, 0);
        return ok ? "замки: закрытие отправлено" : "замки: команда не принята";
    }

    static String unlockDoors(Context ctx) {
        Body.wakeVehicle(ctx);
        boolean ok = sendDoorActuators(ctx, false);
        return ok ? "замки: открытие отправлено" : "замки: команда не принята";
    }

    // ---------- Багажник ----------

    static boolean hasElectricTailgate(Context ctx) {
        Integer prop = Body.getInt(ctx, TRUNK_PROP, 8);
        if (prop != null && prop == 1) return true;
        prop = Body.getInt(ctx, TRUNK_PROP, 5);
        if (prop != null && prop >= 1 && prop <= 5) return true;
        prop = Body.getInt(ctx, TRUNK_PROP, 1);
        return prop != null && prop >= 1 && prop <= 101;
    }

    private static boolean trunkActuators(Context ctx, boolean open, boolean electric) {
        if (electric) {
            int value = open ? 2 : 1;
            boolean ok = VCar.setInt(ctx, TRUNK_VIRT, 0, value);
            if (!ok) ok = Body.setInt(ctx, TRUNK_PROP, 0, value);
            return ok;
        }
        if (!open) return false;
        boolean ok = Body.widget(ctx, "vswidget.to.luggageunlock", 1);
        ok |= VCar.setInt(ctx, TRUNK_ALT_VIRT, 0x20000000, 2);
        ok |= Body.setInt(ctx, TRUNK_PROP, 6, 1);
        return ok;
    }

    static String trunkState(Context ctx, boolean open) {
        boolean electric = hasElectricTailgate(ctx);
        if (!open && !electric) return "багажник: электропривода нет, закрыть нельзя";
        Body.wakeVehicle(ctx);
        trunkActuators(ctx, open, electric);
        // Подтверждение положения: до 8 секунд.
        for (int i = 0; i < 32; i++) {
            Boolean state = Body.trunkOpen(ctx);
            if (state != null && state == open) {
                return open ? "багажник: открытие подтверждено" : "багажник: закрытие подтверждено";
            }
            android.os.SystemClock.sleep(250);
        }
        return open ? "багажник: открытие не подтверждено датчиком"
                : "багажник: закрытие не подтверждено датчиком";
    }

    // ---------- Свет ----------

    static void directHeadlamps(Context ctx, int mode, boolean quiet) {
        int val56 = mode == 3 ? 2 : 1;
        int val78 = (mode == 2 || mode == 3) ? 1 : 2;
        int[] values = {val56, val56, val78, val78};
        for (int i = 0; i < LAMP_IDS.length; i++) {
            VCar.setInt(ctx, LAMP_IDS[i], 0, values[i]);
            Body.setInt(ctx, LIGHT_PROP, LAMP_AREAS[i], values[i]);
        }
    }

    private static boolean writeLightMode(Context ctx, int mode) {
        boolean ok = Body.widget(ctx, "vswidget.to.alllightsetting", mode);
        ok |= VCar.setInt(ctx, LIGHT_VIRT, 0, mode);
        ok |= Body.setInt(ctx, LIGHT_PROP, 11, mode);
        directHeadlamps(ctx, mode, false);
        return ok;
    }

    /** setHeadlightMode: 1 выкл, 2 габариты, 3 ближний, 4 авто. */
    static String headlightMode(final Context ctx, final int requested) {
        final int mode = Math.max(1, Math.min(4, requested));
        final int seq = ++lightSeq;
        Body.wakeVehicle(ctx);
        if (mode == 2 || mode == 3) {
            Body.setInt(ctx, LIGHT_AUX, 0, 1);
        }
        boolean ok = writeLightMode(ctx, mode);
        if (mode == 1 || mode == 4) {
            hazard(ctx, false);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try { Thread.sleep(950L); } catch (Throwable ignored) { }
                    if (lightSeq != seq) return;
                    VCar.setInt(ctx, LIGHT_VIRT, 0, mode);
                    Body.setInt(ctx, LIGHT_PROP, 11, mode);
                    // Не гасим лампы принудительно: для OFF/AUTO это давало
                    // короткое моргание после команды/на старте.
                    hazard(ctx, false);
                    Body.setInt(ctx, LIGHT_AUX, 0, 0);
                }
            }, "q05-light-off").start();
        } else {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    long[] ticks = {950L, 2000L, 3500L, 5500L, 8000L, 11000L, 15000L};
                    long last = 0L;
                    for (long tick : ticks) {
                        try { Thread.sleep(Math.max(0L, tick - last)); } catch (Throwable ignored) { }
                        last = tick;
                        if (lightSeq != seq) return;
                        VCar.setInt(ctx, LIGHT_VIRT, 0, mode);
                        Body.setInt(ctx, LIGHT_PROP, 11, mode);
                        directHeadlamps(ctx, mode, true);
                    }
                }
            }, "q05-light-keep").start();
        }
        return ok ? "свет: режим " + mode + " отправлен" : "свет: команда не принята";
    }

    static String lightNames(int mode) {
        switch (mode) {
            case 1: return "выключен";
            case 2: return "габариты";
            case 3: return "ближний";
            case 4: return "авто";
            default: return "режим " + mode;
        }
    }

    // ---------- Аварийка и «найти авто» ----------

    static boolean hazard(Context ctx, boolean on) {
        int value = on ? 2 : 1;
        boolean ok = VCar.setInt(ctx, HAZARD_VIRT, 0, value);
        ok |= Body.setInt(ctx, LIGHT_PROP, HAZARD_PROP_AREA, value);
        return ok;
    }

    private static void zeros(Context ctx) {
        Body.setInt(ctx, HORN_A, 0, 0);
        Body.setInt(ctx, HORN_B, 0, 0);
        Body.setInt(ctx, LAMP_A, 0, 0);
        Body.setInt(ctx, LAMP_B, 0, 0);
    }

    /** flashLights: моргание 20 итераций, при withHorn — гудки. */
    static String flashLights(Context ctx, boolean withHorn) {
        final int seq = ++findSeq;
        Body.wakeVehicle(ctx);
        zeros(ctx);
        hazard(ctx, false);
        Body.setInt(ctx, LIGHT_AUX, 0, 1);
        for (int i = 0; i < 20; i++) {
            if (findSeq != seq) break;
            hazard(ctx, true);
            boolean lampsOn = (i <= 3) || (i >= 8 && i <= 11) || (i >= 16);
            if (lampsOn) {
                directHeadlamps(ctx, 3, false);
                Body.setInt(ctx, LAMP_A, 0, 1);
                Body.setInt(ctx, LAMP_B, 0, 1);
            } else {
                directHeadlamps(ctx, 1, true);
                Body.setInt(ctx, LAMP_A, 0, 0);
                Body.setInt(ctx, LAMP_B, 0, 0);
            }
            if (withHorn && (i == 1 || i == 8)) {
                Body.setInt(ctx, HORN_A, 0, 1);
                Body.setInt(ctx, HORN_B, 0, 1);
            }
            if (withHorn && (i == 3 || i == 10)) {
                Body.setInt(ctx, HORN_A, 0, 0);
                Body.setInt(ctx, HORN_B, 0, 0);
            }
            if (i != 6) {
                android.os.SystemClock.sleep(150);
            }
        }
        zeros(ctx);
        hazard(ctx, false);
        Body.setInt(ctx, LIGHT_AUX, 0, 0);
        return withHorn ? "поиск: моргание и гудок отправлены"
                : "свет: моргание отправлено";
    }


    /** Только гудок, без фар и аварийки: те же два свойства, что у стороннего приложения. */
    static String hornOnly(Context ctx) {
        Body.wakeVehicle(ctx);
        Body.setInt(ctx, HORN_A, 0, 1);
        Body.setInt(ctx, HORN_B, 0, 1);
        android.os.SystemClock.sleep(400);
        Body.setInt(ctx, HORN_A, 0, 0);
        Body.setInt(ctx, HORN_B, 0, 0);
        return "гудок: один сигнал отправлен";
    }

    /** Только моргание аварийкой, без фар и гудка. */
    static String hazardFlashOnly(Context ctx) {
        Body.wakeVehicle(ctx);
        for (int i = 0; i < 4; i++) {
            hazard(ctx, true);
            android.os.SystemClock.sleep(420);
            hazard(ctx, false);
            android.os.SystemClock.sleep(320);
        }
        return "аварийка: 4 моргания отправлены";
    }

    // ---------- Люк и шторка ----------

    static String sunroof(Context ctx, int pct) {
        int v = Math.max(0, Math.min(100, pct));
        Body.wakeVehicle(ctx);
        boolean ok = VCar.setInt(ctx, SUNROOF_VIRT, 0, v);
        ok |= Body.setInt(ctx, SUNROOF_PROP, 0, v + 1);
        return ok ? "люк: " + v + "% отправлено" : "люк: команда не принята";
    }

    static String sunshade(Context ctx, int pct) {
        int v = Math.max(0, Math.min(100, pct));
        Body.wakeVehicle(ctx);
        boolean ok = VCar.setInt(ctx, SUNSHADE_VIRT, 0, v);
        ok |= Body.setInt(ctx, SUNSHADE_PROP, 0, v + 103);
        return ok ? "шторка: " + v + "% отправлено" : "шторка: команда не принята";
    }

    // ---------- Плафон, сиденья ----------

    static String dome(Context ctx, boolean on) {
        Body.wakeVehicle(ctx);
        int value = on ? 1 : 2;
        boolean ok = VCar.setInt(ctx, DOME_VIRT, 0, value);
        ok |= Body.setInt(ctx, DOME_PROP, 0, value);
        return ok ? "плафон: " + (on ? "включён" : "выключен") : "плафон: команда не принята";
    }

    static String seatHeat(Context ctx, boolean left, int level) {
        int lv = Math.max(0, Math.min(3, level));
        Body.wakeVehicle(ctx);
        boolean ok = VCar.setInt(ctx, SEAT_VIRT, left ? 1 : 4, lv);
        ok |= Body.setInt(ctx, SEAT_PROP, left ? 1 : 2, lv + 1);
        return ok ? "сиденье " + (left ? "водителя" : "пассажира") + ": уровень " + lv
                : "сиденье: команда не принята";
    }

    // ---------- Окна ----------

    private static boolean sendWindow(Context ctx, int area, int pct) {
        boolean ok = VCar.setInt(ctx, WINDOW_VIRT, area, pct);
        ok |= Body.setInt(ctx, WINDOW_PROP, area, pct);
        if (area == WINDOW_ALL) {
            for (int zone : WINDOW_AREAS) {
                ok |= VCar.setInt(ctx, WINDOW_VIRT, zone, pct);
                ok |= Body.setInt(ctx, WINDOW_PROP, zone, pct);
            }
        }
        if (pct == 0) {
            ok |= Body.setInt(ctx, 0x21403437, 0, 4);
            ok |= Body.setInt(ctx, 0x2140F398, 0, 2);
        } else if (pct < 80) {
            ok |= Body.setInt(ctx, 0x21403437, 0, 3);
        } else {
            ok |= Body.setInt(ctx, 0x2140F398, 0, 1);
        }
        return ok;
    }

    static String windows(Context ctx, int pct) {
        int v = Math.max(0, Math.min(100, pct));
        int seq = ++windowSeq;
        Body.wakeVehicle(ctx);
        boolean ok = sendWindow(ctx, WINDOW_ALL, v);
        for (int attempt = 0; attempt < 10; attempt++) {
            if (windowSeq != seq) break;
            int matching = 0;
            for (int zone : WINDOW_AREAS) {
                Integer read = Body.getInt(ctx, WINDOW_PROP, zone);
                if (read != null && Math.abs(read - v) <= (v == 0 ? 0 : 12)) matching++;
            }
            if (matching >= 3) return "окна: " + v + "% подтверждено";
            android.os.SystemClock.sleep(400);
            if (attempt == 1) sendWindow(ctx, WINDOW_ALL, v);
        }
        return "окна: " + v + "% отправлено (без подтверждения)";
    }

    static String windowSingle(Context ctx, int area, int pct) {
        int v = Math.max(0, Math.min(100, pct));
        Body.wakeVehicle(ctx);
        boolean ok = sendWindow(ctx, area, v);
        return ok ? "окно: " + v + "% отправлено" : "окно: команда не принята";
    }

    // ---------- Громкость ----------

    static String volume(Context ctx, int pct) {
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return "громкость: нет доступа к аудио";
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            int level = Math.max(0, Math.min(max, max * Math.max(0, Math.min(100, pct)) / 100));
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, level, 0);
            return "громкость: " + level + " из " + max;
        } catch (Throwable t) {
            return "громкость: ошибка " + t;
        }
    }

    // ---------- Экран ----------

    static String screen(Context ctx, boolean blank) {
        try {
            if (blank) {
                WtPower.setScreenSignal(3, 2);
                setProperty("sys.hu.screen", "0");
                writeFile("/sys/class/leds/lcd-backlight/brightness", "0\n");
                return "экран: выключен";
            }
            WtPower.setScreenSignal(6, 1);
            setProperty("sys.hu.screen", "1");
            writeFile("/sys/class/leds/lcd-backlight/brightness", "80\n");
            writeFile("/proc/fayctrl", "1 1\n");
            return "экран: включён";
        } catch (Throwable t) {
            return "экран: ошибка " + t;
        }
    }

    private static void setProperty(String key, String value) {
        try {
            Class<?> cls = Refl.forName("android.os.SystemProperties");
            java.lang.reflect.Method set = cls.getMethod("set", String.class, String.class);
            set.invoke(null, key, value);
        } catch (Throwable ignored) { }
    }

    private static void writeFile(String path, String data) {
        try {
            java.io.FileOutputStream out = new java.io.FileOutputStream(path);
            try {
                out.write(data.getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
        } catch (Throwable t) {
            try {
                Booker.sh("printf '" + data.replace("\n", "\\n") + "' > " + path + " 2>/dev/null");
            } catch (Throwable ignored) { }
        }
    }
}
