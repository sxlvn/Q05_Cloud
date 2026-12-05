package ru.q05cloud.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * Слушает события зарядки и говорит их вслух (русской озвучкой Speech).
 * Работает всё время, пока приложение включено: нужен, чтобы объявить
 * «пистолет вставлен / зарядка началась / прервана / завершена» даже когда
 * машина стоит на зарядке и экран погашен.
 */
public class VoiceService extends Service {

    private static final String CH = "warmcfg";
    private static final int NOTIF_ID = 2;

    private volatile boolean running = true;
    private static volatile boolean alive;
    private Thread worker;
    private Thread player;

    /** Жив ли сервис в этом процессе (сторож смотрит сюда). */
    public static boolean isAlive() {
        return alive;
    }

    /** Поднять сервис, только если он не работает. */
    public static void ensureRunning(Context ctx) {
        if (!alive) start(ctx);
    }
    private final BlockingQueue<Job> queue = new ArrayBlockingQueue<>(8);

    private static final class Job {
        final boolean clip;
        final String[] values;
        Job(boolean clip, String... values) { this.clip = clip; this.values = values; }
    }

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, VoiceService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            Booker.appendLog("озвучка: не смог запустить сервис " + t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        alive = true;
        RemoteService.start(this);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel c = new NotificationChannel(CH, "Автобронь",
                        NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(c);
            }
            Notification n = new Notification.Builder(this, CH)
                    .setContentTitle("Автобронь")
                    .setContentText("Слушаю события зарядки")
                    .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
                    .build();
            startForeground(NOTIF_ID, n);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (worker == null) {
            worker = new Thread(new Runnable() {
                public void run() {
                    loop();
                }
            }, "voice-events");
            worker.start();
        }
        if (player == null) {
            player = new Thread(new Runnable() {
                public void run() {
                    playLoop();
                }
            }, "voice-player");
            player.start();
        }
        return START_STICKY;
    }

    private void loop() {
        while (running) {
            try {
                if (VoiceConf.eventsOn()) {
                    String ev = ChargeWatch.poll(this);
                    if (ev != null) enqueue(new Job(false, ev));
                }
                boolean anyWarn = VoiceConf.doorsOn() || VoiceConf.trunkOn() || VoiceConf.tiresOn();
                if (anyWarn) DriveWatch.newCycle(this);
                if (VoiceConf.doorsOn()) {
                    String[] clips = DriveWatch.poll(this);
                    if (clips != null && clips.length > 0) enqueue(new Job(true, clips));
                }
                if (VoiceConf.trunkOn()) {
                    String clip = DriveWatch.pollTrunk(this);
                    if (clip != null) enqueue(new Job(true, new String[]{clip}));
                }
                if (VoiceConf.tiresOn()) {
                    String[] clips = DriveWatch.pollTires(this);
                    if (clips != null && clips.length > 0) enqueue(new Job(true, clips));
                }
            } catch (Throwable t) {
                Booker.appendLog("[озвучка] ошибка опроса: " + t);
            }
            try { Thread.sleep(2000L); } catch (InterruptedException ignored) { }
        }
    }

    private void enqueue(Job job) {
        if (!queue.offer(job)) {
            Booker.appendLog("[озвучка] очередь переполнена, пропуск: "
                    + (job.values.length > 0 ? job.values[0] : "?"));
        }
    }

    private void playLoop() {
        while (running) {
            try {
                Job job = queue.take();
                if (job.clip) speakClips(job.values, Speech.BUS_CABIN);
                else speak(job.values[0]);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                Booker.appendLog("[озвучка] ошибка воспроизведения: " + t);
            }
        }
    }

    private void speak(String ev) {
        if (!VoiceConf.eventOn(ev)) return;
        // Расписание проверяется непосредственно перед воспроизведением.
        // Предупреждения о дверях/багажнике/шинах идут другим путём и не ограничиваются.
        if (!VoiceConf.chargeScheduleAllowsNow()) {
            Booker.appendLog("[озвучка] зарядка вне расписания, пропуск: " + ev);
            return;
        }
        int soc = VCar.soc();
        int edte = VCar.chargeMinutes();   // минуты до лимита зарядки
        int limit = Reserve.chargingLimit();
        String text = ChargeWatch.text(ev, soc, edte, limit);
        if (text == null) return;

        // Сначала локальные клипы (без сети и без задержки), сеть — только запасной путь.
        boolean outside = VoiceConf.outside();
        String bus = VoiceConf.bus();
        float vol = VoiceConf.volumeF(outside);
        String[] clips = Clips.forEvent(this, ev, soc, edte, limit);
        String r = Clips.play(this, clips, bus, vol);
        if (r.startsWith("нет файла") || r.startsWith("ERR") || r.startsWith("нет клипов")
                || r.startsWith("разный формат")) {
            String net = Speech.sayBus(this, text, bus, vol);
            r = "сеть [" + r + "]: " + net;
        }
        Booker.appendLog("[озвучка] " + ev + ": " + r);
    }

    private void speakClips(String[] clips, String bus) {
        // Предупреждения о двери всегда идут в салон — значит, и громкость салонная.
        float vol = VoiceConf.volumeF(false);
        String r = Clips.play(this, clips, bus, vol);
        if (r.startsWith("нет файла") || r.startsWith("ERR")
                || r.startsWith("разный формат") || r.startsWith("нет клипов")) {
            StringBuilder text = new StringBuilder();
            for (String clip : clips) {
                String t = DriveWatch.textFor(clip);
                if (t == null) continue;
                if (text.length() > 0) text.append(' ');
                text.append(t);
            }
            if (text.length() > 0) {
                r = "сеть [" + r + "]: " + Speech.sayBus(this, text.toString(), bus, vol);
            }
        }
        Booker.appendLog("[озвучка] предупреждение: " + r);
    }

    @Override
    public void onDestroy() {
        running = false;
        alive = false;
        if (worker != null) worker.interrupt();
        if (player != null) player.interrupt();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
