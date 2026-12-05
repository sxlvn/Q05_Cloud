package ru.europecar.warmcfg.ota;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** Автономные проверки OtaManifest/OtaPolicy без Android. */
public final class OtaVerifierTest {
    private static int pass;
    private static int fail;
    private static final long NOW = 1_800_000_000L;
    private static final String PKG = "ru.q05cloud.app";
    private static final String CH = "beta";
    private static final String SIGNER = hex('a', 64);
    private static final String SHA = hex('b', 64);
    private static Map<String, PublicKey> KEYS;

    public static int run() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(256);
        KeyPair kp = g.generateKeyPair();
        Map<String, PublicKey> keys = new LinkedHashMap<>();
        keys.put("fixture-1", kp.getPublic());
        KEYS = keys;

        OtaManifest good = manifest(kp.getPrivate(), "fixture-1", PKG, CH, 430, 430, NOW - 10, NOW + 3600, SIGNER, SHA, 300000);
        OtaPolicy.validate(good, PKG, CH, NOW, 30, 427, SIGNER, 0, 0);
        ok("valid manifest accepted");

        expectReject("wrong package", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 431, NOW - 10, NOW + 3600, SIGNER, SHA, 300000), keys, PKG + ".x", CH, NOW, 427, SIGNER, 0, 0);
        expectReject("wrong channel", manifest(kp.getPrivate(), "fixture-1", PKG, "stable", 431, 431, NOW - 10, NOW + 3600, SIGNER, SHA, 300000), keys, PKG, CH, NOW, 427, SIGNER, 0, 0);
        expectReject("expired", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 431, NOW - 5000, NOW - 1, SIGNER, SHA, 300000), keys, PKG, CH, NOW, 427, SIGNER, 0, 0);
        expectReject("future issued", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 431, NOW + 1000, NOW + 3600, SIGNER, SHA, 300000), keys, PKG, CH, NOW, 427, SIGNER, 0, 0);
        expectReject("version not newer", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 427, 427, NOW - 10, NOW + 3600, SIGNER, SHA, 300000), keys, PKG, CH, NOW, 427, SIGNER, 0, 0);
        expectReject("rollback lower", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 430, NOW - 10, NOW + 3600, SIGNER, SHA, 300000), keys, PKG, CH, NOW, 427, SIGNER, 0, 0);
        expectReject("stored version restored high", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 430, 430, NOW - 10, NOW + 3600, SIGNER, SHA, 300000), keys, PKG, CH, NOW, 430, SIGNER, 0, 0);
        expectReject("stored rollback", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 431, NOW - 10, NOW + 3600, SIGNER, SHA, 300000), keys, PKG, CH, NOW, 430, SIGNER, 0, 500);
        expectReject("wrong signer", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 431, NOW - 10, NOW + 3600, hex('c', 64), SHA, 300000), keys, PKG, CH, NOW, 427, SIGNER, 0, 0);
        expectReject("small apk", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 431, NOW - 10, NOW + 3600, SIGNER, SHA, 1000), keys, PKG, CH, NOW, 427, SIGNER, 0, 0);

        String env = envelope(kp.getPrivate(), payload("fixture-1", PKG, CH, 431, 431, NOW - 10, NOW + 3600, SIGNER, SHA, 300000));
        String tampered = env.replace("payload=", "payload=X");
        rejectRaw("tampered envelope", tampered, keys);
        String wrongKey = envelope(kp.getPrivate(), payload("wrong-id", PKG, CH, 431, 431, NOW - 10, NOW + 3600, SIGNER, SHA, 300000));
        rejectRaw("unknown keyId", wrongKey, keys);
        rejectRaw("bad sha format", envelope(kp.getPrivate(), payload("fixture-1", PKG, CH, 431, 431, NOW - 10, NOW + 3600, SIGNER, "xyz", 300000)), keys);
        expectReject("too large apk", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 431, NOW - 10, NOW + 3600, SIGNER, SHA, 300L * 1024L * 1024L), keys, PKG, CH, NOW, 427, SIGNER, 0, 0);
        expectReject("too long lifetime", manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 431, NOW - 10, NOW + 200L * 24L * 3600L, SIGNER, SHA, 300000), keys, PKG, CH, NOW, 427, SIGNER, 0, 0);
        try {
            OtaPolicy.validate(manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 431, NOW - 10, NOW + 3600, SIGNER, SHA, 300000),
                    PKG, CH, NOW, 27, 427, SIGNER, 0, 0);
            bad("minSdk too high");
        } catch (OtaException e) {
            ok("minSdk too high");
        }

        // Старое состояние 430/430 при установленной 430: манифест 431 проходит; 430 не прошёл бы.
        OtaManifest afterRestore = manifest(kp.getPrivate(), "fixture-1", PKG, CH, 431, 431, NOW - 10, NOW + 3600, SIGNER, SHA, 300000);
        OtaPolicy.validate(afterRestore, PKG, CH, NOW, 30, 430, SIGNER, 430, 430);
        ok("restored old state cannot lower installed floor");

        System.out.println("RESULT pass=" + pass + " fail=" + fail);
        return fail == 0 ? 0 : 1;
    }

    private static OtaManifest manifest(PrivateKey key, String keyId, String pkg, String ch,
                                        long ver, long rollback, long issued, long expires,
                                        String signer, String sha, long size) throws Exception {
        return OtaManifest.parse(envelope(key, payload(keyId, pkg, ch, ver, rollback, issued, expires, signer, sha, size)), KEYS);
    }

    private static void expectReject(String label, OtaManifest m, Map<String, PublicKey> keys,
                                     String pkg, String ch, long now, long installed,
                                     String signer, long storedVer, long storedRollback) {
        try {
            OtaPolicy.validate(m, pkg, ch, now, 30, installed, signer, storedVer, storedRollback);
            bad(label);
        } catch (OtaException e) {
            ok(label);
        }
    }

    private static void rejectRaw(String label, String raw, Map<String, PublicKey> keys) {
        try {
            OtaManifest.parse(raw, keys);
            bad(label);
        } catch (OtaException e) {
            ok(label);
        }
    }

    private static void ok(String label) { pass++; System.out.println("PASS " + label); }
    private static void bad(String label) { fail++; System.out.println("FAIL " + label); }

    private static String payload(String keyId, String pkg, String ch, long ver, long rollback,
                                  long issued, long expires, String signer, String sha, long size) {
        return "schema=" + OtaManifest.SCHEMA + "\n"
                + "channel=" + ch + "\n"
                + "package=" + pkg + "\n"
                + "versionName=5.67.38-q05cloud-secure\n"
                + "versionCode=" + ver + "\n"
                + "apkSize=" + size + "\n"
                + "apkSha256=" + sha + "\n"
                + "apkSignerSha256=" + signer + "\n"
                + "rollbackIndex=" + rollback + "\n"
                + "issuedAt=" + issued + "\n"
                + "expiresAt=" + expires + "\n"
                + "minSdk=28\n"
                + "keyId=" + keyId + "\n";
    }

    private static String envelope(PrivateKey key, String payload) throws Exception {
        byte[] p = payload.getBytes(StandardCharsets.UTF_8);
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(key);
        s.update(p);
        Base64.Encoder b = Base64.getUrlEncoder().withoutPadding();
        return "Q05OTA1\nkeyId=" + findKeyId(payload) + "\npayload=" + b.encodeToString(p)
                + "\nsignature=" + b.encodeToString(s.sign()) + "\n";
    }

    private static String findKeyId(String payload) {
        for (String line : payload.split("\n")) {
            if (line.startsWith("keyId=")) return line.substring(6);
        }
        return "fixture-1";
    }

    private static String hex(char c, int n) {
        char[] a = new char[n];
        java.util.Arrays.fill(a, c);
        return new String(a);
    }
}
