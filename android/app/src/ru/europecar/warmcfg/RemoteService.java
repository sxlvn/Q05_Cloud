package ru.q05cloud.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.PendingIntent;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Демон внешнего канала — по образцу стороннего приложения Авто (их RemoteDaemonService,
 * разобран 24.11.2026):
 *
 *  - foreground-сервис;
 *  - ПОСТОЯННЫЙ PARTIAL_WAKE_LOCK: система не уходит в глубокий сон, пока
 *    сервис жив (именно это, а не будильники, держит машину на связи);
 *  - WifiLock;
 *  - штатный белый список выживания persist.ipo.shutdown.process.wl (Standby);
 *  - RTC-сторож раз в wake-минут: если адреса на соте нет — поднимаем канал
 *    через вендорский API T-Box (TboxHal), иначе просто опрашиваем облако.
 */
public class RemoteService extends Service {

    private static volatile boolean keepAliveOn = false;

    private static final String CH = "warmcfg";
    private static final int NOTIF_ID = 3;

    private static volatile boolean alive;
    private volatile boolean running = true;
    private volatile boolean once;
    private Thread worker;
    private final Object workerLock = new Object();
    private volatile boolean loopActive;
    private volatile boolean restartLoop;
    private volatile long lastPollAt;
    private Thread watchdog;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    public static boolean isAlive() {
        return alive;
    }

    public static void start(Context ctx) {
        start(ctx, false);
    }

    /** Разовый подъём: один опрос и сон (для RTC-сторожа). */
    public static void startOnce(Context ctx) {
        start(ctx, true);
    }

    private static void start(Context ctx, boolean once) {
        try {
            Intent i = new Intent(ctx, RemoteService.class);
            i.putExtra("once", once);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            Booker.appendLog("[remote] не смог запустить сервис: " + t);
        }
    }

    public static void stop(Context ctx) {
        try {
            ctx.stopService(new Intent(ctx, RemoteService.class));
        } catch (Throwable ignored) { }
    }

    public static void scheduleNext(Context ctx) {
        WakeReceiver.schedule(ctx);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        try { Gps.ensurePassive(this); } catch (Throwable ignored) { }
        super.onCreate();
        try { Booker.init(this); } catch (Throwable ignored) { }
        try { Net.setCert(Cloud.certHash(this)); } catch (Throwable ignored) { }
        try { VoicePack.start(this); } catch (Throwable ignored) { }
        try { CameraHttpServer.start(this); } catch (Throwable ignored) { }
        alive = true;
        startAsForeground();
        acquireLocks();
        // Как у демона стороннего приложения: сетевой сторож (мгновенное переподключение
        // канала при смене сети) и точный RTC-импульс пробуждения.
        try { NetWatch.start(this); } catch (Throwable ignored) { }
        try { Pulse.schedule(this); } catch (Throwable ignored) { }
        if (!once) {
            try {
                Booker.appendLog("[remote] выживание: " + Standby.apply(this));
            } catch (Throwable t) {
                Booker.appendLog("[remote] выживание ERR " + t);
            }
            // Вендорский «essential task»: сообщаем менеджеру питания, что идёт
            // важная задача (метод стороннего приложения Авто).
            try {
                Booker.appendLog("[remote] " + WtPower.setEssentialTask(1)
                        + " | " + WtPower.state());
            } catch (Throwable t) {
                Booker.appendLog("[remote] essential ERR " + t);
            }
        }
    }

    /** Единственная точка запуска remote-loop. */
    private void startWorkerSafe() {
        synchronized (workerLock) {
            startWorkerSafeLocked();
        }
    }

    /** caller holds workerLock */
    private void startWorkerSafeLocked() {
        if (loopActive) {
            restartLoop = true;
            return;
        }
        if (worker != null && worker.isAlive()) return;
        worker = new Thread(new Runnable() {
            @Override public void run() { loop(); }
        }, "remote");
        worker.start();
    }

