package ru.europecar.warmcfg.ota;

/** Проверки политики обновления. Отдельно от Android, чтобы тестировать на JVM. */
public final class OtaPolicy {
    public static final long MIN_APK_BYTES = 200L * 1024L;
    public static final long MAX_APK_BYTES = 200L * 1024L * 1024L;
    public static final long MAX_MANIFEST_LIFETIME = 180L * 24L * 3600L;
    public static final long CLOCK_SKEW = 300L;

    private OtaPolicy() { }

    public static void validate(OtaManifest m, String expectedPackage, String expectedChannel,
                                long nowSec, int sdkInt, long installedVersionCode,
                                String installedSignerSha256, long storedVersionCode,
                                long storedRollbackIndex) throws OtaException {
        if (m == null) throw new OtaException("манифест отсутствует");
        if (!expectedPackage.equals(m.packageName)) throw new OtaException("другой package");
        if (!expectedChannel.equals(m.channel)) throw new OtaException("другой канал обновления");
        if (!m.apkSha256.matches("[a-f0-9]{64}")) throw new OtaException("некорректный SHA-256 APK");
        if (!m.apkSignerSha256.matches("[a-f0-9]{64}")) throw new OtaException("некорректный сертификат APK");
        if (m.apkSize < MIN_APK_BYTES || m.apkSize > MAX_APK_BYTES) throw new OtaException("недопустимый размер APK");
        if (m.minSdk < 1 || m.minSdk > sdkInt) throw new OtaException("APK требует другую версию Android");
        if (m.versionCode < 1 || m.rollbackIndex < 1) throw new OtaException("некорректная версия");
        if (m.rollbackIndex < m.versionCode) throw new OtaException("rollbackIndex меньше versionCode");

        long floor = Math.max(installedVersionCode, storedVersionCode);
        if (m.versionCode <= floor) throw new OtaException("версия не выше установленной/сохранённой");
        if (m.rollbackIndex <= storedRollbackIndex) throw new OtaException("rollbackIndex не выше сохранённого");
        if (installedSignerSha256 == null || !installedSignerSha256.equalsIgnoreCase(m.apkSignerSha256)) {
            throw new OtaException("сертификат APK не совпадает с установленным");
        }

        if (m.issuedAt > nowSec + CLOCK_SKEW) throw new OtaException("манифест выпущен в будущем");
        if (m.expiresAt < nowSec) throw new OtaException("срок действия манифеста истёк");
        if (m.expiresAt <= m.issuedAt) throw new OtaException("некорректный срок действия");
        if (m.expiresAt - m.issuedAt > MAX_MANIFEST_LIFETIME) throw new OtaException("слишком долгий срок действия");
    }
}
