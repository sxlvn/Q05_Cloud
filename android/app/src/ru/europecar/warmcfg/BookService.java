package ru.q05cloud.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public class BookService extends Service {

    private static final String CH = "warmcfg";
    private static volatile boolean running;
    private PowerManager.WakeLock wakeLock;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel c = new NotificationChannel(CH, "Прогрев",
                        NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(c);
            }
            Notification n = new Notification.Builder(this, CH)
                    .setContentTitle("Автобронь")
                    .setContentText("Работаю…")
                    .setSmallIcon(android.R.drawable.ic_menu_recent_history)
                    .build();
            startForeground(1, n);
        }
    }

    @Override
    public int onStartCommand(final Intent intent, int flags, int startId) {
        if (running) return START_NOT_STICKY;
        running = true;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "warmcfg:book");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(10 * 60 * 1000L);
        }
        new Thread(new Runnable() {
            public void run() {
                try {
                boolean auto = intent != null && intent.getBooleanExtra("auto", false);
                boolean immediate = intent != null && intent.getBooleanExtra("immediate", false);
                boolean retry = intent != null && intent.getBooleanExtra("retry", false);

                if (immediate) {
                    // старт машины: ADB, режим NORMAL, климат, и сразу бронь
                    if (McuAdb.isEnabled()) {
                        // adb_enabled переживает перезагрузку — выставляем явно,
                        // иначе MCU-команда может быть не нужна/недостаточна
                        Booker.sh("settings put global adb_enabled 1");
                        Booker.appendLog(McuAdb.enable(getApplicationContext()));
                    } else {
                        Booker.sh("settings put global adb_enabled 0");
                        Booker.appendLog("ADB: автозапуск выключен — adb_enabled=0");
                    }
                    onBootActions();
                }

                // Бронь — после режима и климата (в этом порядке и раньше шли действия),
                // и на старте машины уже сразу, без пятиминутной паузы: тапы по
                // vehiclecenter больше не нужны, вызов идёт прямо в polymeric_service.
                Boolean climateBefore = Climate.isEnabled()
                        ? Climate.isOn(getApplicationContext()) : null;
                if (Booker.isAutoEnabled()) {
                    String res = Booker.bookDirect();
                    Booker.appendLog((immediate ? "[старт] " : auto ? "[авто] " : "[вручную] ") + res);
                    if (res.startsWith("бронь:")) {
                        BookReceiver.cancelPending(getApplicationContext());
                    } else if (!retry) {
                        // не получилось — один повтор через 5 минут, без каскада
                        BookReceiver.scheduleAfterBoot(getApplicationContext());
                        Booker.appendLog((immediate ? "[старт] " : "[авто] ")
                                + "бронь не встала — повтор через " + BookReceiver.DELAY_MIN + " мин");
                    }
                } else {
                    Booker.appendLog("автобронь выключена — бронь не ставлю");
                }
                // Караул (однократный режим охраны) — после режима, климата и брони.
                if (Sentinel.isEnabled()) {
                    String g = Sentinel.set(true);
                    Booker.appendLog((immediate ? "[старт] " : "[авто] ") + "караул: " + g);
                }
                // Климат мог сбиться, пока ставили бронь; сейчас это уже не тапы,
                // но проверка дешёвая и остаётся страховкой.
                if (!immediate && Boolean.TRUE.equals(climateBefore)) {
                    Boolean now = Climate.isOn(getApplicationContext());
                    if (Boolean.FALSE.equals(now)) {
                        Booker.appendLog("[авто] климат сбили: "
                                + Climate.start(getApplicationContext()));
                    } else {
                        Booker.appendLog("[авто] климат после брони: "
                                + (now == null ? "нет данных" : now));
                    }
                }

                } catch (Throwable t) {
                    Booker.appendLog("[старт] сервис ошибка: " + t);
                } finally {
                    if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
                    running = false;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        stopForeground(STOP_FOREGROUND_REMOVE);
                    }
                    stopSelf(startId);
                }
            }
        }).start();
        return START_NOT_STICKY;
    }

    /** Режим вождения (сначала!) и климат — через Car API. */
    private void onBootActions() {
        if (DriveMode.isEnabled()) {
            String d = DriveMode.apply(getApplicationContext());
            Booker.appendLog("[старт] режим: " + d);
            sleep(1500);
        }
        try {
            Booker.appendLog("[старт] фары: " + LightMode.applyStartup(getApplicationContext()));
        } catch (Throwable t) {
            Booker.appendLog("[старт] фары ERR " + t);
        }
        // Автостарт климата на старте приложения отключён: климат включается
        // только командой или расписанием, иначе он поднимается при каждом
        // перезапуске процесса (замечено 30.11.2026).
        // Что машина имела ДО нашего применения (исходное состояние).
        Booker.appendLog("[старт] сиденья до: водитель подогрев="
                + Air.intFromReply(Air.seatHeatLevel(SeatComfort.DRIVER))
                + " вентиляция=" + Air.intFromReply(Air.seatVentLevel(SeatComfort.DRIVER))
                + " | пассажир подогрев="
                + Air.intFromReply(Air.seatHeatLevel(SeatComfort.PASSENGER))
                + " вентиляция=" + Air.intFromReply(Air.seatVentLevel(SeatComfort.PASSENGER)));
        // Подогрев/вентиляция сидений с таймером — после климата.
        Booker.appendLog("[старт] сиденья: "
                + SeatComfort.applyAndSchedule(getApplicationContext()));
        // Что получилось ПОСЛЕ применения.
        Booker.appendLog("[старт] сиденья после: водитель подогрев="
                + Air.intFromReply(Air.seatHeatLevel(SeatComfort.DRIVER))
                + " вентиляция=" + Air.intFromReply(Air.seatVentLevel(SeatComfort.DRIVER))
                + " | пассажир подогрев="
                + Air.intFromReply(Air.seatHeatLevel(SeatComfort.PASSENGER))
                + " вентиляция=" + Air.intFromReply(Air.seatVentLevel(SeatComfort.PASSENGER)));

        // Низкоскоростной звук (AVAS) — гасим на каждом старте, если включён тумблер в приложении.
        if (AvasAuto.isEnabled()) {
            Booker.appendLog("[старт] AVAS: " + Avas.set(false));
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }
}
