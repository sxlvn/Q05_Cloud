package ru.q05cloud.app;

import android.content.Context;

import org.json.JSONObject;

import java.util.Random;

/**
 * Внешний канал управления через ntfy.sh: приложение опрашивает тему, разбирает
 * команды и отвечает в ту же тему.
 *
 * Почему ntfy, а не Telegram: сотовый APN машины режет адреса Telegram
 * (проверено 24.11.2026), а HTTPS/443 и MQTT/8883 проходят. ntfy — обычный
 * HTTPS, без сервера и аккаунта; с телефона можно писать из приложения ntfy
 * или прямо из веб-страницы темы.
 *
 * Конфиг /data/local/tmp/remote-conf:
 *   enabled=1
 *   topic=q05-<случайные 24 hex>
 *   key=<необязательный секрет: команда должна начинаться с него>
 *   poll=15   (секунд между опросами)
 */
public final class Remote {

    public static final String CONF = "/data/local/tmp/remote-conf";
    public static final String LAST = "/data/local/tmp/remote-last";
    public static final String HOST = "ntfy.sh";

    /** Префикс ответов: такие сообщения канал не исполняет. */
    public static final String REPLY = "↩ ";

    private Remote() { }

    // ---- конфиг ----

    // Конфиг читается через su, а обращений много: кэшируем файл на 5 секунд.
    private static volatile String confCache;
    private static volatile long confCacheAt;

    static {
        confCacheAt = 0L;
    }

    private static String confAll() {
        long now = android.os.SystemClock.elapsedRealtime();
        String cached = confCache;
        if (cached != null && now - confCacheAt < 5000L) return cached;
        String all = Booker.sh("cat " + CONF + " 2>/dev/null");
        confCache = all == null ? "" : all;
        confCacheAt = now;
        return confCache;
    }

    /** Сбросить кэш конфига (после записи). */
    static void dropConfCache() {
        confCache = null;
        confCacheAt = 0L;
    }

    private static String conf(String key) {
        String all = confAll();
        if (all == null) return null;
        for (String line : all.split("\n")) {
            line = line.trim();
            if (line.startsWith(key + "=")) return line.substring(key.length() + 1).trim();
        }
        return null;
    }

    private static void setConf(String key, String value) {
        dropConfCache();
        String all = Booker.sh("cat " + CONF + " 2>/dev/null");
        StringBuilder out = new StringBuilder();
        boolean replaced = false;
        if (all != null) {
            for (String line : all.split("\n")) {
                if (line.trim().startsWith(key + "=")) {
                    out.append(key).append('=').append(value).append('\n');
                    replaced = true;
                } else if (!line.trim().isEmpty()) {
                    out.append(line.trim()).append('\n');
                }
            }
        }
        if (!replaced) out.append(key).append('=').append(value).append('\n');
        String tmp = CONF + ".tmp";
        Booker.sh("printf '%s' '" + out.toString().replace("'", "") + "' > " + tmp
                + " && chmod 666 " + tmp + " && mv " + tmp + " " + CONF);
    }

    public static boolean enabled() {
        String v = conf("enabled");
        return v != null && !"0".equals(v) && !"false".equals(v);
    }

    public static void setEnabled(boolean on) {
        setConf("enabled", on ? "1" : "0");
    }

    public static int pollSec() {
        try {
            return Math.max(5, Integer.parseInt(conf("poll")));
        } catch (Throwable t) {
            return 10;
        }
    }

    /** Через сколько минут будить машину из сна (0 — не будить). */
    public static int wakeMin() {
        try {
            return Math.max(0, Math.min(180, Integer.parseInt(conf("wake"))));
        } catch (Throwable t) {
            return 0;
        }
    }

    public static void setWakeMin(int min) {
        setConf("wake", Integer.toString(Math.max(0, min)));
    }

    /** Сколько минут держать машину включённой (0 — не держать). */
    public static int holdMin() {
        try {
            return Math.max(0, Math.min(1440, Integer.parseInt(conf("hold"))));
        } catch (Throwable t) {
            return 0;
        }
    }

    public static void setHoldMin(int min) {
        setConf("hold", Integer.toString(Math.max(0, min)));
    }

    /** Тема канала. При первом обращении генерируется случайная — угадать её нельзя. */
    public static String topic() {
        String t = conf("topic");
        if (t != null && t.length() > 8) return t;
        t = "q05-" + hex(12);
        setConf("topic", t);
        return t;
    }

    private static String key() {
        String k = conf("key");
        return k == null || k.trim().isEmpty() ? null : k.trim();
    }

