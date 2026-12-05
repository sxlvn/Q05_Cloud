package ru.q05cloud.app;

import android.content.Context;

/**
 * Открытая дверь на ходу — предупреждение только в салон.
 * DOOR_POS: area 1/4/16/64 = передняя левая / передняя правая / задняя левая /
 * задняя правая; 1 = закрыто (проверено на машине), иное — открыто/приоткрыто.
 */
public final class DriveWatch {

    private static final int DOOR_POS = 0x16400B00;
    private static final int SPEED = 0x11600207;      // PERF_VEHICLE_SPEED, км/ч
    private static final int SPEED_DISPLAY = 0x11600208; // PERF_VEHICLE_SPEED_DISPLAY
    private static final int[] AREAS = {1, 4, 16, 64};
    private static final String[] CLIPS = {"door_fl.wav", "door_fr.wav", "door_rl.wav", "door_rr.wav"};
    // 0,5 км/ч: ловим самое начало движения, в том числе 1 км/ч на парковке.
    private static final float SPEED_ON = 0.5f;
    /** Колёса: порядок как в массивах машины — ПЛ, ПП, ЗЛ, ЗП. */
    private static final String[] TIRE_CLIPS = {
            "tire_fl.wav", "tire_fr.wav", "tire_rl.wav", "tire_rr.wav"};
    private static final String[] TIRE_NAMES = {
            "переднее левое", "переднее правое", "заднее левое", "заднее правое"};
    /** Свой порог: 75 единиц ≈ 1 бар, 150 = 2.0 бар. */
    private static final int TIRE_MIN_RAW = 150;

    private static int prevMask;
    private static boolean prevMoving;
    private static long lastAt;
    private static boolean trunkWarned;
    private static Integer trunkLastRaw;
    private static boolean trunkPrevMoving;
    private static long trunkLastMoveAt;
    private static int tireWarned;
    private static long tireLastMoveAt;
    private static String tireLastFlags;
    private static Float cycleSpeed;
    private static long cycleAt;

    private DriveWatch() { }

    /** Скорость: основной канал, при нуле — дисплейный. */
    private static Float readSpeed(Context ctx) {
        Float raw = ChargeWatch.floatProp(ctx, SPEED, 0);
        Float display = ChargeWatch.floatProp(ctx, SPEED_DISPLAY, 0);
        Float sp = raw;
        if (sp == null || (display != null && Math.abs(display) > Math.abs(sp))) sp = display;
        return sp == null ? null : Float.valueOf(Math.abs(sp));
    }

    /** Один опрос скорости на цикл: двери, багажник и шины берут готовое значение. */
    public static synchronized void newCycle(Context ctx) {
        cycleSpeed = readSpeed(ctx);
        cycleAt = System.currentTimeMillis();
    }

    private static Float speed(Context ctx) {
        long now = System.currentTimeMillis();
        if (cycleAt != 0 && now - cycleAt < 1500L) return cycleSpeed;
        return readSpeed(ctx);
    }

    /** Возвращает клипы для всех открытых дверей или null. */
    public static synchronized String[] poll(Context ctx) {
        Float sp = speed(ctx);
        if (sp == null) return null;
        float speed = sp.floatValue();
        boolean moving = speed > SPEED_ON;

        int openMask = 0;
        for (int i = 0; i < AREAS.length; i++) {
            Integer v = ChargeWatch.intProp(ctx, DOOR_POS, AREAS[i]);
            if (v != null && v != 1) {       // 1 = закрыто
                openMask |= 1 << i;
            }
        }

        long now = System.currentTimeMillis();
        if (!moving) {
            prevMask = 0;                    // после остановки предупредим снова
            lastAt = 0;
        }
        int newMask = moving && !prevMoving ? openMask : (openMask & ~prevMask);

        String[] clips = null;
        if (moving && newMask != 0 && now - lastAt > 15000L) {
            int count = Integer.bitCount(newMask);
            clips = new String[count];
            int k = 0;
            StringBuilder areas = new StringBuilder();
            for (int i = 0; i < AREAS.length; i++) {
                if ((newMask & (1 << i)) == 0) continue;
                clips[k++] = CLIPS[i];
                if (areas.length() > 0) areas.append(',');
                areas.append(AREAS[i]);
            }
            lastAt = now;
            prevMask |= newMask;
            Booker.appendLog("[двери] открыты на ходу: areas=" + areas + " speed=" + speed);
        }
        prevMask &= openMask;                // закрытые двери забываем
        prevMoving = moving;
        return clips;
    }

