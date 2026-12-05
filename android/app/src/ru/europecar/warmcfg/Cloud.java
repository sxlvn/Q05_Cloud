package ru.q05cloud.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Транспорт через своё облако (server/cloud.py) вместо публичного ntfy.
 *
 * Зачем: у ntfy.sh бесплатный дневной лимит сообщений, в который мы уже
 * упёрлись (429 daily quota). Своё облако лимитов не имеет и даёт очередь:
 * команда лежит на сервере, пока машина спит, и уходит, когда она проснётся.
 *
 * Конфиг (тот же /data/local/tmp/remote-conf):
 *   cloud=http://192.168.1.86:8787
 *   cloudtoken=<your-device-token>
 */
public final class Cloud {

    private Cloud() { }

    public static String base() {
        String v = conf("cloud");
        return v == null ? "" : v.trim();
    }

    public static String token() {
        String v = conf("cloudtoken");
        return v == null || v.trim().isEmpty() ? "" : v.trim();
    }

    public static boolean enabled() {
        return !base().isEmpty();
    }

    /** Забрать команду из очереди (длинный опрос). null — команд нет. */
    public static String poll(int waitSec) {
        org.json.JSONObject item = pollCommand(waitSec);
        return item == null ? null : item.optString("cmd");
    }

    static org.json.JSONObject pollCommand(int waitSec) {
        try {
            String url = base() + "/api/poll?wait=" + waitSec;
            String body = Net.httpGet(url, token(), waitSec * 1000 + 8000);
            if (body == null || body.trim().isEmpty()) return null;
            org.json.JSONObject o = new org.json.JSONObject(body);
            return o.optString("cmd", "").isEmpty() ? null : o;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Отправить состояние/ответ в облако. */

    /** SHA-256 сертификата подписи APK (hex, нижний регистр). */
    public static String certHash(android.content.Context ctx) {
        try {
            android.content.pm.PackageInfo info = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), android.content.pm.PackageManager.GET_SIGNATURES);
            android.content.pm.Signature[] sigs = info.signatures;
            if (sigs == null || sigs.length == 0) return "";
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(sigs[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (byte x : digest) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    public static String report(String json) {
        try {
            return Net.httpPost(base() + "/api/status", token(), json, 10000);
        } catch (Throwable t) {
            return "ERR " + t.getMessage();
        }
    }

    /** Период импульса пробуждения в минутах; 0 — выключено. */
    /** Писать ли CAN-свойства в режиме удержания (keepcan=1).
     *  По умолчанию выключено: эти свойства могут задевать климат. */
    public static boolean keepCanProps() {
        String v = conf("keepcan");
        if (v == null || v.trim().isEmpty()) return true;   // как у стороннего приложения: держим CAN
        return !"0".equals(v.trim());
    }

    /** Порог защиты батареи: ниже этого заряда не будим машину без нужды. */
    public static int socGuard() {
        String v = conf("socguard");
        if (v == null || v.trim().isEmpty()) return 15;
        try {
            return Math.max(0, Math.min(60, Integer.parseInt(v.trim())));
        } catch (Throwable t) {
            return 15;
        }
    }

    public static int pulseMinutes() {
        String v = conf("pulse");
        if (v == null || v.trim().isEmpty()) return 5;
        try {
            return Math.max(0, Math.min(60, Integer.parseInt(v.trim())));
        } catch (Throwable t) {
            return 5;
        }
    }

    static String cameraKey() {
        return conf("camerakey");
    }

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
        String all = Booker.sh("cat " + Remote.CONF + " 2>/dev/null");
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
}
