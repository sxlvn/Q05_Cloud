package ru.q05cloud.app;

import android.content.Context;

/**
 * Одно Car-соединение на процесс. Контекст всегда Application, поэтому
 * Activity/Service не удерживаются и ServiceConnection не накапливаются.
 */
final class CarLink {
    private static Object car;
    private static long retryAfter;

    private CarLink() { }

    static synchronized Object manager(Context ctx, String name) throws Exception {
        long now = System.currentTimeMillis();
        if (now < retryAfter) throw new IllegalStateException("CarLink reconnect cooldown");
        Class<?> carCls = Refl.forName("android.car.Car");
        Object c = car;
        if (c != null) {
            boolean connected = false;
            try { connected = Boolean.TRUE.equals(carCls.getMethod("isConnected").invoke(c)); }
            catch (Throwable ignored) { }
            if (!connected) {
                disconnectLocked(c);
                car = null;
                c = null;
            }
        }
        if (c == null) {
            Context app = ctx == null ? null : ctx.getApplicationContext();
            if (app == null) app = ctx;
            if (app == null) throw new IllegalStateException("no context");
            try {
                c = carCls.getMethod("createCar", Context.class).invoke(null, app);
                if (c == null) throw new IllegalStateException("Car.createCar returned null");
                car = c;
            } catch (Throwable t) {
                car = null;
                retryAfter = now + 1500L;
                throw t;
            }
        }
        try {
            Object manager = carCls.getMethod("getCarManager", String.class).invoke(c, name);
            retryAfter = 0L;
            return manager;
        } catch (Throwable t) {
            disconnectLocked(c);
            car = null;
            retryAfter = now + 1500L;
            throw t;
        }
    }

    static synchronized void reset() {
        disconnectLocked(car);
        car = null;
        retryAfter = 0L;
    }

    private static void disconnectLocked(Object c) {
        if (c == null) return;
        try { c.getClass().getMethod("disconnect").invoke(c); } catch (Throwable ignored) { }
    }
}