package ru.q05cloud.app;

import android.content.Context;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/** Handles camera tickets without delaying telemetry or the car command loop. */
final class CameraClient {
    private static final AtomicBoolean busy = new AtomicBoolean();
    private static final AtomicBoolean polling = new AtomicBoolean();
    private static volatile boolean active;

    private CameraClient() { }

    /**
     * Оконный опрос snapshot-тикетов: запускается по camera-stream/wake и
     * работает ограниченное время, а не постоянно. Постоянный poll на ГУ
     * приводил к OOM и лишнему трафику.
     */
    static void ensure(final Context context) {
        active = true;
        final Context ctx = context.getApplicationContext();
        if (!polling.compareAndSet(false, true)) return;
        final long until = System.currentTimeMillis() + 180_000L;
        new Thread(new Runnable() {
            @Override public void run() {
                Booker.appendLog("[камеры] snapshot-poll окно 180 с");
                try {
                    while (active && Cam.allowed(ctx) && System.currentTimeMillis() < until) {
                        try { poll(ctx); } catch (Throwable ignored) { }
                        try { Thread.sleep(1000L); } catch (InterruptedException e) { return; }
                    }
                } finally {
                    polling.set(false);
                    Booker.appendLog("[камеры] snapshot-poll окно закрыто");
                }
            }
        }, "q05-camera-poll").start();
    }

    /** Lease-driven stop: viewer closed or no active camera lease. */
    static void setActive(boolean value) {
        active = value;
    }

    static void check(Context context) {
        if (!busy.compareAndSet(false, true)) return;
        Context ctx = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    poll(ctx);
                } catch (Exception ignored) {
                    // The relay expires the ticket if the network or recorder is unavailable.
                } finally {
                    busy.set(false);
                }
            }
        }, "q05-camera").start();
    }

    private static void poll(Context ctx) throws Exception {
        String key = Cam.cameraKey(ctx);
        if (key == null || !key.matches("[A-Za-z0-9_-]{32,128}")) {
            trace(ctx, "нет ключа");
            return;
        }
        String base = Cloud.base();
        if (!base.startsWith("https://")) { trace(ctx, "адрес не https"); return; }
        String response;
        try {
            response = Net.cameraRequest("POST", base + "/api/camera/device/poll", key, null);
        } catch (Throwable e) {
            trace(ctx, "опрос ERR " + e.getClass().getSimpleName() + " " + e.getMessage());
            return;
        }
        if (response == null || response.trim().isEmpty()) return;
        JSONObject ticket = new JSONObject(response);
        String id = ticket.optString("id");
        int attempt = ticket.optInt("attempt", 0);
        long expiresAt = ticket.optLong("expiresAt");
        if (!id.matches("[a-f0-9-]{36}") || expiresAt <= System.currentTimeMillis()) {
            trace(ctx, "билет просрочен");
            return;
        }
        DvrFrames.View view = DvrFrames.View.valueOf(ticket.getString("view").toUpperCase(Locale.ROOT));
        byte[] jpeg = CameraFrames.capture(ctx, view, Boolean.FALSE.equals(Body.ignitionOn(ctx)));
        if (jpeg == null || expiresAt <= System.currentTimeMillis()) {
            trace(ctx, "кадр не снят");
            return;
        }
        jpeg = CameraFrames.fitCloud(jpeg);
        Booker.appendLog("[камеры] кадр " + jpeg.length + " байт " + view);
        boolean sent = false;
        for (int i = 1; i <= 2 && !sent; i++) {
            try {
                Net.cameraRequest("PUT", base + "/api/camera/device/frame?id=" + id
                        + "&attempt=" + attempt, key, jpeg);
                sent = true;
                Booker.appendLog("[камеры] отправлено " + view + " " + jpeg.length + " байт");
            } catch (Throwable e) {
                if (i == 1) sleep(350L);
                else trace(ctx, "отправка ERR " + e.getClass().getSimpleName() + " " + e.getMessage());
            }
        }
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }

    private static long lastTrace;

    /** Логи не чаще раза в минуту, чтобы не забивать журнал. */
    private static void trace(Context ctx, String text) {
        long now = System.currentTimeMillis();
        if (now - lastTrace < 60000L) return;
        lastTrace = now;
        Booker.appendLog("[камеры] " + text);
    }
}
