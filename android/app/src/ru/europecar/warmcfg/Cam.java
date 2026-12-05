package ru.q05cloud.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Камеры: привязка по физическому действию на экране ГУ.
 *
 * PIN не используется намеренно: подтверждением служит само нажатие на экране
 * автомобиля. Приложение забирает ключ устройства с нашего облака по обычному
 * токену ГУ и сохраняет его в настройках и в конфиге, откуда его читает
 * Cloud.cameraKey(). Отключение стирает ключ, после чего CameraClient молчит.
 */
final class Cam {

    private static final String PREF = "q05cam";
    private static final String K_KEY = "key";
    private static final String K_ALLOWED = "allowed";

    private Cam() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static boolean allowed(Context c) {
        return prefs(c).getBoolean(K_ALLOWED, false) && !key(c).isEmpty();
    }

    static String key(Context c) {
        String k = prefs(c).getString(K_KEY, "");
        return k == null ? "" : k.trim();
    }

    /** Единый ключ камер: конфиг облака, иначе prefs. */
    static String cameraKey(Context c) {
        String cloud = Cloud.cameraKey();
        if (cloud != null && cloud.matches("[A-Za-z0-9_-]{32,128}")) return cloud.trim();
        return key(c);
    }

    /** Скачать ключ устройства с облака и включить камеры. Возвращает текст для интерфейса. */
    static String pair(Context c) {
        try {
            String base = Cloud.base();
            if (!base.startsWith("https://")) return "не настроен адрес облака";
            String body = Net.httpGet(base + "/api/camera/device/key", Cloud.token(), 15000);
            if (body == null || body.trim().isEmpty()) return "облако не ответило";
            String k = new org.json.JSONObject(body).optString("key", "");
            if (!k.matches("[A-Za-z0-9_-]{32,128}")) return "ключ не получен";
            prefs(c).edit().putString(K_KEY, k).putBoolean(K_ALLOWED, true).apply();
            writeConf(k);
            try { CameraHttpServer.start(c); } catch (Throwable ignored) { }
            Booker.appendLog("[камеры] привязаны, ключ сохранён");
            return "камеры включены";
        } catch (Throwable t) {
            Booker.appendLog("[камеры] привязка ERR " + t);
            return "не удалось: " + t.getClass().getSimpleName();
        }
    }

    /** Забыть ключ и выключить камеры. */
    static String forget(Context c) {
        prefs(c).edit().remove(K_KEY).putBoolean(K_ALLOWED, false).apply();
        writeConf("");
        try { CameraHttpServer.stop(); } catch (Throwable ignored) { }
        Booker.appendLog("[камеры] доступ отключён");
        return "камеры выключены";
    }

    /** Ключ нужен ещё и Cloud.cameraKey(), а он читает конфиг через root. */
    private static void writeConf(String key) {
        String conf = Remote.CONF;
        if (key == null || key.isEmpty()) {
            Booker.sh("sed -i '/^camerakey=/d' " + conf + " 2>/dev/null");
        } else {
            Booker.sh("sed -i '/^camerakey=/d' " + conf + " 2>/dev/null; "
                    + "echo 'camerakey=" + key + "' >> " + conf + "; chmod 644 " + conf);
        }
    }
}
