package ru.q05cloud.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Предпочтительный режим фар, применяемый при старте автомобиля. */
final class LightMode {
    private static final String PREF = "q05cam";
    private static final String KEY_MODE = "lightMode";
    private static final String KEY_FOG = "lightFog";

    private LightMode() { }

    static int preferenceIndex(Context c) {
        if (!hasPreference(c)) return -1;
        return clamp(c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(KEY_MODE, 0), 0, 3);
    }

    static boolean hasPreference(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).contains(KEY_MODE);
    }

    static void saveMode(Context c, int index) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putInt(KEY_MODE, clamp(index, 0, 3)).apply();
    }

    static boolean fog(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_FOG, false);
    }

    static void saveFog(Context c, boolean on) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_FOG, on).apply();
    }

    /** UI index: 0 OFF, 1 AUTO, 2 LOW, 3 POSITION. Car: 1 off, 4 auto, 3 low, 2 position. */
    static int carMode(int index) {
        switch (clamp(index, 0, 3)) {
            case 1: return 4;
            case 2: return 3;
            case 3: return 2;
            default: return 1;
        }
    }

    static String actual(Context c) {
        try {
            Integer mode = Body.lightModeState(c);
            if (mode == null) return "нет данных";
            switch (mode) {
                case 1: return "выключены";
                case 2: return "габариты";
                case 3: return "ближний свет";
                case 4: return "авто";
                default: return "режим " + mode;
            }
        } catch (Throwable t) {
            return "нет данных";
        }
    }

    static boolean canControl(Context c) {
        try { return Body.canControlHeadlights(c); } catch (Throwable t) { return false; }
    }

    /** Вызывается на старте машины, после режима движения. */
    static String applyStartup(Context c) {
        if (!hasPreference(c)) return "режим фар не задан — автоуправление не применяю";
        int index = preferenceIndex(c);
        int desired = carMode(index);
        try {
            Integer now = Body.lightModeState(c);
            if (now != null && now == desired) {
                return "режим уже совпадает — команда не отправлялась";
            }
            String r = BodyExact.headlightMode(c, desired);
            return r + " | сейчас: " + actual(c);
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }
}