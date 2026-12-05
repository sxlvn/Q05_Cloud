package ru.q05cloud.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Отладочный вход без UI (удобно через adb, работает при спящем экране):
 *
 *   am broadcast -a ru.q05cloud.app.CMD --es op scheme
 *   am broadcast -a ru.q05cloud.app.CMD --es op get
 *   am broadcast -a ru.q05cloud.app.CMD --es op set --el time 1795013160000
 *   am broadcast -a ru.q05cloud.app.CMD --es op cancel
 *
 * Всё пишется в /data/local/tmp/book.log с префиксом [reserve].
 */
public final class CmdReceiver extends BroadcastReceiver {
    public static final String ACTION = "ru.q05cloud.app.CMD";

    @Override
    public void onReceive(Context context, Intent intent) {
        final String op = intent.getStringExtra("op");
        final long time = intent.getLongExtra("time", 0L);
        if (op == null) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String r;
                    if ("scheme".equals(op)) r = Reserve.scheme();
                    else if ("get".equals(op)) r = Reserve.get();
                    else if ("set".equals(op)) r = Reserve.setPreheat(time);
                    else if ("cancel".equals(op)) r = Booker.cancelBooking();
                    else if ("guard".equals(op)) r = Sentinel.set(true);
                    else if ("guardoff".equals(op)) r = Sentinel.set(false);
                    else if ("guardget".equals(op)) r = Sentinel.get();
                    else if ("tbdiag".equals(op)) r = SvrCmd.diag();
                    else if ("tbhw".equals(op)) r = SvrCmd.hw();
                    else if ("tbreg".equals(op)) r = SvrCmd.register();
                    else if ("tb".equals(op)) {
                        String c = intent.getStringExtra("cmd");
                        String a = intent.getStringExtra("arg");
                        r = SvrCmd.cmd(c, a);
                    }
                    else if ("bt".equals(op)) r = CarProbe.probeBattery(context);
                    else if ("cr".equals(op)) {
                        int id = (int) Long.parseLong(intent.getStringExtra("id"), 16);
                        int area = intent.getIntExtra("area", 0);
                        r = CarProbe.readAny(context, id, area);
                    }
                    else if ("cw".equals(op)) {
                        int id = (int) Long.parseLong(intent.getStringExtra("id"), 16);
                        int area = intent.getIntExtra("area", 0);
                        float v = intent.getFloatExtra("val", 0f);
                        r = CarProbe.writeAnyFloat(context, id, area, v);
                    }
                    else if ("btsub".equals(op)) r = CarProbe.subscribe(context, CarProbe.BATTERY_PROPS);
                    else if ("btoff".equals(op)) r = CarProbe.unsubscribe(context);
                    else if ("tbscan".equals(op)) {
                        int from = intent.getIntExtra("from", 1);
                        int to = intent.getIntExtra("to", 100);
                        for (int i = from; i <= to; i++) {
                            SvrCmd.query(i);
                            try { Thread.sleep(120); } catch (InterruptedException ignored) { }
                        }
                        r = "scanned " + from + ".." + to;
                    }
                    else if ("tbp".equals(op)) {
                        int id = intent.getIntExtra("id", 0);
                        r = SvrCmd.query(id);
                    }
                    else if ("book".equals(op)) r = Booker.bookDirect();
                    else if ("avas0".equals(op)) r = Avas.set(false);
                    else if ("avas1".equals(op)) r = Avas.set(true);
                    else if ("avasget".equals(op)) r = Avas.get();
                    else if ("acget".equals(op)) r = "ac: " + Air.readAc() + " auto: " + Air.readAuto();
                    else if ("acset".equals(op)) r = Air.setAcPower(intent.getBooleanExtra("on", false));
                    else if ("autoset".equals(op)) r = Air.setAuto(intent.getBooleanExtra("on", false));
                    else if ("aclogic".equals(op)) r = Air.startup(Climate.acAllowed());
                    else if ("seatget".equals(op)) {
                        r = "heat1=" + Air.intFromReply(Air.seatHeatLevel(1))
                                + " heat4=" + Air.intFromReply(Air.seatHeatLevel(4))
                                + " vent1=" + Air.intFromReply(Air.seatVentLevel(1))
                                + " vent4=" + Air.intFromReply(Air.seatVentLevel(4));
                    }
                    else if ("seatset".equals(op)) {
                        int area = intent.getIntExtra("area", 1);
                        int value = intent.getIntExtra("value", 0);
                        boolean vent = "vent".equals(intent.getStringExtra("kind"));
                        r = vent ? Air.setSeatVentLevel(area, value)
                                : Air.setSeatHeatLevel(area, value);
                    }
                    else if ("seatboot".equals(op)) r = SeatComfort.applyAndSchedule(context);
                    else if ("beltget".equals(op)) r = "belt: " + Belt.getRaw();
                    else if ("beltset".equals(op)) r = Belt.set(intent.getBooleanExtra("on", false));
                    else if ("say".equals(op)) {
                        String text = intent.getStringExtra("text");
                        r = Speech.say(context, text != null ? text : "Проверка связи",
                                VoiceConf.volumeF(false));
                    }
                    else if ("say0".equals(op) || "say16".equals(op)) {
                        String text = intent.getStringExtra("text");
                        boolean out = "say16".equals(op);
                        String bus = out ? Speech.BUS_OUTSIDE : Speech.BUS_CABIN;
                        r = Speech.sayBus(context, text != null ? text : "Проверка связи", bus,
                                VoiceConf.volumeF(out));
                    }
                    else if ("vol".equals(op)) r = "салон " + VoiceConf.volume(false)
                            + "%, улица " + VoiceConf.volume(true) + "%";
                    else if ("volset".equals(op)) {
                        boolean out = intent.getBooleanExtra("out", VoiceConf.outside());
                        VoiceConf.setVolume(out, intent.getIntExtra("value", 80));
                        r = "салон " + VoiceConf.volume(false)
                                + "%, улица " + VoiceConf.volume(true) + "%";
                    }
                    else if ("adevs".equals(op)) r = Speech.devices(context);
                    else if ("props".equals(op)) r = CarProbe.dumpShort(context);
                    else if ("ci".equals(op)) {
                        int id = (int) Long.parseLong(intent.getStringExtra("id"), 16);
                        int area = intent.getIntExtra("area", 0);
                        r = CarProbe.readIntRaw(context, id, area);
                    }
                    else if ("chstatus".equals(op)) r = ChargeWatch.status(context);
                    else if ("cs".equals(op)) {
                        int id = (int) Long.parseLong(intent.getStringExtra("id"), 16);
                        r = CarProbe.sensor(context, id);
                    }
                    else if ("soc".equals(op)) r = CarProbe.soc(context);
                    else if ("vc".equals(op)) r = VCar.probe();
                    else if ("vcsoc".equals(op)) r = "soc=" + VCar.soc();
                    else if ("vcsup".equals(op)) r = VCar.supportList();
                    else if ("evt".equals(op)) {
                        String name = intent.getStringExtra("name");
                        String text = ChargeWatch.text(name);
                        if (text == null) r = "неизвестное событие " + name;
                        else {
                            boolean out = VoiceConf.outside();
                            String res = Speech.sayBus(context, text, VoiceConf.bus(),
                                    VoiceConf.volumeF(out));
                            r = name + " -> " + res;
                        }
                    }
                    else if ("chglimit".equals(op)) {
                        r = "лимит " + Reserve.chargingLimit() + "% | "
                                + Reserve.call(2227, new java.util.HashMap<String, Object>());
                    }
                    else if ("clipcheck".equals(op)) r = Clips.check(context);
                    else if ("doorstate".equals(op)) r = DriveWatch.status(context);
                    else if ("clipbuild".equals(op)) {
                        int soc = VCar.soc();
                        int edte = VCar.chargeMinutes();
                        int lim = Reserve.chargingLimit();
                        r = Clips.measure(context, ChargeWatch.EV_PLUG, soc, edte, lim)
                                + " | " + Clips.measure(context, ChargeWatch.EV_START, soc, edte, lim)
                                + " | " + Clips.measure(context, ChargeWatch.EV_END, soc, edte, lim)
                                + " | " + Clips.measure(context, ChargeWatch.EV_CUT, soc, edte, lim);
                    }
                    else if ("cliptest".equals(op)) {
                        boolean out = VoiceConf.outside();
                        String bus = VoiceConf.bus();
                        float vol = VoiceConf.volumeF(out);
                        String res = Clips.play(context, new String[]{"test.wav"}, bus, vol);
                        r = res.startsWith("нет") || res.startsWith("ERR")
                                ? "сеть: " + Speech.sayBus(context, "Проверка озвучки.",
                                    bus, vol)
                                : res;
                    }
                    else if ("evttext".equals(op)) {
                        String name = intent.getStringExtra("name");
                        r = ChargeWatch.text(name, VCar.soc(), VCar.chargeMinutes());
                        if (r == null) r = "нет такого события";
                    }
                    else if ("voiceup".equals(op)) {
                        VoiceService.start(context);
                        r = "сервис запущен";
                    }
                    else if ("evflags".equals(op)) {
                        if (intent.hasExtra("name")) {
                            VoiceConf.setEventOn(intent.getStringExtra("name"),
                                    intent.getBooleanExtra("on", true));
                        }
                        r = VoiceConf.flagsInfo();
                    }
                    else if ("voice".equals(op)) r = "events=" + VoiceConf.eventsOn()                            + " out=" + VoiceConf.outside() + " bus=" + VoiceConf.bus()
                            + " volCabin=" + VoiceConf.volume(false)
                            + " volOut=" + VoiceConf.volume(true);
                    else if ("voiceon".equals(op)) { VoiceConf.setEventsOn(true); r = "вкл"; }
                    else if ("voiceoff".equals(op)) { VoiceConf.setEventsOn(false); r = "выкл"; }
                    else if ("voiceout".equals(op)) {
                        VoiceConf.setOutside(intent.getBooleanExtra("out", true));
                        r = "bus=" + VoiceConf.bus();
                    }
                    else if ("remote".equals(op)) r = Remote.info();
                    else if ("remotestart".equals(op)) {
                        RemoteService.start(context);
                        r = "канал: " + Remote.info();
                    }
                    else if ("remotestop".equals(op)) {
                        RemoteService.stop(context);
                        r = "канал остановлен";
                    }
                    else if ("remotepoll".equals(op)) r = Remote.pollOnce(context);
                    else if ("remoteon".equals(op)) { Remote.setEnabled(true); r = Remote.info(); }
                    else if ("remoteoff".equals(op)) { Remote.setEnabled(false); r = Remote.info(); }
                    else if ("remoteroute".equals(op)) r = Net.ensureRoute() + " | " + Net.routeTo(Remote.HOST);
                    else if ("wake".equals(op)) {
                        int min = intent.getIntExtra("min", 5);
                        Remote.setWakeMin(min);
                        RemoteService.scheduleNext(context);
                        r = "подъём каждые " + Remote.wakeMin() + " мин";
                    }
                    else if ("wakeoff".equals(op)) {
                        Remote.setWakeMin(0);
                        RemoteService.scheduleNext(context);
                        r = "подъём выключен";
                    }
                    else if ("stream".equals(op)) {
                        Remote.setMode("stream");
                        RemoteService.stop(context);
                        RemoteService.start(context);
                        r = "режим поток";
                    }
                    else if ("pollmode".equals(op)) {
                        Remote.setMode("poll");
                        RemoteService.stop(context);
                        RemoteService.start(context);
                        r = "режим опрос";
                    }
                    else if ("hold".equals(op)) {
                        int min = intent.getIntExtra("min", 60);
                        Remote.setHoldMin(min);
                        RemoteService.stop(context);
                        RemoteService.start(context);
                        r = "удержание " + Remote.holdMin() + " мин";
                    }
                    else if ("holdoff".equals(op)) {
                        Remote.setHoldMin(0);
                        RemoteService.stop(context);
                        RemoteService.start(context);
                        r = "удержание выключено";
                    }
                    else if ("dns".equals(op)) {
                        String h = intent.getStringExtra("host");
                        r = Net.dnsTest(h == null ? Remote.HOST : h);
                    }
                    else if ("netwake".equals(op)) {
                        r = Tbox.wakeNetwork() + " | ip=" + Tbox.waitIp(15000)
                                + " | " + Net.netState();
                    }
                    else if ("cloudtest".equals(op)) {
                        String base = Cloud.base();
                        String token = Cloud.token();
                        StringBuilder sb = new StringBuilder("base=" + base);
                        try {
                            String st = Net.httpGet(base + "/api/state", token, 12000);
                            sb.append(" | state=").append(st.length() > 80 ? st.substring(0, 80) : st);
                        } catch (Throwable t) {
                            sb.append(" | ERR ").append(t);
                        }
                        try {
                            String cmd = Cloud.poll(1);
                            sb.append(" | poll=").append(cmd == null ? "null" : cmd);
                        } catch (Throwable t) {
                            sb.append(" | pollERR ").append(t);
                        }
                        r = sb.toString();
                    }
                    else if ("nosuspend".equals(op)) {
                        // Скрытый API: выключить авто-сон на уровне HAL (нужен DEVICE_POWER).
                        android.os.PowerManager pm =
                                (android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE);
                        try {
                            java.lang.reflect.Method m = android.os.PowerManager.class
                                    .getMethod("setAutoSuspendModeEnabled", boolean.class);
                            m.invoke(pm, false);
                            r = "autosuspend off: ok";
                        } catch (Throwable t) {
                            r = "autosuspend ERR " + t;
                        }
                    }
                    else if ("suspendon".equals(op)) {
                        android.os.PowerManager pm =
                                (android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE);
                        try {
                            java.lang.reflect.Method m = android.os.PowerManager.class
                                    .getMethod("setAutoSuspendModeEnabled", boolean.class);
                            m.invoke(pm, true);
                            r = "autosuspend on: ok";
                        } catch (Throwable t) {
                            r = "autosuspend ERR " + t;
                        }
                    }
                    else if ("essential".equals(op)) {
                        int st = intent.getIntExtra("state", 1);
                        r = WtPower.setEssentialTask(st) + " | " + WtPower.state();
                    }
                    else if ("wtstate".equals(op)) r = WtPower.state();
                    else if ("locktest".equals(op)) {
                        android.os.PowerManager pm =
                                (android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE);
                        android.os.PowerManager.WakeLock wl =
                                pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "warmcfg:test");
                        wl.setReferenceCounted(false);
                        wl.acquire(300000L);
                        Thread.sleep(1500);
                        String dump = Booker.sh("dumpsys power | sed -n '/Wake Locks/,/Suspend Blockers/p'");
                        r = "held=" + wl.isHeld() + " | " + dump.replace('\n', ' ');
                    }
                    else if ("tboxhal".equals(op)) {
                        r = TboxHal.setupDataCall() + " | " + TboxHal.refreshRouting()
                                + " | " + Tbox.waitIp(10000) + " " + Net.netState();
                    }
                    else if ("remotesend".equals(op)) {
                        r = Remote.publish(Remote.topic(), intent.getStringExtra("text"));
                    }
                    else r = "unknown op " + op;
                    if (r == null) r = "null";
                    Booker.appendLog("[reserve] " + op + (time > 0 ? " " + time : "") + " -> "
                            + r.replace('\n', '|'));
                } catch (Throwable t) {
                    Booker.appendLog("[reserve] " + op + " ERR " + t);
                }
            }
        }).start();
    }
}
