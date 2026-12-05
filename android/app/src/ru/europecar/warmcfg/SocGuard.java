package ru.q05cloud.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Защита тяговой батареи. Повторяет поведение демона стороннего приложения: при низком
 * заряде он пропускает прогрев по расписанию и отпускает удержание CAN,
 * чтобы не высаживать батарею.
 *
 * Порог задаётся в remote-conf ключом socguard (проценты, 0 — выключить,
 * по умолчанию 15). Последний известный заряд хранится сутки: пока машина
 * спит, прочитать его напрямую нельзя.
 */
final class SocGuard {

    private static final String PREFS = "q05";
    private static final String KEY_SOC = "socLast";
    private static final String KEY_AT = "socAt";
    private static final long MAX_AGE_MS = 24 * 60 * 60 * 1000L;

    private SocGuard() { }

    /** Прочитать заряд из машины и запомнить. Возвращает -1, если не удалось. */
    static int refresh(Context ctx) {
        int soc = -1;
        try {
            soc = VCar.soc();
        } catch (Throwable ignored) { }
        if (soc > 0 && soc <= 100) save(ctx, soc);
        return soc;
    }

    static void save(Context ctx, int soc) {
        if (soc <= 0 || soc > 100) return;
        try {
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            p.edit().putInt(KEY_SOC, soc).putLong(KEY_AT, System.currentTimeMillis()).apply();
        } catch (Throwable ignored) { }
    }

    /** Последний известный заряд; -1, если данных нет или они старше суток. */
    static int known(Context ctx) {
        try {
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            int soc = p.getInt(KEY_SOC, -1);
            long at = p.getLong(KEY_AT, 0L);
            if (soc <= 0 || soc > 100) return -1;
            if (System.currentTimeMillis() - at > MAX_AGE_MS) return -1;
            return soc;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Пора щадить батарею: заряд известен и не выше порога. */
    static boolean blocked(Context ctx) {
        int guard = Cloud.socGuard();
        if (guard <= 0) return false;
        int soc = known(ctx);
        return soc > 0 && soc <= guard;
    }
}
