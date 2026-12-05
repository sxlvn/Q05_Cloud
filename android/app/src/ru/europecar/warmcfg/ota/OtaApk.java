package ru.europecar.warmcfg.ota;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;

/** Разбор APK и сертификата установленного приложения. */
public final class OtaApk {
    public static final class Info {
        public final String packageName;
        public final long versionCode;
        public final String signerSha256;
        public final long size;
        Info(String p, long v, String s, long z) {
            packageName = p; versionCode = v; signerSha256 = s; size = z;
        }
    }

    private OtaApk() { }

    public static long installedVersionCode(Context ctx) throws OtaException {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            throw new OtaException("не удалось прочитать установленную версию");
        }
    }

    public static String installedSignerSha256(Context ctx) throws OtaException {
        try {
            PackageInfo info = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNATURES);
            return signerSha256(info);
        } catch (Throwable t) {
            throw new OtaException("не удалось прочитать подпись установленного приложения");
        }
    }

    public static Info inspect(Context ctx, File apk) throws OtaException {
        try {
            PackageInfo info = ctx.getPackageManager()
                    .getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES);
            if (info == null) throw new OtaException("APK не разбирается");
            return new Info(info.packageName, info.versionCode, signerSha256(info), apk.length());
        } catch (OtaException e) {
            throw e;
        } catch (Throwable t) {
            throw new OtaException("APK не разбирается: " + t.getMessage());
        }
    }

    public static String sha256(File file) throws OtaException {
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return hex(md.digest());
        } catch (Throwable t) {
            throw new OtaException("не удалось посчитать SHA-256 APK");
        }
    }

    private static String signerSha256(PackageInfo info) throws OtaException {
        if (info == null || info.signatures == null || info.signatures.length == 0) {
            throw new OtaException("APK без подписи");
        }
        Signature s = info.signatures[0];
        if (s == null) throw new OtaException("APK без подписи");
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()));
        } catch (Throwable t) {
            throw new OtaException("не удалось посчитать сертификат");
        }
    }

    private static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