    /** Багажник открыт на ходу → «trunk.wav». */
    public static synchronized String pollTrunk(Context ctx) {
        Float sp = speed(ctx);
        if (sp == null) return null;
        boolean moving = sp.floatValue() > SPEED_ON;
        Integer v = VCar.intValue(VCar.TRUNK, 0);
        if (v == null) return null;
        boolean open = v.intValue() != 2 && v.intValue() != 0;   // 2 = закрыт, 0 = нет данных
        long now = System.currentTimeMillis();

        // Диагностика по изменению состояния — чтобы понимать, что видит машина.
        if (trunkLastRaw == null || trunkLastRaw.intValue() != v.intValue()
                || trunkPrevMoving != moving) {
            Booker.appendLog("[диаг] багажник raw=" + v + " speed=" + sp
                    + " moving=" + moving + " warned=" + trunkWarned);
            trunkLastRaw = v;
            trunkPrevMoving = moving;
        }

        if (!open) trunkWarned = false;                  // закрыли — можно предупредить снова
        long now2 = System.currentTimeMillis();
        if (!moving) {
            if (trunkLastMoveAt == 0) trunkLastMoveAt = now2;
            else if (now2 - trunkLastMoveAt > 120000L) trunkWarned = false;  // новая поездка
        } else {
            trunkLastMoveAt = 0;
        }

        String clip = null;
        if (moving && open && !trunkWarned) {
            trunkWarned = true;
            clip = "trunk.wav";
            Booker.appendLog("[багажник] открыт на ходу: raw=" + v + " speed=" + sp);
        }
        return clip;
    }

    /**
     * Низкое давление. Два источника: штатные флаги машины (area 1) и свой порог
     * по значениям (area 0, шкала ≈75 единиц на бар; 150 = 2.0 бар).
     * Возвращает клипы по колёсам: ПЛ, ПП, ЗЛ, ЗП.
     */
    public static synchronized String[] pollTires(Context ctx) {
        Float sp = speed(ctx);
        if (sp == null) return null;
        boolean moving = sp.floatValue() > SPEED_ON;

        Object fo = VCar.get(VCar.TYRE, 1);
        Object[] flags = fo instanceof Object[] ? (Object[]) fo : null;
        Object po = VCar.get(VCar.TYRE, 0);
        Object[] press = po instanceof Object[] ? (Object[]) po : null;
        if (flags == null && press == null) return null;

        int mask = 0;
        for (int i = 0; i < 4; i++) {
            boolean bad = false;
            if (flags != null && i < flags.length && flags[i] instanceof Number
                    && ((Number) flags[i]).intValue() != 0) {
                bad = true;
            }
            if (press != null && i < press.length && press[i] instanceof Number
                    && ((Number) press[i]).intValue() < TIRE_MIN_RAW) {
                bad = true;
            }
            if (bad) mask |= 1 << i;
        }

        String diag = "флаги=" + java.util.Arrays.deepToString(flags)
                + " давление=" + java.util.Arrays.deepToString(press)
                + " маска=" + mask + " moving=" + moving;
        if (!diag.equals(tireLastFlags)) {
            Booker.appendLog("[диаг] шины " + diag);
            tireLastFlags = diag;
        }

        tireWarned &= mask;                       // колесо в норме — забыли
        long now = System.currentTimeMillis();
        if (!moving) {
            if (tireLastMoveAt == 0) tireLastMoveAt = now;
            else if (now - tireLastMoveAt > 120000L) tireWarned = 0;   // новая поездка
            return null;
        }
        tireLastMoveAt = 0;

        int fresh = mask & ~tireWarned;
        if (fresh == 0) return null;
        tireWarned |= fresh;

        int count = Integer.bitCount(fresh);
        String[] clips = new String[count];
        StringBuilder who = new StringBuilder();
        int k = 0;
        for (int i = 0; i < 4; i++) {
            if ((fresh & (1 << i)) == 0) continue;
            clips[k++] = TIRE_CLIPS[i];
            if (who.length() > 0) who.append(", ");
            who.append(TIRE_NAMES[i]);
        }
        Booker.appendLog("[шины] низкое давление: " + who + " (маска " + mask
                + ", давление " + java.util.Arrays.deepToString(press) + ")");
        return clips;
    }

    /** Текст фразы для сетевого запасного пути. */
    public static String textFor(String clip) {
        if ("door_fl.wav".equals(clip)) return "Открыта передняя левая дверь.";
        if ("door_fr.wav".equals(clip)) return "Открыта передняя правая дверь.";
        if ("door_rl.wav".equals(clip)) return "Открыта задняя левая дверь.";
        if ("door_rr.wav".equals(clip)) return "Открыта задняя правая дверь.";
        if ("trunk.wav".equals(clip)) return "Багажник открыт.";
        if ("tire_fl.wav".equals(clip)) return "Низкое давление: переднее левое колесо.";
        if ("tire_fr.wav".equals(clip)) return "Низкое давление: переднее правое колесо.";
        if ("tire_rl.wav".equals(clip)) return "Низкое давление: заднее левое колесо.";
        if ("tire_rr.wav".equals(clip)) return "Низкое давление: заднее правое колесо.";
        return null;
    }

    public static String status(Context ctx) {
        StringBuilder sb = new StringBuilder();
        for (int a : AREAS) {
            sb.append(a).append('=').append(ChargeWatch.intProp(ctx, DOOR_POS, a)).append(' ');
        }
        return "speed=" + ChargeWatch.floatProp(ctx, SPEED, 0) + " doors=" + sb;
    }
}