    private static String hex(int bytes) {
        Random r = new Random();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bytes; i++) sb.append(String.format("%02x", r.nextInt(256)));
        return sb.toString();
    }

    // ---- канал ----

    /**
     * Режим «поток»: соединение с ntfy держится открытым, сообщения приходят
     * сразу, а не раз в poll секунд. Нужен и для проверки, будит ли модем
     * систему входящим пакетом, когда машина спит.
     */
    public static void streamLoop(Context ctx) {
        while (true) {
            String topic = topic();
            long since = System.currentTimeMillis() / 1000 - 30;
            try {
                java.io.InputStream in = Net.openStream(HOST,
                        "/" + topic + "/json?since=" + since);
                Booker.appendLog("[remote] поток открыт");
                java.io.BufferedReader r = new java.io.BufferedReader(
                        new java.io.InputStreamReader(in, "UTF-8"));
                String line;
                while ((line = r.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty()) continue;
                    String msg;
                    String id;
                    try {
                        JSONObject o = new JSONObject(line);
                        if (!"message".equals(o.optString("event"))) continue;
                        id = o.optString("id", "");
                        msg = o.optString("message", "").trim();
                    } catch (Throwable t) {
                        continue;
                    }
                    if (!id.isEmpty()) since = 0;   // дальше идём по потоку
                    if (msg.isEmpty() || msg.startsWith(REPLY)) continue;
                    String reply = exec(ctx, msg);
                    if (reply != null) {
                        Booker.appendLog("[remote] поток: " + shortText(msg) + " -> " + shortText(reply));
                        publish(topic, REPLY + reply);
                    }
                }
                Booker.appendLog("[remote] поток закрыт сервером");
            } catch (Throwable t) {
                Booker.appendLog("[remote] поток ERR " + t);
            }
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Температура: зона 1 — салон, зона 2 — улица (как у стороннего приложения). */
    // Фильтр выбросов температуры: датчик иногда выдаёт 25° вместо −5°.
    private static final double[] tempLast = new double[3];
    private static final long[] tempAt = new long[3];
    private static final int[] tempReject = new int[3];

    // Удержание климата: машина сама гасит HVAC примерно через 10 минут.
    // Пока удержание активно, приложение периодически перезапускает климат.
    private static volatile long climateHoldUntil = 0L;
    private static volatile boolean climateHoldUserOff = true;

    static void climateHoldOn() {
        climateHoldUntil = System.currentTimeMillis() + 20L * 60_000L;
        climateHoldUserOff = false;
    }

    static void climateHoldOff() {
        climateHoldUntil = 0L;
        climateHoldUserOff = true;
    }

    static boolean climateHoldActive() {
        return !climateHoldUserOff && climateHoldUntil > System.currentTimeMillis();
    }

    public static Double tempOf(Context ctx, int area) {
        Integer raw = CarProbe.readInt(ctx, 675289370, area);
        Double value = null;
        if (raw != null && raw >= 0 && raw <= 254) {
            value = Math.round((raw / 2.0 - 40.0) * 10) / 10.0;
        } else {
            Float f = CarProbe.readFloat(ctx, 945815826, area);
            if (f != null && f >= -40f && f <= 87f) value = (double) Math.round(f * 10) / 10.0;
        }
        if (value == null) return null;
        return filterTemp(area == 2 ? "улица" : "салон", area, value);
    }

    /** Отклоняем скачки сильнее порога, пока не повторятся 5 раз подряд. */
    private static Double filterTemp(String name, int area, double value) {
        if (area < 0 || area > 2) return value;
        long now = System.currentTimeMillis();
        if (value < -60.0 || value > 60.0) return tempAt[area] > 0 ? tempLast[area] : null;
        double limit = area == 2 ? 8.0 : 5.0;
        if (tempAt[area] > 0 && now - tempAt[area] < 20L * 60_000L
                && Math.abs(value - tempLast[area]) > limit) {
            tempReject[area]++;
            if (tempReject[area] < 5) {
                if (tempReject[area] == 1) {
                    Booker.appendLog("[temp] выброс " + name + ": " + value
                            + " вместо " + tempLast[area] + " — отклонён");
                }
                return tempLast[area];
            }
        }
        tempReject[area] = 0;
        tempLast[area] = value;
        tempAt[area] = now;
        return value;
    }
    /** Запас хода: те же свойства, что у стороннего приложения, иначе оценка по заряду. */
    public static Integer rangeKm(Context ctx) {
        int[] ids = {557855924, 557856207, 826278541, 826279620};
        for (int id : ids) {
            Integer v = CarProbe.readInt(ctx, id, 0);
            if (v != null && v > 10 && v <= 1500) return v;
        }
        Integer soc = VCar.soc();
        return soc == null ? null : Math.round(soc * 3.22f);
    }
    /** Последняя выполненная команда и её ответ — попадают в телеметрию. */
    public static volatile String lastCmd = "";
    public static volatile String logTail = "";
    private static long logAt = 0;
    public static volatile String lastReply = "";

    /** Уровень сотового сигнала 0..4 и тип сети (4G/3G/2G). */
    public static String signalJson(android.content.Context ctx) {
        try {
            android.telephony.TelephonyManager tm =
                    (android.telephony.TelephonyManager) ctx.getSystemService(android.content.Context.TELEPHONY_SERVICE);
            if (tm == null) return null;
            org.json.JSONObject o = new org.json.JSONObject();
            Integer level = null;
            try {
                android.telephony.SignalStrength ss = tm.getSignalStrength();
                if (ss != null) level = ss.getLevel();
            } catch (Throwable ignored) { }
            // Система не видит сотовую сеть (поднимаем вручную) — читаем из dumpsys
            if (level == null || level <= 0) {
                try {
                    String dump = Booker.sh("dumpsys telephony.registry 2>/dev/null | grep -m1 -o 'level=[0-9]'");
                    if (dump != null && dump.contains("=")) {
                        level = Integer.parseInt(dump.trim().substring(dump.indexOf('=') + 1));
                    }
                } catch (Throwable ignored) { }
            }
            if (level != null) o.put("level", level);
            try {
                int type = tm.getDataNetworkType();
                String name = "нет";
                if (type == 13) name = "4G";
                if (type == 0) {
                    String dump = Booker.sh("dumpsys telephony.registry 2>/dev/null | grep -m1 -oE 'LTE|NR|UMTS|GSM'");
                    if (dump != null && dump.contains("LTE")) name = "4G";
                    else if (dump != null && dump.contains("NR")) name = "5G";
                    else if (dump != null && dump.contains("UMTS")) name = "3G";
                }
                else if (type == 3 || type == 8 || type == 9 || type == 10) name = "3G";
                else if (type == 1 || type == 2) name = "2G";
                else if (type != 0) name = "LTE/" + type;
                if ("нет".equals(name)) {
                    try {
                        java.util.Enumeration<java.net.NetworkInterface> en = java.net.NetworkInterface.getNetworkInterfaces();
                        while (en != null && en.hasMoreElements()) {
                            java.net.NetworkInterface ni = en.nextElement();
                            String nm = ni.getName();
                            if (nm != null && (nm.startsWith("ccmni") || nm.startsWith("rmnet")) && ni.isUp()) {
                                java.util.Enumeration<java.net.InetAddress> ia = ni.getInetAddresses();
                                while (ia.hasMoreElements()) {
                                    java.net.InetAddress a = ia.nextElement();
                                    if (!a.isLoopbackAddress()) { name = "4G"; break; }
                                }
                            }
                            if ("4G".equals(name)) break;
                        }
                    } catch (Throwable ignored) { }
                }
                o.put("type", name);
            } catch (Throwable ignored) { }
            return o.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Структурированное состояние для приложения. */
    private static String preheatTimeGet() {
        try {
            String v = Booker.sh("cat /data/local/tmp/q05-preheat-time 2>/dev/null").trim();
            return v.isEmpty() ? null : v;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void preheatTimeSet(String value) {
        try {
            Booker.sh("printf '%s' '" + value + "' > /data/local/tmp/q05-preheat-time 2>/dev/null");
        } catch (Throwable ignored) { }
    }

    /** Служебные команды, которых не должно быть в публичной сборке. */
    private static boolean adminOnly(String cmd) {
        switch (cmd) {
            case "sh": case "shell": case "diag": case "cget": case "cany": case "cprop":
            case "settings": case "setting": case "palias": case "tireprobe": case "battprobe":
            case "tempscan": case "bsub": case "bunsub": case "cambench": case "fetch":
            case "evsshot": case "evsstop": case "camids": case "camshot": case "adbtcp":
            case "holdnow": case "hold": case "keepawake": case "ipo": case "log":
                return true;
            default:
                return false;
        }
    }

    public static String statusJson(Context ctx) {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            Boolean clim = Climate.isOn(ctx);
            o.put("climate", clim == null ? org.json.JSONObject.NULL : clim);
            Boolean ignitionOn = Body.ignitionOn(ctx);
            o.put("ignition_on", ignitionOn == null ? org.json.JSONObject.NULL : ignitionOn);
            o.put("windowControl", true);
            o.put("headlights", Body.headlights(ctx));
            Boolean mirrorsNow = Body.mirrorsFolded(ctx);
            o.put("mirrorsFolded", mirrorsNow == null ? org.json.JSONObject.NULL : mirrorsNow);
            Integer lightModeNow = Body.lightModeState(ctx);
            o.put("lightMode", lightModeNow == null ? org.json.JSONObject.NULL : lightModeNow);
            o.put("headlightControl", Body.canControlHeadlights(ctx));
            android.content.pm.PackageInfo apk = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            String diag = diagResult();
        if (diag != null) o.put("diag", diag);
        o.put("appVersion", apk.versionName);
            o.put("appBuild", apk.versionCode);
            if (PulsePreheat.supported()) {
                o.put("pulsePreheatSupported", true);
                Boolean pulseHeating = PulsePreheat.active(ctx);
                o.put("pulsePreheatActive", pulseHeating == null ? org.json.JSONObject.NULL : pulseHeating);
            }
            Integer fan = Body.climateFan(ctx);
            if (fan != null) o.put("climateFan", fan);
            Boolean recirc = Body.climateRecirc(ctx);
            if (recirc != null) o.put("climateRecirc", recirc);
            o.put("climateModes", Body.climateModes());
            // Уровни сидений: чтобы видеть, кто и что выставил (факт из машины).
            try {
                Integer heatFl = Air.intFromReply(Air.seatHeatLevel(SeatComfort.DRIVER));
                Integer heatFr = Air.intFromReply(Air.seatHeatLevel(SeatComfort.PASSENGER));
                Integer ventFl = Air.intFromReply(Air.seatVentLevel(SeatComfort.DRIVER));
                Integer ventFr = Air.intFromReply(Air.seatVentLevel(SeatComfort.PASSENGER));
                o.put("seatHeatFl", heatFl == null ? org.json.JSONObject.NULL : heatFl);
                o.put("seatHeatFr", heatFr == null ? org.json.JSONObject.NULL : heatFr);
                o.put("seatVentFl", ventFl == null ? org.json.JSONObject.NULL : ventFl);
                o.put("seatVentFr", ventFr == null ? org.json.JSONObject.NULL : ventFr);
            } catch (Throwable ignored) { }

            o.put("temp", Climate.temp());
            o.put("soc", VCar.soc());
            try {
                org.json.JSONObject gps = Gps.read(ctx);
                if (gps != null) o.put("gps", gps);
            } catch (Throwable ignored) { }
            try {
                Float odo = CarProbe.readFloat(ctx, 0x11600204, 0);
                if (odo != null && odo > 0 && odo < 2000000) {
                    o.put("odometerKm", Math.round(odo * 10.0) / 10.0);
                    o.put("odometerAt", System.currentTimeMillis() / 1000);
                }
            } catch (Throwable ignored) { }
            try {
                String ht = "";
                java.io.File hf = new java.io.File(ctx.getFilesDir(), "q05-health.txt");
                if (hf.exists()) {
                    java.io.FileInputStream in = new java.io.FileInputStream(hf);
                    try {
                        byte[] buf = new byte[(int) Math.min(hf.length(), 4096)];
                        int n = in.read(buf);
                        ht = n > 0 ? new String(buf, 0, n, "UTF-8") : "";
                    } finally { in.close(); }
                }
                ht = ht.trim();
                if (ht.length() > 1800) ht = ht.substring(0, 1800);
                o.put("health", ht);
            try {
                String hi = HealthInfo.cached(ctx);
                if (hi.length() > 4000) hi = hi.substring(0, 4000);
                o.put("healthInfo", hi);
            try {
                String tp = TripInfo.cached(ctx);
                if (tp.length() > 4000) tp = tp.substring(0, 4000);
                o.put("tripsInfo", tp);
            } catch (Throwable ignored) { }
            } catch (Throwable ignored) { }
            } catch (Throwable ignored) { }
            try {
                Double sohNow = Poly.numberAlias(ctx, "vc_alias_bms_soh");
                o.put("soh", sohNow == null ? org.json.JSONObject.NULL : sohNow);
            } catch (Throwable ignored) { }
            o.put("book", Booker.isAutoEnabled());
            o.put("departure", Booker.departureHHmm());

            Integer km = rangeKm(ctx);
            if (km != null && km > 0 && km < 2000) {
                o.put("range", km);
                o.put("rangeEv", km);
            } else {
                o.put("range", org.json.JSONObject.NULL);
                o.put("rangeEv", org.json.JSONObject.NULL);
            }
            Boolean lock = Body.locked(ctx);
            o.put("locked", lock == null ? org.json.JSONObject.NULL : lock);
            int[] wp = Body.windowsEach(ctx);
            int win = -1;
            for (int position : wp) win = Math.max(win, position);
            if (win >= 0) {
                o.put("windows", win == 0 ? "closed" : win + "%");
            } else {
                o.put("windows", org.json.JSONObject.NULL);
            }
            o.put("windowsPer", new org.json.JSONArray().put(wp[0]).put(wp[1]).put(wp[2]).put(wp[3]));
            // Отладка: сырые показания всех кандидатов (16/64/256/1024/1360) из двух свойств
            org.json.JSONArray wr = new org.json.JSONArray();
            for (int area : new int[]{16, 64, 256, 1024, 1360}) {
                Integer v = CarProbe.readInt(ctx, 322964416, area);
                wr.put(v == null ? -99 : v);
            }
            for (int area : new int[]{16, 64, 256, 1024, 1360}) {
                Integer v = CarProbe.readInt(ctx, 859833089, area);
                wr.put(v == null ? -99 : v);
            }
            o.put("winRaw", wr);
            Boolean trunkOpen = Body.trunkOpen(ctx);
            o.put("trunk", trunkOpen == null ? org.json.JSONObject.NULL : (trunkOpen ? 1 : 0));
            Double cab = tempOf(ctx, 1);
            o.put("cabin", cab == null ? org.json.JSONObject.NULL : cab);
            Double out = tempOf(ctx, 2);
            o.put("outside", out == null ? org.json.JSONObject.NULL : out);
            Boolean guard = Body.sentryOn(ctx);
            o.put("sentry", guard == null ? org.json.JSONObject.NULL : guard);
            Boolean guardVehicle = Body.sentryVehicle(ctx);
            o.put("sentryVehicle", guardVehicle == null ? org.json.JSONObject.NULL : guardVehicle);
            o.put("sentryModeResult", Body.sentryModeResult(ctx));
            // Шины: 0x31410605, зоны 1..4, десятые доли бара (184 = 1.84)
            // Давление: свойства 826344965 / 557921530, пересчёт raw * 1.373 / 100 (как у стороннего приложения)
            org.json.JSONArray tp = new org.json.JSONArray();
            int[] tpv = new int[4];
            Object arr = VCar.get(826344965, 0);
            if (!(arr instanceof Object[]) && !(arr instanceof int[])) arr = VCar.get(557921530, 0);
            if (arr instanceof Object[]) {
                Object[] a = (Object[]) arr;
                for (int i = 0; i < 4 && i < a.length; i++) {
                    if (a[i] instanceof Number) tpv[i] = ((Number) a[i]).intValue();
                }
            } else if (arr instanceof int[]) {
                int[] a = (int[]) arr;
                for (int i = 0; i < 4 && i < a.length; i++) tpv[i] = a[i];
            }
            for (int i = 0; i < 4; i++) {
                if (tpv[i] > 50 && tpv[i] < 350) {
                    double bar = Math.round((tpv[i] * 1.373f) / 100.0 * 10.0) / 10.0;
                    tp.put(bar);
                } else {
                    tp.put(org.json.JSONObject.NULL);
                }
            }
            o.put("tpms", tp);
            // Зарядка и подключение кабеля — по логике стороннего приложения.
            // Они смотрят отдельные признаки подключения штекера
            // (alternating/direct_charger_connect_state), а не общий charger_state:
            // общий может быть ненулевым и без кабеля, из-за чего раньше
            // в интерфейсе появлялось ложное «кабель подключён».
            Boolean charging = null;
            boolean plugged = false;
            try {
                Double csRaw = Poly.numberAlias(ctx, "vc_alias_charger_state");
                Double acRaw = Poly.numberAlias(ctx, "vc_alias_alternating_charger_connect_state");
                Double dcRaw = Poly.numberAlias(ctx, "vc_alias_direct_charger_connect_state");
                Double voltRaw = Poly.numberAlias(ctx, "vc_alias_charge_input_voltage");
                int chargerState = csRaw == null ? 0 : (int) csRaw.doubleValue();
                int acConn = acRaw == null ? 0 : (int) acRaw.doubleValue();
                int dcConn = dcRaw == null ? 0 : (int) dcRaw.doubleValue();
                double volts = voltRaw == null ? 0 : voltRaw.doubleValue();
                plugged = (acConn == 1 || dcConn == 1) || volts > 100;
                if (chargerState == 2 || (plugged && volts > 100)) charging = Boolean.TRUE;
                else charging = Boolean.FALSE;
            } catch (Throwable ignored) { }
            // Резерв — автомобильные свойства (как у стороннего приложения в их запасной ветке)
            if (charging == null || !charging) {
                Integer chg = CarProbe.readInt(ctx, 0x3140028A, 0);
                Integer extr = CarProbe.readInt(ctx, 0x31400538, 0);
                if (chg != null && chg != 0) charging = Boolean.TRUE;
                if (extr != null && extr > 0) charging = Boolean.TRUE;
            }
            org.json.JSONObject chargeMetrics = Poly.chargingMetrics(ctx);
            double inputAmps = chargeMetrics.optDouble("amps", Double.NaN);
            double chargePower = chargeMetrics.optDouble("kw", Double.NaN);
            if (!plugged || (inputAmps == 0 && !(chargePower > 0))) charging = Boolean.FALSE;
            o.put("plugged", plugged);
            o.put("charging", charging == null ? org.json.JSONObject.NULL : charging);
            o.put("tpmsTemp", Body.tireTemperatures(ctx));
            o.put("chargeMetrics", chargeMetrics);
            int limPoly = Poly.chargeLimit(ctx);
            Integer lim = limPoly >= 50 && limPoly <= 100 ? Integer.valueOf(limPoly) : CarProbe.readInt(ctx, 0x31400364, 0);
            o.put("chargeLimit", (lim == null || lim < 50 || lim > 100) ? org.json.JSONObject.NULL : lim);
            o.put("timers", Timers.summary());
            if (System.currentTimeMillis() - logAt > 60000) {
                logAt = System.currentTimeMillis();
                String l = Booker.tail(40);
                if (l != null) logTail = l.replace("\n", " ⏎ ");
            }
            o.put("logTail", logTail);
            try {
                String sig = signalJson(ctx);
                if (sig != null) o.put("net", new org.json.JSONObject(sig));
            } catch (Throwable ignored) { }
            o.put("lastCmd", lastCmd);
            o.put("lastReply", lastReply == null ? "" : lastReply);
            o.put("src", "car");
            return o.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static volatile long lastStatusReportAt;

    /** Отчёт не чаще minMs; команды по-прежнему подтверждаются немедленно. */
    public static void reportStateIfDue(Context ctx, long minMs) {
        long now = System.currentTimeMillis();
        if (now - lastStatusReportAt < minMs) return;
        String js = statusJson(ctx);
        if (js == null) return;
        Cloud.report(js);
        lastStatusReportAt = now;
        try {
            org.json.JSONObject o = new org.json.JSONObject(js);
            SocGuard.save(ctx, o.optInt("soc", -1));
        } catch (Throwable ignored) { }
    }

    /** Один цикл через своё облако: забрать всю очередь, выполнить, отчитаться. */
    public static String pollOnceCloud(Context ctx) {
        return pollOnceCloud(ctx, 45);
    }

    /**
     * @param waitSec сколько секунд ждать команду в длинном опросе.
     *
     * Свежее состояние отправляем ДО ожидания: раньше отчёт уходил только после
     * возврата длинного опроса, и в приложении данные выглядели устаревшими на
     * все 45 секунд ожидания.
     */
    public static String pollOnceCloud(Context ctx, int waitSec) {
        int done = 0;
        lastReply = "";
        try {
            reportStateIfDue(ctx, 30000L);
        } catch (Throwable ignored) { }
        // Окно пробуждения короткое — разгребаем всё, что накопилось.
        for (int i = 0; i < 12; i++) {
            org.json.JSONObject item;
            try {
                item = Cloud.pollCommand(waitSec);
            } catch (Throwable t) {
                break;
            }
            if (item == null) break;
            String cmd = item.optString("cmd");
            String reply = exec(ctx, cmd);
            lastReply = reply == null ? "" : reply;
            lastCmd = cmd;
            done++;
            try {
                String state = statusJson(ctx);
                org.json.JSONObject o = new org.json.JSONObject(state == null ? "{}" : state);
                long id = item.optLong("id", -1);
                if (id > 0) o.put("commandId", id);
                o.put("cmd", cmd);
                o.put("reply", lastReply);
                o.put("at", System.currentTimeMillis() / 1000);
                Cloud.report(o.toString());
            } catch (Throwable ignored) { }
            Booker.appendLog("[cloud] " + shortText(cmd) + " -> " + shortText(lastReply));
        }
        if (done == 0) return "новых команд нет";
        return "выполнено " + done + ": " + shortText(lastReply);
    }

    private static String shortText(String s) {
        s = s.replace('\n', '|');
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    /** Режим работы: "poll" (по умолчанию) или "stream". */
    public static String mode() {
        String m = conf("mode");
        return m == null ? "poll" : m.trim();
    }

    public static void setMode(String m) {
        setConf("mode", m);
    }

    /** Один цикл: забрать новые сообщения, исполнить, ответить. Возвращает отчёт для журнала. */
    public static String pollOnce(Context ctx) {
        String topic = topic();
        long now = System.currentTimeMillis() / 1000;
        String cursor = lastCursor();
        // ntfy понимает и since=<id>, и since=<unix-время>.
        String path = "/" + topic + "/json?poll=1&since=" + cursor.substring(3);
        String raw;
        try {
            raw = Net.https(HOST, path, "GET", null);
        } catch (Throwable t) {
            return "опрос: " + t.getMessage();
        }
        int done = 0;
        String lastId = null;
        for (String line : raw.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            try {
                JSONObject o = new JSONObject(line);
                String id = o.optString("id", "");
                if (!id.isEmpty()) lastId = id;
                if (!"message".equals(o.optString("event"))) continue;
                String text = o.optString("message", "").trim();
                if (text.isEmpty() || text.startsWith(REPLY)) continue;
                String reply = exec(ctx, text);
                if (reply != null) {
                    publish(topic, REPLY + reply);
                    done++;
                }
            } catch (Throwable ignored) { }
        }
        if (lastId != null) {
            saveLast("id:" + lastId);
        } else if (!cursor.startsWith("id:")) {
            // Сообщений не было: держим временной курсор чуть позади, чтобы
            // не потерять команду, отправленную в момент опроса.
            saveLast("ts:" + (now - 5));
        }
        return done == 0 ? "новых команд нет" : "выполнено " + done;
    }

    /** Курсор: "id:<последний id>" или "ts:<время>". */
    private static String lastCursor() {
        long now = System.currentTimeMillis() / 1000;
        try {
            String v = Booker.sh("cat " + LAST + " 2>/dev/null").trim();
            if (v.startsWith("id:") && v.length() > 3) return v;
            if (v.startsWith("ts:")) {
                long t = Long.parseLong(v.substring(3).trim());
                if (t > now) t = now;
                if (now - t > 3600) t = now - 60;
                return "ts:" + t;
            }
        } catch (Throwable ignored) { }
        return "ts:" + (now - 60);
    }

    private static void saveLast(String value) {
        Booker.sh("printf '%s' '" + value.replace("'", "") + "' > " + LAST + " && chmod 666 " + LAST);
    }

    public static String publish(String topic, String text) {
        if (text.length() > 3500) text = text.substring(0, 3500);
        try {
            Net.https(HOST, "/" + topic, "POST", text);
            return "отправлено";
        } catch (Throwable t) {
            return "ответ не ушёл: " + t.getMessage();
        }
    }

    // ---- команды ----

    private static String hhmm(int minutes) {
        int v = ((minutes % 1440) + 1440) % 1440;
        return String.format(java.util.Locale.ROOT, "%02d:%02d", v / 60, v % 60);
    }

    private static int parseHHmm(String value) {
        try {
            String[] hm = value.trim().split(":");
            if (hm.length != 2) return -1;
            int h = Integer.parseInt(hm[0]);
            int m = Integer.parseInt(hm[1]);
            if (h < 0 || h > 23 || m < 0 || m > 59) return -1;
            return h * 60 + m;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static synchronized String savePreference(Context ctx, String rest) {
        String[] parts = rest.split(" ", 2);
        if (parts.length != 2) return "Некорректная настройка";
        String key = parts[0], value = parts[1];
        boolean toggle = value.matches("[01]");
        boolean on = "1".equals(value);
        if ("autobook".equals(key) && toggle) {
            Booker.setAutoEnabled(on);
        } else if ("adb-auto".equals(key) && toggle) {
            McuAdb.setEnabled(on);
        } else if ("guard".equals(key) && toggle) {
            Sentinel.save(on);
        } else if ("avas-auto".equals(key) && toggle) {
            AvasAuto.setEnabled(on);
        } else if ("voice-events".equals(key) && toggle) {
            VoiceConf.setEventsOn(on);
            if (on) VoiceService.start(ctx);
        } else if ("voice-charge-schedule-on".equals(key) && toggle) {
            VoiceConf.setChargeScheduleOn(on);
        } else if ("light-mode".equals(key) && value.matches("[0-3]")) {
            LightMode.saveMode(ctx, Integer.parseInt(value));
        } else if ("voice-out".equals(key) && value.matches("cabin|outside")) {
            VoiceConf.setOutside("outside".equals(value));
        } else if (key.matches("voice-vol-(?:cabin|out)") && value.matches("[5-9]|[1-9][0-9]|100")) {
            VoiceConf.setVolume("voice-vol-out".equals(key), Integer.parseInt(value));
        } else if (key.matches("voice-charge-(?:plug|start|end|cut)") && toggle) {
            VoiceConf.setEventOn(key.substring("voice-charge-".length()), on);
        } else if ("climate-enabled".equals(key) && toggle) {
            Climate.save(on, Climate.temp(), Climate.seat());
        } else if ("climate-temp".equals(key) && value.matches("17\\.5|(?:1[89]|2[0-9]|3[0-2])(?:\\.0)?|32\\.5")) {
            Climate.save(Climate.isEnabled(), Float.parseFloat(value), Climate.seat());
        } else if ("ac-allowed".equals(key) && toggle) {
            Climate.saveAcAllowed(on);
        } else if ("drive-enabled".equals(key) && toggle) {
            DriveMode.save(on, DriveMode.mode());
        } else if ("drive-mode".equals(key) && value.matches("[12346]")) {
            DriveMode.save(DriveMode.isEnabled(), Integer.parseInt(value));
        } else if (key.matches("seat-(?:enabled|(?:driver|passenger)_(?:heat|vent|min))") &&
                value.matches(key.endsWith("_min") ? "[0-9]|[1-5][0-9]|60" : key.equals("seat-enabled") ? "[01]" : "[0-3]")) {
            SeatComfort.Cfg cfg = SeatComfort.load();
            int n = Integer.parseInt(value);
            switch (key) {
                case "seat-enabled": cfg.enabled = on; break;
                case "seat-driver_heat": cfg.driverHeat = n; break;
                case "seat-driver_vent": cfg.driverVent = n; break;
                case "seat-driver_min": cfg.driverMin = n; break;
                case "seat-passenger_heat": cfg.passengerHeat = n; break;
                case "seat-passenger_vent": cfg.passengerVent = n; break;
                case "seat-passenger_min": cfg.passengerMin = n; break;
            }
            SeatComfort.save(cfg);
        } else {
            return "Некорректная настройка";
        }
        return "Настройка записана";
    }

    private static String exec(Context ctx, String text) {
        String k = key();
        if (k != null) {
            if (!text.startsWith(k)) return null;   // чужая команда — молчим
            text = text.substring(k.length()).trim();
        }
        String cmd = text.toLowerCase();
        String rest = "";
        int sp = text.indexOf(' ');
        if (sp > 0) {
            cmd = text.substring(0, sp).toLowerCase();
            rest = text.substring(sp + 1).trim();
        }
        try {
            // Перед любой командой, которая что-то делает с машиной, будим MCU
            if (cmd.equals("climate") || cmd.equals("lock") || cmd.equals("unlock")
                    || cmd.equals("windows") || cmd.equals("window") || cmd.equals("trunk") || cmd.equals("sentry")
                    || cmd.equals("chargelimit") || cmd.equals("book") || cmd.equals("find") || cmd.equals("seat")
                    || cmd.equals("headlights")) {
                try {
                    String ipo = Booker.sh("getprop sys.vehicle.ipo_state").trim();
                    if (!ipo.isEmpty() && !"0".equals(ipo)) {
                        Booker.appendLog("[wake] ipo_state=" + ipo + " -> " + WtPower.lowPowerStopIpo());
                    }
                } catch (Throwable ignored) { }
                Body.holdCan(60000L);
                // Полное пробуждение, как wakeUpVehicleMcuIfNeeded у стороннего приложения:
                // импульс MCU, выход из IPO и пробуждающие CAN-свойства.
                Body.wakeVehicle(ctx);
                try { Thread.sleep(250L); } catch (Throwable ignored) { }
            }
            if (BuildFlags.RELEASE && adminOnly(cmd)) return null;
            if (cmd.equals("ipo")) return Hold.stopIpo(1) + " | " + WtPower.state();
            if (cmd.equals("charge")) return Poly.chargeState(ctx);
            if (cmd.equals("hold")) return Hold.setEnabled(rest.trim().startsWith("on"));
            // ---- настройки приложения: чтение и запись ----
            if (cmd.equals("settings")) {
                String[] keys = {
                    "autobook", "book-time", "book", "climate-conf", "climate-autooff",
                    "drive-conf", "adb-auto", "guard", "avas-auto", "ac-allowed",
                    "seat-comfort", "voice-flags", "voice-events", "voice-out",
                    "voice-vol", "voice-vol-cabin", "voice-vol-out",
                    "voice-doors", "voice-trunk", "voice-tires",
                    "voice-charge-schedule-on", "voice-charge-schedule-start", "voice-charge-schedule-end",
                    "q05-hold", "q05-keepawake", "autobook",
                };
                org.json.JSONObject o = new org.json.JSONObject();
                java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
                for (String key2 : keys) {
                    if (!seen.add(key2)) continue;
                    String value = Booker.sh("cat /data/local/tmp/" + key2 + " 2>/dev/null").trim();
                    o.put(key2, value);
                }
                o.put("camera-allowed", Cam.allowed(ctx) ? "1" : "0");
                o.put("voice-charge-schedule-on", VoiceConf.chargeScheduleOn() ? "1" : "0");
                o.put("voice-charge-schedule-start", hhmm(VoiceConf.chargeScheduleStart()));
                o.put("voice-charge-schedule-end", hhmm(VoiceConf.chargeScheduleEnd()));
                o.put("light-mode", String.valueOf(LightMode.preferenceIndex(ctx)));
                return o.toString();
            }
            if (cmd.equals("setting")) {
                String[] parts = rest.trim().split("\\s+", 2);
                if (parts.length < 2) return "setting: нужно <ключ> <значение>";
                String keyName = parts[0];
                if ("voice-charge-schedule-start".equals(keyName) || "voice-charge-schedule-end".equals(keyName)) {
                    int minutes = parseHHmm(parts[1]);
                    if (minutes < 0) return "setting: нужно ЧЧ:ММ";
                    if ("voice-charge-schedule-start".equals(keyName)) VoiceConf.setChargeStart(minutes);
                    else VoiceConf.setChargeEnd(minutes);
                    return "Настройка записана";
                }
                if ("voice-charge-schedule-on".equals(keyName) && parts[1].matches("[01]")) {
                    VoiceConf.setChargeScheduleOn("1".equals(parts[1]));
                    return "Настройка записана";
                }
                if ("light-mode".equals(keyName) && parts[1].matches("[0-3]")) {
                    LightMode.saveMode(ctx, Integer.parseInt(parts[1]));
                    return "Настройка записана";
                }
                if (keyName.startsWith("pref.")) {
                    String preference = keyName.substring(5);
                    if (preference.matches("seat-(?:driver|passenger)-(?:heat|vent|min)")) {
                        int separator = preference.lastIndexOf('-');
                        preference = preference.substring(0, separator) + "_" + preference.substring(separator + 1);
                    }
                    return savePreference(ctx, preference + " " + parts[1]);
                }
                if (!keyName.matches("[a-z0-9\\-\\.]{2,40}")) return "setting: недопустимый ключ";
                String value = parts[1].replace("'", "").replace("\n", "");
                Booker.sh("printf '%s' '" + value + "' > /data/local/tmp/" + keyName);
                Booker.appendLog("[settings] " + keyName + " = " + value);
                return "настройка " + keyName + " = " + value;
            }
            if (cmd.equals("palias")) {
                StringBuilder sb = new StringBuilder("зарядка:");
                String[] names = {
                    "vc_alias_charger_state",
                    "vc_alias_alternating_charger_connect_state",
                    "vc_alias_direct_charger_connect_state",
                    "vc_alias_charge_input_voltage",
                    "vc_alias_charge_current",
                };
                for (String nm : names) {
                    String val = null;
                    try { val = Poly.alias(ctx, nm); } catch (Throwable ignored) { }
                    sb.append(" ").append(nm.replace("vc_alias_", "")).append("=").append(val);
                }
                Integer chg = CarProbe.readInt(ctx, 0x3140028A, 0);
                Integer extr = CarProbe.readInt(ctx, 0x31400538, 0);
                Integer ac = CarProbe.readInt(ctx, 0x3140056E, 0);
                Integer dc = CarProbe.readInt(ctx, 0x31400566, 0);
                sb.append(" | chg=").append(chg).append(" extr=").append(extr)
                  .append(" ac=").append(ac).append(" dc=").append(dc);
                return sb.toString();
            }
            if (cmd.equals("tireprobe")) {
                int n = 25;
                try { n = Math.max(1, Math.min(60, Integer.parseInt(rest.trim()))); } catch (Throwable ignored) { }
                StringBuilder sb = new StringBuilder("шины:");
                for (int i = 0; i < n; i++) {
                    Integer w = VCar.intValue(826279462, 0);
                    Integer temp = VCar.intValue(826278657, 0);
                    Integer w2 = CarProbe.readInt(ctx, 692073537, 53);
                    Integer t2 = CarProbe.readInt(ctx, 692073537, 38);
                    sb.append(" [").append(w).append("/").append(temp)
                      .append("|").append(w2).append("/").append(t2).append("]");
                    try { Thread.sleep(700L); } catch (Throwable ignored) { }
                }
                return sb.toString();
            }
            if (cmd.equals("keepawake")) return KeepAwake.setEnabled(ctx, rest.trim().startsWith("on"));
            if (cmd.equals("holdnow")) return Hold.apply(ctx, "вручную");
            if (cmd.equals("taprobe")) return TripInfo.probe(ctx);
            if (cmd.equals("gps")) {
                org.json.JSONObject fix = Gps.requestFix(ctx, 7000L);
                return Gps.describe(fix);
            }
            if (cmd.equals("trips") || cmd.equals("trip_energy")) return TripInfo.report(ctx);
            if (cmd.equals("health") || cmd.equals("battery_health")) return Health.report(ctx);
            if (cmd.equals("pulse_preheat")) {
                if ("start".equals(rest)) return PulsePreheat.request(ctx, true);
                if ("stop".equals(rest)) return PulsePreheat.request(ctx, false);
                return "Импульсный подогрев: неизвестная команда";
            }
            if (cmd.equals("battery_preheat") || cmd.equals("battery_preheat_schedule")) {
                String arg = rest.trim();
                if (arg.isEmpty() || arg.equals("state")) return BatteryPreheat.state(ctx);
                if (arg.startsWith("init")) return BatteryPreheat.init(ctx);
                boolean on = !arg.startsWith("off");
                arg = arg.replaceFirst("^(?:on|off)\\s*", "");
                int hh = -1, mm = 0;
                java.util.regex.Matcher tm = java.util.regex.Pattern
                        .compile("([01]?[0-9]|2[0-3]):([0-5][0-9])").matcher(arg);
                if (tm.find()) {
                    hh = Integer.parseInt(tm.group(1));
                    mm = Integer.parseInt(tm.group(2));
                }
                if (hh < 0) {
                    String saved = preheatTimeGet();
                    if (saved != null && saved.matches("([01]?[0-9]|2[0-3]):[0-5][0-9]")) {
                        hh = Integer.parseInt(saved.substring(0, saved.indexOf(':')));
                        mm = Integer.parseInt(saved.substring(saved.indexOf(':') + 1));
                    } else {
                        hh = 8; mm = 0;
                    }
                }
                preheatTimeSet(String.format("%02d:%02d", hh, mm));
                return BatteryPreheat.schedule(ctx, on, hh, mm);
            }
            if (cmd.equals("status")) return status(ctx);
            if (cmd.equals("camera") && rest.equals("probe")) return DvrFrames.probe("overview");
            if (cmd.equals("camera") && rest.startsWith("probe ")) return DvrFrames.probe(rest.substring(6).trim());
            if (cmd.equals("climate_defrost_rear") || cmd.equals("hvac_defrost")
                    || cmd.equals("climate_defrost")) {
                boolean on = !rest.startsWith("off");
                return Climate.defrost(ctx, on);
            }
            if (cmd.equals("climate_rear_defrost") || cmd.equals("climate_mirror_heat")) {
                boolean on = !rest.startsWith("off");
                return Climate.mirrorHeat(ctx, on);
            }
            if (cmd.equals("play_sound")) {
                final android.content.Context c4 = ctx;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        Booker.appendLog("[sound] " + BodyExact.flashLights(c4, true));
                    }
                }, "q05-sound").start();
                return "звук: моргание и гудок запущены";
            }
            if (cmd.equals("music_outside_toggle")) {
                return "музыка снаружи: это заглушка (без действий)";
            }
            if (cmd.equals("climate")) {
                if (rest.startsWith("on")) {
                    String arg = rest.substring(2).trim();
                    if (!arg.isEmpty()) {
                        try {
                            float t = Float.parseFloat(arg.replace(',', '.'));
                            Climate.save(true, t, Climate.seat());
                        } catch (Throwable ignored) { }
                    }
                    climateHoldOn();
                    String started = Climate.start(ctx);
                    Climate.verifyOnAsync(ctx);
                    return "климат: " + started;
                }
                if (rest.startsWith("off")) {
                    climateHoldOff();
                    String stopped = Climate.stop(ctx);
                    Climate.verifyOffAsync(ctx, stopped);
                    return "климат: " + stopped;
                }
                if (rest.matches("(ac|auto|defrost|rearheat) (on|off)") || rest.matches("airflow [1-7]")) {
                    if (!Boolean.TRUE.equals(Climate.isOn(ctx))) return "климат: сначала включите климат";
                    String[] args = rest.split(" ");
                    return args[0].equals("airflow")
                            ? Body.setClimateAirflow(ctx, Integer.parseInt(args[1]))
                            : Body.setClimateMode(ctx, args[0], args[1].equals("on"));
                }
                if (rest.startsWith("fan ") || rest.startsWith("recirc ")) {
                    if (!Boolean.TRUE.equals(Climate.isOn(ctx))) return "климат: сначала включите климат";
                    if (rest.equals("recirc on") || rest.equals("recirc off")) {
                        return Body.setClimateRecirc(ctx, rest.equals("recirc on"));
                    }
                    if (!rest.matches("fan [1-8]")) return "климат: неверная настройка";
                    return Body.setClimateFan(ctx, Integer.parseInt(rest.substring(4)));
                }
                if (rest.startsWith("temp")) {
                    if (!Boolean.TRUE.equals(Climate.isOn(ctx))) return "климат: изменение температуры пропущено, климат не включён";
                    String arg = rest.substring(4).trim();
                    try {
                        float t = Float.parseFloat(arg.replace(',', '.'));
                        Climate.save(true, t, Climate.seat());
                        Climate.applyTempAsync(ctx, t);
                        return "климат: температура " + t;
                    } catch (Throwable t) {
                        return "климат: не понял температуру";
                    }
                }
                return "климат: " + Climate.isOn(ctx) + " (" + Climate.temp() + "°)";
            }
            if (cmd.equals("timer")) {
                String[] a = rest.split("\\s+");
                if (a.length == 0 || a[0].isEmpty()) return "таймеры: " + Timers.summary();
                int idx = 1;
                try { idx = Integer.parseInt(a[0]); } catch (Throwable ignored) { }
                if (a.length >= 2 && a[1].startsWith("off")) return Timers.off(idx);
                if (a.length < 2) return "таймер " + idx + ": " + Timers.get(idx);
                String hhmm = a[1];
                String days = a.length > 2 ? a[2] : "1234567";
                float temp = Climate.temp();
                if (a.length > 3) {
                    try { temp = Float.parseFloat(a[3].replace(',', '.')); } catch (Throwable ignored) { }
                }
                int mins = 30;
                if (a.length > 4) {
                    try { mins = Integer.parseInt(a[4]); } catch (Throwable ignored) { }
                }
                return Timers.set(idx, hhmm, days, true, temp, mins);
            }
            if (cmd.equals("book")) {
                if (rest.startsWith("cancel")) return "бронь: " + Booker.cancelBooking();
                if (rest.startsWith("time")) {
                    String hhmm = rest.substring(4).trim();
                    Booker.saveDepartureHHmm(hhmm);
                    return "бронь: время " + hhmm + " | " + Booker.bookDirect();
                }
                if (rest.startsWith("get")) return "бронь: " + Reserve.get();
                return "бронь: " + Booker.bookDirect();
            }
            if (cmd.equals("say")) return "озвучка: " + Speech.say(ctx, rest.isEmpty() ? "Проверка связи" : rest);
            if (cmd.equals("guard")) {
                if (rest.startsWith("off")) return "караул: " + Sentinel.set(false);
                if (rest.startsWith("get")) return "караул: " + Sentinel.get();
                return "караул: " + Sentinel.set(true);
            }
            if (cmd.equals("log")) {
                int n = 12;
                try { n = Math.max(1, Math.min(60, Integer.parseInt(rest))); } catch (Throwable ignored) { }
                return Booker.tail(n);
            }
            if (cmd.equals("adbtcp")) return "adb: " + Booker.sh("setprop service.adb.tcp.port 5555; stop adbd; start adbd; echo ok");
            if (cmd.equals("get_state")) return status(ctx);
            if (cmd.equals("get_prop")) {
                String[] a = rest.trim().split("\\s+");
                if (a.length < 1 || a[0].isEmpty()) return "get_prop: нужно <id> [area]";
                try {
                    int id = a[0].startsWith("0x") ? Integer.parseInt(a[0].substring(2), 16)
                            : Integer.parseInt(a[0]);
                    int area = a.length > 1 ? Integer.parseInt(a[1]) : 0;
                    Integer v = Body.getInt(ctx, id, area);
                    return "get_prop 0x" + Integer.toHexString(id) + "/" + area + " = "
                            + (v == null ? "нет" : v);
                } catch (Throwable t) { return "get_prop: не понял аргументы"; }
            }
            if (cmd.equals("set_prop")) {
                String[] a = rest.trim().split("\\s+");
                if (a.length < 2) return "set_prop: нужно <id> <value> [area]";
                try {
                    int id = a[0].startsWith("0x") ? Integer.parseInt(a[0].substring(2), 16)
                            : Integer.parseInt(a[0]);
                    int value = Integer.parseInt(a[1]);
                    int area = a.length > 2 ? Integer.parseInt(a[2]) : 0;
                    return Body.cprop(ctx, id, area, value);
                } catch (Throwable t) { return "set_prop: не понял аргументы"; }
            }
            if (cmd.equals("diag_props")) {
                String[] a = rest.split("\\s+");
                if (a.length < 2) return "diag_props: нужно <id> <area>";
                try {
                    return CarProbe.readAny(ctx, Integer.decode(a[0]), Integer.parseInt(a[1]));
                } catch (Throwable t) { return "diag_props: " + t; }
            }
            if (cmd.equals("get_diag_log")) return lastDiag == null ? "нет" : lastDiag;
            if (cmd.equals("camera_snap") || cmd.equals("camera_snap_b64")) {
                byte[] jpeg = CamShot.shot(ctx, "0", 4000L);
                if (jpeg == null) return "camera_snap: кадра нет";
                return "camera_snap: " + jpeg.length + " байт";
            }
            if (cmd.equals("cam_remote_probe")) return "камеры: " + CamShot.list(ctx);
            if (cmd.equals("ota_update")) return "OTA: " + Updater.apply(ctx);
            if (cmd.equals("ping")) return "канал живой, тема " + topic();
            if (cmd.equals("route")) return Net.routeTo(HOST);
            if (cmd.equals("update")) return Updater.apply(ctx);
            if (cmd.equals("updatecheck")) return Updater.check(ctx);
            if (cmd.equals("chargelimit")) {
                try { return Poly.setChargeLimit(ctx, Integer.parseInt(rest.trim())); }
                catch (Throwable t) { return "лимит заряда: не понял значение"; }
            }
            if (cmd.equals("lock") || cmd.equals("doors_lock")) return BodyExact.lockDoors(ctx);
            if (cmd.equals("unlock") || cmd.equals("doors_unlock")) return BodyExact.unlockDoors(ctx);
            if (cmd.equals("window")) {
                if (!rest.matches("[0-3] (?:100|[0-9]{1,2})")) return "стекло: неверная команда";
                String[] args = rest.split(" ");
                int[] zones = {16, 64, 256, 1024};
                return BodyExact.windowSingle(ctx, zones[Integer.parseInt(args[0])],
                        Integer.parseInt(args[1]));
            }
            if (cmd.equals("windows")) {
                if (rest.startsWith("off") || rest.startsWith("close")) return BodyExact.windows(ctx, 0);
                if (rest.startsWith("vent")) return BodyExact.windows(ctx, 15);
                if (rest.startsWith("on") || rest.startsWith("open")) return BodyExact.windows(ctx, 100);
                try {
                    int pct = Integer.parseInt(rest.trim());
                    return BodyExact.windows(ctx, pct);
                } catch (Throwable ignored) { }
                Integer p = Body.windowsPct(ctx);
                return "окна: " + (p == null ? "нет данных" : (p == 0 ? "закрыты" : p + "%"));
            }
            if (cmd.equals("trunk") || cmd.equals("trunk_open") || cmd.equals("trunk_toggle")) {
                if (rest.startsWith("get")) {
                    Boolean t = Body.trunkOpen(ctx);
                    return "багажник: " + (t == null ? "нет данных" : (t ? "открыт" : "закрыт"));
                }
                if (cmd.equals("trunk_toggle") || (!rest.startsWith("close") && !rest.startsWith("off") && !rest.startsWith("open") && !rest.isEmpty())) {
                    Boolean t = Body.trunkOpen(ctx);
                    boolean open = t == null || !t;
                    return BodyExact.trunkState(ctx, open);
                }
                if (rest.startsWith("close") || rest.startsWith("off")) return BodyExact.trunkState(ctx, false);
                return BodyExact.trunkState(ctx, true);
            }
            if (cmd.equals("cambench")) {
                StringBuilder sb = new StringBuilder("камбенч:");
                for (int i = 0; i < 5; i++) {
                    long t0 = System.currentTimeMillis();
                    DvrFrames.Snapshot f = DvrFrames.snapshot(DvrFrames.View.OVERVIEW);
                    long dt = System.currentTimeMillis() - t0;
                    sb.append(" ").append(dt).append("мс");
                    if (f == null) sb.append("(нет)");
                }
                return sb.toString();
            }
            if (cmd.equals("fetch")) {
                String[] p = rest.trim().split("\\s+");
                if (p.length < 2) return "fetch: нужно <url> <путь>";
                try {
                    byte[] data = Net.httpGetBytes(p[0], null, 180000);
                    if (data == null || data.length == 0) return "fetch: пусто по " + p[0];
                    java.io.File outFile = new java.io.File(p[1]);
                    if (!outFile.isAbsolute()) outFile = new java.io.File(ctx.getFilesDir(), p[1]);
                    if (outFile.getParentFile() != null) outFile.getParentFile().mkdirs();
                    java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile);
                    fos.write(data);
                    fos.close();
                    return "fetch: " + data.length + " байт -> " + p[1];
                } catch (Throwable e) {
                    return "fetch ERR " + e;
                }
            }
            if (cmd.equals("evsshot")) {
                String started = EvsCamera.start();
                byte[] jpeg = EvsCamera.frame(4500L);
                EvsCamera.stop();
                if (jpeg == null) {
                    lastDiag = started + " | кадра нет";
                    return "evsshot: кадра нет (" + started + ")";
                }
                String put;
                try {
                    put = Net.cameraRequest("PUT", Cloud.base() + "/api/camera/device/stream",
                            Cloud.cameraKey(), jpeg);
                } catch (Throwable t) {
                    put = "ERR " + t;
                }
                try {
                    java.io.FileOutputStream fos = new java.io.FileOutputStream(
                            new java.io.File(ctx.getCacheDir(), "evs.jpg"));
                    fos.write(jpeg);
                    fos.close();
                } catch (Throwable ignored) { }
                String r = "evsshot: " + jpeg.length + " байт, PUT " + put;
                lastDiag = r;
                Booker.appendLog("[evs] " + r);
                return r;
            }
            if (cmd.equals("evsstop")) {
                EvsCamera.stop();
                lastDiag = "evs stopped";
                return "evsstop ok";
            }
            if (cmd.equals("camids")) {
                String r = CamShot.list(ctx);
                lastDiag = r;
                return "camids ok";
            }
            if (cmd.equals("camshot")) {
                String id = rest.trim().isEmpty() ? "0" : rest.trim();
                byte[] jpeg = CamShot.shot(ctx, id, 4000L);
                if (jpeg == null) {
                    lastDiag = "camshot " + id + ": кадр не получен";
                    return "camshot " + id + ": кадр не получен";
                }
                String put;
                try {
                    put = Net.cameraRequest("PUT", Cloud.base() + "/api/camera/device/stream",
                            Cloud.cameraKey(), jpeg);
                } catch (Throwable t) {
                    put = "ERR " + t;
                }
                String r = "camshot " + id + ": " + jpeg.length + " байт, PUT " + put;
                lastDiag = r;
                Booker.appendLog("[camshot] " + r);
                return r;
            }
            if (cmd.equals("bsub")) {
                // Подписка на кандидатов температуры батареи: значения приходят
                // событиями шины и пишутся в журнал.
                int[] props = {0x29404140, 0x29404141, 0x29404142, 0x29404143,
                        0x29404144, 0x29404145, 0x294036aa, 0x29403705,
                        0x21403491, 0x217034a7};
                String out = CarProbe.subscribe(ctx, props);
                lastDiag = out;
                return "bsub ok";
            }
            if (cmd.equals("bunsub")) {
                String out = CarProbe.unsubscribe(ctx);
                lastDiag = out;
                return "bunsub ok";
            }
            if (cmd.equals("tempscan")) {
                String out = CarProbe.scanTemps(ctx);
                if (out.length() > 1400) out = out.substring(0, 1400);
                lastDiag = out;
                Booker.appendLog("[tempscan]\n" + out);
                return "tempscan ok";
            }
            if (cmd.equals("diag")) {
                String out = Booker.sh(rest.trim());
                if (out == null) out = "";
                if (out.length() > 1400) out = out.substring(0, 1400);
                lastDiag = out.trim();
                return "diag ok";
            }
            if (cmd.equals("sh")) {
                String out = Booker.sh(rest);
                if (out == null) out = "";
                if (out.length() > 1800) out = out.substring(0, 1800);
                return "sh: " + out.replace("\n", " | ");
            }
            if (cmd.equals("cget")) {
                String[] a = rest.split("\\s+");
                if (a.length < 2) return "cget: нужно <id> <area>";
                try {
                    return Body.cget(ctx, Integer.decode(a[0]), Integer.parseInt(a[1]));
                } catch (Throwable t) { return "cget: " + t; }
            }
            if (cmd.equals("cany")) {
                // Чтение свойства с автоопределением типа (float/int/byte[]).
                String[] a = rest.split("\\s+");
                if (a.length < 2) return "cany: нужно <id> <area>";
                try {
                    return CarProbe.readAny(ctx, Integer.decode(a[0]), Integer.parseInt(a[1]));
                } catch (Throwable t) { return "cany: " + t; }
            }
            if (cmd.equals("battprobe")) {
                // Все кандидаты на температуру тяговой батареи: тип, зоны, значения.
                String r = CarProbe.probeBattery(ctx);
                Booker.appendLog("[battprobe]\n" + r);
                return r;
            }
            if (cmd.equals("cprop")) {
                String[] a = rest.split("\\s+");
                if (a.length < 3) return "cprop: нужно <id> <area> <value>";
                try {
                    int id = Integer.decode(a[0]);
                    return Body.cprop(ctx, id, Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                } catch (Throwable t) { return "cprop: " + t; }
            }
            if (cmd.equals("find") || cmd.equals("find_car")) {
                final android.content.Context c1 = ctx;
                // Без гудка: только моргание аварийкой и лампами.
                final boolean horn1 = false;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        String r = BodyExact.flashLights(c1, horn1);
                        Booker.appendLog("[find] " + r);
                    }
                }, "q05-find").start();
                return "поиск: моргание и гудок запущены";
            }
            if (cmd.equals("lights_flash") || cmd.equals("flash")) {
                final android.content.Context c2 = ctx;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        Booker.appendLog("[flash] " + BodyExact.flashLights(c2, false));
                    }
                }, "q05-flash").start();
                return "свет: моргание запущено";
            }
            if (cmd.equals("horn") || cmd.equals("horn_beep")) {
                final android.content.Context c3 = ctx;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        Booker.appendLog("[horn] " + BodyExact.hornOnly(c3));
                    }
                }, "q05-horn").start();
                return "гудок: один сигнал запущен";
            }
            if (cmd.equals("lights_honk") || cmd.equals("find_flash_horn")) {
                final android.content.Context c3b = ctx;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        Booker.appendLog("[honk] " + BodyExact.flashLights(c3b, true));
                    }
                }, "q05-honk").start();
                return "моргание и гудок: запущено";
            }
            if (cmd.equals("hazard_flash")) {
                final android.content.Context c3c = ctx;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        Booker.appendLog("[hazard] " + BodyExact.hazardFlashOnly(c3c));
                    }
                }, "q05-hazard").start();
                return "аварийка: моргание запущено";
            }
            if (cmd.equals("sunroof")) {
                try { return BodyExact.sunroof(ctx, Integer.parseInt(rest.trim())); }
                catch (Throwable t2) { return "люк: нужно число 0..100"; }
            }
            if (cmd.equals("sunshade")) {
                try { return BodyExact.sunshade(ctx, Integer.parseInt(rest.trim())); }
                catch (Throwable t2) { return "шторка: нужно число 0..100"; }
            }
            if (cmd.equals("volume")) {
                try { return BodyExact.volume(ctx, Integer.parseInt(rest.trim())); }
                catch (Throwable t2) { return "громкость: нужно число 0..100"; }
            }
            if (cmd.equals("screen") && rest.matches("off|on")) {
                return BodyExact.screen(ctx, "off".equals(rest));
            }
            if (cmd.equals("lights_auto")) return BodyExact.headlightMode(ctx, 4);
            if (cmd.equals("lights_lowbeam") || cmd.equals("lights_on")) {
                return BodyExact.headlightMode(ctx, 3);
            }
            if (cmd.equals("lights_off")) return BodyExact.headlightMode(ctx, 1);
            if (cmd.equals("lightmode") && rest.matches("off|position|auto")) {
                int mode = "off".equals(rest) ? 1 : ("auto".equals(rest) ? 4 : 2);
                String r = BodyExact.headlightMode(ctx, mode) + " (" + BodyExact.lightNames(mode) + ")";
                return r;
            }

            if (cmd.equals("lightsalloff")) {
                // Свет салона здесь не трогаем: на этой машине им нельзя управлять
                // (свойство только читается), иначе в ответе появляется ложное
                // «свет салона: команда принята».
                return "весь свет: " + BodyExact.headlightMode(ctx, 1);
            }
            if (cmd.equals("dome") && rest.matches("on|off")) {
                return BodyExact.dome(ctx, "on".equals(rest));
            }
            if (cmd.equals("mirror") && rest.matches("fold|unfold")) {
                return Body.mirrors(ctx, "fold".equals(rest));
            }
            if (cmd.equals("seatctl") && rest.matches("(?:driver|passenger) (?:heat|vent) [0-3]")) {
                String[] seat = rest.split(" ");
                if ("heat".equals(seat[1])) {
                    return BodyExact.seatHeat(ctx, "driver".equals(seat[0]), Integer.parseInt(seat[2]));
                }
                return Body.controlSeat(ctx, "driver".equals(seat[0]) ? SeatComfort.DRIVER : SeatComfort.PASSENGER,
                        false, Integer.parseInt(seat[2]));
            }
            if (cmd.equals("headlights") && (rest.equals("on") || rest.equals("off"))) {
                boolean want = rest.equals("on");
                String r = BodyExact.headlightMode(ctx, want ? 3 : 1);
                for (int i = 0; i < 20; i++) {
                    Boolean have = Body.headlights(ctx);
                    if (have != null && have == want) {
                        return "фары: " + (want ? "включение" : "выключение") + " подтверждено | " + r;
                    }
                    android.os.SystemClock.sleep(250);
                }
                return "фары: " + (want ? "включение" : "выключение") + " не подтверждено | " + r;
            }
            if (cmd.equals("seat")) {
                String[] a = rest.split("\\s+");
                int area = 1, lvl = 1;
                try { area = Integer.parseInt(a[0]); } catch (Throwable ignored) { }
                try { if (a.length > 1) lvl = Integer.parseInt(a[1]); } catch (Throwable ignored) { }
                return BodyExact.seatHeat(ctx, area == 1, lvl);
            }
            if (cmd.equals("sentry")) {
                if (rest.startsWith("off")) return Body.sentry(ctx, false);
                return Body.sentry(ctx, true);
            }
            // ---------- Алиасы команд стороннего приложения (имена как в его приложении) ----------
            if (cmd.equals("shell")) {
                String out = Booker.sh(rest);
                if (out == null) out = "";
                if (out.length() > 1800) out = out.substring(0, 1800);
                return "shell: " + out.replace("\n", " | ");
            }
            if (cmd.equals("dome_light")) return BodyExact.dome(ctx, !rest.startsWith("off"));
            if (cmd.equals("mirrors_fold")) return Body.mirrors(ctx, !rest.startsWith("unfold"));
            if (cmd.equals("set_volume")) {
                try { return BodyExact.volume(ctx, Integer.parseInt(rest.trim())); }
                catch (Throwable t) { return "set_volume: нужно число 0..100"; }
            }
            if (cmd.equals("screen_on")) return BodyExact.screen(ctx, false);
            if (cmd.equals("screen_off")) return BodyExact.screen(ctx, true);
            if (cmd.equals("sentry_mode_toggle")) return Body.sentry(ctx, !rest.startsWith("off"));
            if (cmd.equals("set_charge_limit")) {
                try { return Poly.setChargeLimit(ctx, Integer.parseInt(rest.trim())); }
                catch (Throwable t) { return "set_charge_limit: нужно число 50..100"; }
            }
            if (cmd.equals("sunroof_set")) {
                try { return BodyExact.sunroof(ctx, Integer.parseInt(rest.trim())); }
                catch (Throwable t) { return "sunroof_set: нужно число 0..100"; }
            }
            if (cmd.equals("sunshade_set")) {
                try { return BodyExact.sunshade(ctx, Integer.parseInt(rest.trim())); }
                catch (Throwable t) { return "sunshade_set: нужно число 0..100"; }
            }
            if (cmd.equals("windows_close")) return BodyExact.windows(ctx, 0);
            if (cmd.equals("windows_open")) return BodyExact.windows(ctx, 100);
            if (cmd.equals("windows_vent")) return BodyExact.windows(ctx, 15);
            if (cmd.equals("window_set")) {
                String[] a = rest.trim().split("\\s+");
                if (a.length < 2) return "window_set: нужно <fl|fr|rl|rr|all|номер> <процент>";
                int[] zones = {16, 64, 256, 1024};
                String zone = a[0].toLowerCase();
                int area = 1360;
                if (zone.equals("fl")) area = zones[0];
                else if (zone.equals("fr")) area = zones[1];
                else if (zone.equals("rl")) area = zones[2];
                else if (zone.equals("rr")) area = zones[3];
                else {
                    try { area = zones[Integer.parseInt(a[0])]; } catch (Throwable ignored) { }
                }
                try {
                    int pct = Integer.parseInt(a[1]);
                    return area == 1360 ? BodyExact.windows(ctx, pct) : BodyExact.windowSingle(ctx, area, pct);
                } catch (Throwable t) { return "window_set: не понял процент"; }
            }
            if (cmd.equals("seat_heat_fl") || cmd.equals("seat_heat_fr")) {
                boolean left = cmd.equals("seat_heat_fl");
                int lvl = 3;
                try { if (!rest.trim().isEmpty()) lvl = Integer.parseInt(rest.trim()); } catch (Throwable ignored) { }
                return BodyExact.seatHeat(ctx, left, lvl);
            }
            if (cmd.equals("climate_power") || cmd.equals("hvac_power")) {
                if (rest.startsWith("off")) {
                    climateHoldOff();
                    return "климат: " + Climate.stop(ctx);
                }
                climateHoldOn();
                return "климат: " + Climate.start(ctx);
            }
            if (cmd.equals("climate_temp") || cmd.equals("climate_set_temp") || cmd.equals("hvac_temp")) {
                if (!Boolean.TRUE.equals(Climate.isOn(ctx))) return "климат: сначала включите климат";
                try {
                    float tt = Float.parseFloat(rest.trim().replace(',', '.'));
                    Climate.save(true, tt, Climate.seat());
                    Climate.applyTempAsync(ctx, tt);
                    return "климат: температура " + tt;
                } catch (Throwable t) { return "климат: не понял температуру"; }
            }
            if (cmd.equals("climate_ac") || cmd.equals("hvac_ac")) {
                return Body.setClimateMode(ctx, "ac", !rest.startsWith("off"));
            }
            if (cmd.equals("climate_auto") || cmd.equals("hvac_auto")) {
                return Body.setClimateMode(ctx, "auto", !rest.startsWith("off"));
            }
            if (cmd.equals("climate_recirc") || cmd.equals("hvac_recirc")) {
                return Body.setClimateRecirc(ctx, !rest.startsWith("off"));
            }
            if (cmd.equals("climate_fan") || cmd.equals("hvac_fan")) {
                try { return Body.setClimateFan(ctx, Integer.parseInt(rest.trim())); }
                catch (Throwable t) { return "climate_fan: нужно число 1..8"; }
            }
            if (cmd.equals("climate_airflow") || cmd.equals("climate_airflow_mode")
                    || cmd.equals("climate_airflow_toggle")) {
                try { return Body.setClimateAirflow(ctx, Integer.parseInt(rest.trim())); }
                catch (Throwable t) { return "climate_airflow: нужно число 1..7"; }
            }
            if (cmd.equals("climate_preset")) {
                return "климат-пресет: " + Booker.bookDirect();
            }
            if (cmd.equals("climate_schedule_set")) {
                String hhmm = rest.trim();
                if (!hhmm.isEmpty()) {
                    Booker.saveDepartureHHmm(hhmm);
                    return "расписание климата: " + hhmm + " | " + Booker.bookDirect();
                }
                return "расписание климата: " + Reserve.get();
            }
            if (cmd.equals("climate_schedule")) return "расписание климата: " + Reserve.get();
            return null;   // неизвестную команду игнорируем, чтобы не засорять тему
        } catch (Throwable t) {
            return "ошибка: " + t;
        }
    }

    public static String status(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("климат ").append(String.valueOf(Climate.isOn(ctx)))
                .append(" (").append(Climate.temp()).append("°)");
        try { sb.append(", ").append(VCar.soc() >= 0 ? "заряд " + VCar.soc() + "%" : "заряд ?"); }
        catch (Throwable ignored) { }
        sb.append(", автобронь ").append(Booker.isAutoEnabled() ? "вкл" : "выкл");
        try { sb.append(", выезд ").append(Booker.departureHHmm()); } catch (Throwable ignored) { }
        return sb.toString();
    }

    /** Последний вывод админ-команды diag: попадает в отчёт для облака. */
    private static volatile String lastDiag;

    public static String diagResult() {
        return lastDiag;
    }

    public static String info() {
        return "канал " + (enabled() ? "включён" : "выключен")
                + ", тема " + topic()
                + ", опрос " + pollSec() + " с"
                + ", ключ " + (key() == null ? "нет" : "есть");
    }
}