    /** Сторож: если поток опроса умер или встал надолго — поднимаем заново. */
    private void startWatchdog() {
        if (watchdog != null && watchdog.isAlive()) return;
        watchdog = new Thread(new Runnable() {
            @Override
            public void run() {
                while (running) {
                    try {
                        Thread.sleep(60000L);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (!running) return;
                    try {
                        long now = SystemClock.elapsedRealtime();
                        boolean dead = worker == null || !worker.isAlive();
                        boolean stuck = lastPollAt > 0 && now - lastPollAt > 180000L;
                        if (dead || stuck) {
                            Booker.appendLog("[watchdog] опрос " + (dead ? "умер" : "встал")
                                    + " — перезапускаю");
                            final Thread old = worker;
                            if (old != null) old.interrupt();
                            startWorkerSafe();
                            lastPollAt = now;
                        }
                    } catch (Throwable ignored) { }
                }
            }
        }, "q05-watchdog");
        watchdog.start();
    }

    private void startAsForeground() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel c = new NotificationChannel(CH, "Прогрев",
                        NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(c);
            }
            Notification n = new Notification.Builder(this, CH)
                    .setContentTitle("Автобронь")
                    .setContentText("Канал управления")
                    .setSmallIcon(android.R.drawable.ic_menu_compass)
                    .setOngoing(true)
                    .build();
            startForeground(NOTIF_ID, n);
        } catch (Throwable t) {
            Booker.appendLog("[remote] foreground ERR " + t);
        }
    }

    /** Постоянные блокировки — как у стороннего приложения: CPU не спит, Wi-Fi не отключается. */
    private void acquireLocks() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "warmcfg:daemon");
                    wakeLock.setReferenceCounted(false);
                    Booker.appendLog("[remote] wakelock: создан");
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire();
                Booker.appendLog("[remote] wakelock: держу постоянно");
            }
        } catch (Throwable t) {
            Booker.appendLog("[remote] wakelock ERR " + t);
        }
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext()
                        .getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "warmcfg:wifi");
                    wifiLock.setReferenceCounted(false);
                    wifiLock.acquire();
                }
            }
        } catch (Throwable ignored) { }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getBooleanExtra("once", false)) once = true;
        acquireLocks();
        startWorkerSafe();
        startWatchdog();
        return START_STICKY;
    }

    /**
     * Как у стороннего приложения: после выхода из IPO связь может подниматься не сразу.
     * Проверяем адрес через 1,5 и 8 секунд и лечим сеть, если его нет.
     */
    /**
     * Раньше мы жили в общем процессе ru.q05cloud.app вместе с стороннего приложения и мешали
     * друг другу. Теперь процесс свой — его нужно добавить в список процессов,
     * которые система не гасит при переходе в IPO.
     */
    private String ensureIpoWhitelist() {
        try {
            String prop = "persist.ipo.shutdown.process.wl";
            String cur = Booker.sh("getprop " + prop).trim();
            String name = getApplicationContext().getPackageName();
            if (cur != null && cur.contains("com.wt.q05core")) return "ipo-список: уже есть";
            String next = (cur == null || cur.isEmpty() || "null".equals(cur))
                    ? "com.wt.q05core" : cur + ",com.wt.q05core";
            Booker.sh("setprop " + prop + " '" + next + "'");
            Booker.appendLog("[ipo] список дополнен: " + next);
            return "ipo-список: дополнен";
        } catch (Throwable t) {
            return "ipo-список: ошибка " + t.getClass().getSimpleName();
        }
    }

    private void ipoRecovery() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    Thread.sleep(1500L);
                    if (!Tbox.hasIp()) {
                        Booker.appendLog("[ipo] нет адреса через 1,5 с — " + Net.ensureRoute());
                    }
                    Thread.sleep(6500L);
                    if (!Tbox.hasIp()) {
                        Booker.appendLog("[ipo] нет адреса через 8 с — " + Net.ensureRoute());
                    }
                } catch (Throwable ignored) { }
            }
        }, "q05-ipo").start();
    }

    private void loop() {
        synchronized (workerLock) {
            if (loopActive) {
                restartLoop = true;
                Booker.appendLog("[remote] duplicate loop suppressed");
                return;
            }
            loopActive = true;
        }
        Booker.appendLog("[remote] loop start thread=" + Thread.currentThread().getId());
        try {
            loopInner();
        } finally {
            Booker.appendLog("[remote] loop stop thread=" + Thread.currentThread().getId());
            synchronized (workerLock) {
                loopActive = false;
                worker = null;
                if (restartLoop && running) {
                    restartLoop = false;
                    startWorkerSafeLocked();
                }
            }
        }
    }

    private void loopInner() {
        Booker.appendLog("[remote] " + Remote.info());
        Booker.appendLog("[remote] " + Net.ensureRoute());
        ipoRecovery();
        WakeChannel.start(this);
        KeepAwake.resumeIfEnabled(this);
        scheduleNext(this);
        Pulse.scheduleBackup(this);

        if (once) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            PowerManager.WakeLock pulse = null;
            if (pm != null) {
                pulse = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "warmcfg:remote-once");
                pulse.setReferenceCounted(false);
                pulse.acquire(180_000L);
            }
            boolean stayForCamera = false;
            try {
                sleep(3000);
                if (Remote.enabled()) {
                    if (!Tbox.hasIp()) {
                        // Не перезапускаем data call: это рвёт связь и нам, и стороннего приложения.
                        Booker.appendLog("[remote] сота без адреса — только маршрут: "
                                + Net.ensureRoute() + " | " + TboxHal.refreshRouting());
                        Tbox.waitIp(15000);
                    }
                    int attempts = 3;
                    for (int i = 1; i <= attempts && running; i++) {
                        String r = Cloud.enabled()
                                ? Remote.pollOnceCloud(this, 45) : Remote.pollOnce(this);
                        if (!r.startsWith("опрос:") && !r.startsWith("новых")) {
                            Booker.appendLog("[remote] сторож: " + r);
                            break;
                        }
                        Booker.appendLog("[remote] сторож " + i + "/" + attempts + ": " + r
                                + " | " + Net.netState());
                        if (i < attempts) sleep(6000);
                    }
                    // Телефон мог открыть камеру, пока машина спала: если
                    // аренда ещё жива — остаёмся бодрствовать и отдаём поток.
                    stayForCamera = cameraWanted();
                }
            } catch (Throwable t) {
                Booker.appendLog("[remote] сторож ERR " + t);
            } finally {
                if (stayForCamera) {
                    // Не засыпаем: продолжаем работать непрерывно, пока телефон
                    // смотрит камеру.
                    Booker.appendLog("[stream] аренда камеры — остаюсь на связи");
                    once = false;
                    if (pulse != null && pulse.isHeld()) pulse.release();
                    scheduleNext(this);
                    startWorkerSafe();
                } else {
                    scheduleNext(this);
                    if (pulse != null && pulse.isHeld()) pulse.release();
                    alive = false;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        stopForeground(STOP_FOREGROUND_REMOVE);
                    }
                    stopSelf();
                }
            }
            return;
        }

        int n = 0;
        while (running) {
            long pause;
            try {
                acquireLocks();   // страховка: система могла снять блокировку
                if (!Remote.enabled()) {
                    pause = 30000L;
                } else {
                    String r = Cloud.enabled()
                            ? Remote.pollOnceCloud(this, Remote.pollSec()) : Remote.pollOnce(this);
                    if (!r.startsWith("новых команд")) {
                        Booker.appendLog("[remote] " + r);
                    } else if (n % 20 == 0) {
                        Booker.appendLog("[remote] на связи, опросов " + n);
                    }
                    // Проверяем расписание климата при каждом цикле.
                    try { Timers.check(this); Timers.checkAutoOff(this); } catch (Throwable ignored) { }
                    // Пока климат работает — держим CAN и питание, чтобы машина не уснула
                    try {
                        boolean hvacOn = Boolean.TRUE.equals(Climate.isOn(this)) || Body.canHoldNow();
                        if (hvacOn != keepAliveOn) {
                            keepAliveOn = hvacOn;
                            WtPower.setEssentialTask(hvacOn ? 1 : 0);
                            Body.canKeepAlive(this, hvacOn);
                            Booker.appendLog("[keepalive] " + (hvacOn ? "удерживаю CAN" : "отпустил CAN"));
                        }
                    } catch (Throwable ignored) { }
                    // Отложенное обновление ставим, когда зажигание включено:
                    // при выключенном голова не успевает скачать APK.
                    try {
                        if (Updater.pending(this) && Boolean.TRUE.equals(Body.ignitionOn(this))) {
                            Booker.appendLog("[update] зажигание включено — ставлю отложенное");
                            Booker.appendLog("[cloud] update -> " + Updater.apply(this));
                        }
                    } catch (Throwable ignored) { }
                    // Держим климат столько, сколько задано командой/расписанием:
                    // машина сама гасит HVAC примерно через 10 минут, поэтому
                    // периодически перезапускаем, пока удержание активно.
                    try {
                        if (Remote.climateHoldActive() && n % 24 == 0) {
                            Boolean climateNow2 = Climate.isOn(this);
                            if (Boolean.FALSE.equals(climateNow2)) {
                                Booker.appendLog("[climate] машина выключила климат — продлеваю");
                                try { Body.wakeVehicle(this); } catch (Throwable ignored) { }
                                Booker.appendLog("[climate] " + Climate.start(this));
                            }
                        }
                    } catch (Throwable ignored) { }
                    // Локальный MJPEG-сервер (только Wi-Fi) и постоянный
                    // snapshot-poll (4G) уже запущены в onCreate.
                    CameraHttpServer.start(this);
                    // Аренда просмотра живёт в camera relay. Проверяем её
                    // периодически, а не только по одному wake-событию:
                    // иначе потерянный wake или просмотр дольше 180 с
                    // оставляют тикеты без исполнителя.
                    try {
                        if (Cam.allowed(this) && n % 2 == 0) {
                            String mode = cameraLeaseMode();
                            boolean snapshots = "snapshot".equals(mode);
                            CameraClient.setActive(snapshots);
                            if (snapshots) CameraClient.ensure(this);
                            if ("stream".equals(mode)) CameraStream.check(this);
                        }
                    } catch (Throwable ignored) { }
                    // Пока машина бодрствует — раз в минуту сами сообщаем состояние,
                    // чтобы в приложении были свежие данные, а не только ответы.
                    // На стоянке отчёты реже (раз в минуту), опрос команд остаётся
                    // частым: система должна оставаться бодрой, но трафик не жжём.
                    try {
                        Remote.reportStateIfDue(this, 60000L);
                    } catch (Throwable ignored) { }
                    n++;
                    lastPollAt = SystemClock.elapsedRealtime();
                    Traffic.log();
                    pause = Remote.pollSec() * 1000L;
                }
            } catch (Throwable t) {
                Booker.appendLog("[remote] ERR " + t);
                pause = 60000L;
            }
            try {
                Thread.sleep(pause);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Активна ли аренда камеры: тогда разовый подъём должен остаться на связи. */
    private boolean cameraWanted() {
        return cameraLeaseMode() != null;
    }

    private String cameraLeaseMode() {
        try {
            String key = Cloud.cameraKey();
            if (key == null || !key.matches("[A-Za-z0-9_-]{32,128}")) return null;
            String base = Cloud.base();
            if (base == null || !base.startsWith("https://")) return null;
            String lease = Net.cameraRequest("GET", base + "/api/camera/device/stream", key, null);
            if (lease == null) return null;
            org.json.JSONObject info = new org.json.JSONObject(lease);
            return info.optBoolean("active", false) ? info.optString("transport", "snapshot") : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    @Override
    public void onDestroy() {
        running = false;
        alive = false;
        if (worker != null) worker.interrupt();
        if (watchdog != null) watchdog.interrupt();
        WakeChannel.stop();
        try {
            WtPower.setEssentialTask(0);
        } catch (Throwable ignored) { }
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Throwable ignored) { }
        CameraHttpServer.stop();
        super.onDestroy();
    }
}
