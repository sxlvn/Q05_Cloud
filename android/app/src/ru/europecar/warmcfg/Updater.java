package ru.q05cloud.app;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.security.MessageDigest;

import ru.europecar.warmcfg.ota.OtaApk;
import ru.europecar.warmcfg.ota.OtaException;
import ru.europecar.warmcfg.ota.OtaManifest;
import ru.europecar.warmcfg.ota.OtaPolicy;
import ru.europecar.warmcfg.ota.OtaStateStore;
import ru.europecar.warmcfg.ota.OtaTrust;

/**
 * Обновление приложения без компьютера.
 *
 * Единственный путь — подписанный манифест /api/ota/manifest. Старый
 * /api/version и установка без манифеста не используются: при любой ошибке
 * проверка завершается отказом, а не откатом на неподписанный механизм.
 */
public final class Updater {
    private static final String MANIFEST_PATH = "/api/ota/manifest";
    private static final String APK_PATH = "/warmcfg.apk";
    private static final String CHANNEL = "beta";
    private static final int DOWNLOAD_ATTEMPTS = 2;
    private static final String PENDING = "/data/local/tmp/update-pending";

    private Updater() { }

    public static int currentVersion(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String get(String path) throws Exception {
        String base = Cloud.base();
        if (base == null || base.isEmpty()) throw new Exception("облако не настроено");
        return Net.httpGet(base + path, Cloud.token(), 30000);
    }

    private static OtaManifest verifiedManifest(Context ctx) throws Exception {
        String raw = get(MANIFEST_PATH);
        OtaStateStore.State state = new OtaStateStore(ctx).read();
        OtaManifest m = OtaManifest.parse(raw, OtaTrust.load(ctx));
        OtaPolicy.validate(m, ctx.getPackageName(), CHANNEL, System.currentTimeMillis() / 1000L,
                android.os.Build.VERSION.SDK_INT, OtaApk.installedVersionCode(ctx),
                OtaApk.installedSignerSha256(ctx), state.versionCode, state.rollbackIndex);
        return m;
    }

    /** Проверить наличие обновления. Не скачивает и не устанавливает APK. */
    public static String check(Context ctx) {
        try {
            OtaManifest m = verifiedManifest(ctx);
            int cur = currentVersion(ctx);
            if (m.versionCode <= cur) return "обновление не нужно (у нас " + cur + ")";
            return "доступно " + m.versionCode + " (у нас " + cur + ")";
        } catch (Throwable t) {
            Booker.appendLog("[update] манифест отклонён: " + t.getMessage());
            return "проверка не удалась: " + t.getMessage();
        }
    }

    /** Скачать и установить обновление только по проверенному манифесту. */
    public static String apply(Context ctx) {
        if (!Boolean.TRUE.equals(Body.ignitionOn(ctx))) {
            Booker.sh("echo 1 > " + PENDING + " 2>/dev/null");
            return "обновление отложено до включения зажигания";
        }
        Booker.sh("rm -f " + PENDING + " 2>/dev/null");
        android.os.PowerManager.WakeLock lock = null;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                lock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "q05:update");
                lock.acquire(15 * 60 * 1000L);
            }
        } catch (Throwable ignored) { }
        try {
            OtaManifest m;
            try {
                m = verifiedManifest(ctx);
            } catch (Throwable t) {
                Booker.appendLog("[update] отказ: " + t.getMessage());
                return "обновление отклонено: " + t.getMessage();
            }
            int cur = currentVersion(ctx);
            if (m.versionCode <= cur) return "обновление не нужно (у нас " + cur + ")";

            File apk = new File(ctx.getFilesDir(), "update.apk");
            byte[] data = download(ctx);
            if (data == null) {
                Booker.sh("echo 1 > " + PENDING + " 2>/dev/null");
                return "скачать обновление не удалось, повторю при следующем пробуждении";
            }
            if (data.length != m.apkSize) {
                Booker.appendLog("[update] размер не совпал: " + data.length + " != " + m.apkSize);
                return "обновление отклонено: размер APK";
            }
            if (!m.apkSha256.equalsIgnoreCase(sha256(data))) {
                Booker.appendLog("[update] SHA-256 не совпал");
                return "обновление отклонено: SHA-256 APK";
            }
            try (FileOutputStream fos = new FileOutputStream(apk)) {
                fos.write(data);
            }

            OtaApk.Info info = OtaApk.inspect(ctx, apk);
            if (!m.packageName.equals(info.packageName) || info.versionCode != m.versionCode) {
                return "обновление отклонено: package/version APK";
            }
            if (!m.apkSignerSha256.equalsIgnoreCase(info.signerSha256)
                    || !info.signerSha256.equalsIgnoreCase(OtaApk.installedSignerSha256(ctx))) {
                return "обновление отклонено: сертификат APK";
            }
            if (info.size != m.apkSize) return "обновление отклонено: размер файла APK";

            String result = install(apk.getAbsolutePath());
            Booker.appendLog("[update] " + cur + " -> " + m.versionCode + ": " + result);
            if (result != null && result.contains("Success")) {
                long installed = OtaApk.installedVersionCode(ctx);
                if (installed != m.versionCode) {
                    return "установка не подтверждена: версия " + installed;
                }
                String signer = OtaApk.installedSignerSha256(ctx);
                if (!m.apkSignerSha256.equalsIgnoreCase(signer)) {
                    return "установка не подтверждена: сертификат";
                }
                boolean saved = new OtaStateStore(ctx).write(m.versionCode, m.rollbackIndex);
                if (!saved) Booker.appendLog("[update] не удалось сохранить rollback state");
                Booker.sh("(sleep 2; am start-foreground-service -n ru.q05cloud.app/.RemoteService) "
                        + ">/dev/null 2>&1 &");
                return "обновлено до " + m.versionCode;
            }
            return "установка не удалась: " + (result == null ? "установщик не ответил" : result);
        } catch (Throwable t) {
            Booker.appendLog("[update] ERR " + t);
            return "обновление не удалось: " + t;
        } finally {
            if (lock != null && lock.isHeld()) {
                try { lock.release(); } catch (Throwable ignored) { }
            }
        }
    }

    public static boolean pending(Context ctx) {
        try {
            return new File(PENDING).exists();
        } catch (Throwable t) {
            return false;
        }
    }

    private static byte[] download(Context ctx) {
        String base = Cloud.base();
        if (base == null || base.isEmpty()) return null;
        for (int attempt = 1; attempt <= DOWNLOAD_ATTEMPTS; attempt++) {
            try {
                byte[] data = Net.httpGetBytes(base + APK_PATH, Cloud.token(), 90000);
                if (data != null && data.length >= OtaPolicy.MIN_APK_BYTES
                        && data.length <= OtaPolicy.MAX_APK_BYTES) return data;
                Booker.appendLog("[update] попытка " + attempt + ": недопустимый размер "
                        + (data == null ? 0 : data.length));
            } catch (Throwable t) {
                Booker.appendLog("[update] попытка " + attempt + ": " + t);
            }
            try { Thread.sleep(3000L); } catch (Throwable ignored) { }
        }
        return null;
    }

    private static String sha256(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String install(String apkPath) {
        Process process = null;
        try {
            process = Runtime.getRuntime().exec(new String[]{"su", "-c",
                    "pm install -r " + apkPath.replace("'", "") + " 2>&1"});
            final StringBuilder out = new StringBuilder();
            final Process p = process;
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        java.io.BufferedReader r = new java.io.BufferedReader(
                                new java.io.InputStreamReader(p.getInputStream()));
                        String line;
                        while ((line = r.readLine()) != null) out.append(line).append('\n');
                        r.close();
                    } catch (Throwable ignored) { }
                }
            });
            reader.setDaemon(true);
            reader.start();
            reader.join(120000L);
            if (reader.isAlive()) {
                process.destroy();
                return "таймаут установки";
            }
            try { process.waitFor(); } catch (Throwable ignored) { }
            return out.toString().trim();
        } catch (Throwable t) {
            return "ошибка install: " + t;
        } finally {
            if (process != null) {
                try { process.destroy(); } catch (Throwable ignored) { }
            }
        }
    }
}
