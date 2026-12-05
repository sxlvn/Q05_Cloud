package ru.q05cloud.app;

import android.content.Context;
import android.os.SystemClock;
import org.json.JSONObject;

/**
 * Постоянный канал «проснись».
 *
 * Задача — проверить гипотезу: если приложение держит открытое соединение с
 * облаком, то входящее сообщение по нему может разбудить голову, как это
 * делает MQTT у стороннего приложения. Каждое событие пишем локально в /data/local/tmp/wake.log,
 * чтобы потом сопоставить с dmesg (suspend entry/exit) после опыта.
 *
 * Во время замера облако машину не опрашивает: все отметки собираются на
 * сервере и в этом файле, читаются уже после эксперимента.
 */
final class WakeChannel {

    private static final String LOG = "/data/local/tmp/wake.log";
    private static final long PING_MS = 30000L;

    private static volatile boolean running;
    private static Ws ws;
    private static Thread thread;
    /** Раз в 4 минуты переподключаемся принудительно: полумёртвый сокет
     *  (сеть сменилась, DO выгрузился) иначе висит «живым» часами. */
    private static final long RECONNECT_EVERY_MS = 4 * 60 * 1000L;
    private static final long BOOT = System.currentTimeMillis();

    private WakeChannel() { }

    static synchronized void start(Context context) {
        // Поток мог умереть: тогда флаг running остался true, и повторный
        // запуск молча ничего не делал. Теперь проверяем живой поток.
        if (running && thread != null && thread.isAlive()) return;
        String host = Cloud.base().replace("https://", "").replace("/", "");
        if (host.isEmpty()) return;
        running = true;
        final Context ctx = context.getApplicationContext();
        thread = new Thread(new Runnable() {
            public void run() {
                loop(ctx, host);
            }
        }, "q05-wake");
        thread.start();
    }

    /** Остановить канал (при остановке сервиса). */
    static synchronized void stop() {
        running = false;
        Ws sock = ws;
        ws = null;
        thread = null;
        if (sock != null) {
            try {
                sock.close();
            } catch (Throwable ignored) { }
        }
    }

    /** Закрыть текущий сокет, чтобы цикл переподключился (сменилась сеть). */
    static void nudge() {
        Ws sock = ws;
        if (sock == null) return;
        try {
            sock.close();
        } catch (Throwable ignored) { }
    }

    private static void loop(Context ctx, String host) {
        while (running) {
            try {
                Ws sock = new Ws();
                sock.setHandler(new Ws.Handler() {
                    public void onMessage(String text) {
                        onServerMessage(ctx, text);
                    }
                });
                String key = Cloud.cameraKey();
                if (key != null && key.matches("[A-Za-z0-9_-]{32,128}")
                        && sock.connect(host, "/api/wake/ws", "Bearer " + key)) {
                    ws = sock;
                    log("connect");
                    long lastPing = 0;
                    final long openedAt = SystemClock.elapsedRealtime();
                    while (sock.isOpen() && running) {
                        long now = SystemClock.elapsedRealtime();
                        if (now - openedAt > RECONNECT_EVERY_MS) {
                            log("reconnect by timer");
                            break;
                        }
                        if (now - lastPing > PING_MS) {
                            JSONObject ping = new JSONObject();
                            ping.put("ev", "ping");
                            ping.put("at", System.currentTimeMillis());
                            ping.put("boot", BOOT);
                            sock.sendText(ping.toString());
                            lastPing = now;
                        }
                        Thread.sleep(1000L);
                    }
                    log("disconnect");
                    try {
                        sock.close();
                    } catch (Throwable ignored) { }
                } else {
                    log("connect_failed");
                }
                ws = null;
            } catch (Throwable t) {
                log("loop_err " + t.getClass().getSimpleName());
            }
            try { Thread.sleep(15000L); } catch (Throwable ignored) { }
        }
    }

    private static void onServerMessage(Context ctx, String text) {
        try {
            JSONObject o = new JSONObject(text);
            if ("camera-stream".equals(o.optString("t"))) {
                if ("stream".equals(o.optString("transport"))) CameraStream.check(ctx);
                else CameraClient.ensure(ctx);
                return;
            }
            if ("state-refresh".equals(o.optString("t"))) {
                String state = Remote.statusJson(ctx);
                if (state != null) {
                    JSONObject report = new JSONObject(state);
                    String refreshId = o.optString("refreshId", "");
                    if (!refreshId.isEmpty()) report.put("refreshId", refreshId);
                    Cloud.report(report.toString());
                }
                return;
            }
            String label = o.optString("label", "");
            long sentAt = o.optLong("at", 0L);
            long now = System.currentTimeMillis();
            log("recv label=" + label + " sent=" + sentAt + " delay_ms=" + (sentAt > 0 ? now - sentAt : -1));
            JSONObject ack = new JSONObject();
            ack.put("ev", "ack");
            ack.put("label", label);
            ack.put("at", now);
            ack.put("boot", BOOT);
            ack.put("uptime", SystemClock.elapsedRealtime());
            Ws sock = ws;
            if (sock != null) sock.sendText(ack.toString());
        } catch (Throwable t) {
            log("recv_err " + t.getClass().getSimpleName());
        }
    }

    private static void log(String line) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US)
                    .format(new java.util.Date()));
            sb.append("  ").append(line);
            Booker.sh("echo '" + sb.toString().replace("'", "") + "' >> " + LOG + " 2>/dev/null");
        } catch (Throwable ignored) { }
    }
}
