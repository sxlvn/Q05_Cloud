package ru.europecar.warmcfg.ota;

import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Подписанный манифест OTA.
 *
 * Формат:
 *   Q05OTA1
 *   keyId=...
 *   payload=base64url(канонический payload)
 *   signature=base64url(ECDSA P-256/SHA-256)
 *
 * Payload — строки key=value с фиксированными именами. Подпись проверяется
 * по точным байтам payload до разбора полей.
 */
public final class OtaManifest {
    public static final String SCHEMA = "q05.ota.v1";
    public static final String MAGIC = "Q05OTA1";
    private static final int MAX_PAYLOAD = 8192;

    public final String keyId;
    public final String channel;
    public final String packageName;
    public final String versionName;
    public final long versionCode;
    public final long apkSize;
    public final String apkSha256;
    public final String apkSignerSha256;
    public final long rollbackIndex;
    public final long issuedAt;
    public final long expiresAt;
    public final int minSdk;

    private OtaManifest(Map<String, String> f) {
        keyId = f.get("keyId");
        channel = f.get("channel");
        packageName = f.get("package");
        versionName = f.get("versionName");
        versionCode = parseLong(f, "versionCode");
        apkSize = parseLong(f, "apkSize");
        apkSha256 = f.get("apkSha256").toLowerCase();
        apkSignerSha256 = f.get("apkSignerSha256").toLowerCase();
        rollbackIndex = parseLong(f, "rollbackIndex");
        issuedAt = parseLong(f, "issuedAt");
        expiresAt = parseLong(f, "expiresAt");
        minSdk = parseInt(f, "minSdk");
    }

    public static OtaManifest parse(String raw, Map<String, PublicKey> trusted) throws OtaException {
        if (raw == null || raw.trim().isEmpty()) throw new OtaException("пустой манифест");
        if (trusted == null || trusted.isEmpty()) throw new OtaException("нет доверенных ключей");
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = text.split("\n", -1);
        int first = 0;
        while (first < lines.length && lines[first].trim().isEmpty()) first++;
        if (first >= lines.length || !MAGIC.equals(lines[first].trim())) {
            throw new OtaException("неизвестный формат манифеста");
        }
        Map<String, String> env = parseFields(lines, first + 1);
        String keyId = env.get("keyId");
        String payloadB64 = env.get("payload");
        String signatureB64 = env.get("signature");
        if (empty(keyId) || empty(payloadB64) || empty(signatureB64)) {
            throw new OtaException("манифест не содержит keyId/payload/signature");
        }
        PublicKey key = trusted.get(keyId);
        if (key == null) throw new OtaException("неизвестный ключ манифеста");
        byte[] payload;
        byte[] signatureBytes;
        try {
            payload = Base64.getUrlDecoder().decode(payloadB64);
            signatureBytes = Base64.getUrlDecoder().decode(signatureB64);
        } catch (IllegalArgumentException e) {
            throw new OtaException("некорректный base64 манифеста");
        }
        if (payload.length == 0 || payload.length > MAX_PAYLOAD) {
            throw new OtaException("недопустимый размер payload");
        }
        try {
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initVerify(key);
            sig.update(payload);
            if (!sig.verify(signatureBytes)) throw new OtaException("подпись манифеста неверна");
        } catch (OtaException e) {
            throw e;
        } catch (Throwable t) {
            throw new OtaException("проверка подписи невозможна: " + t.getMessage());
        }

        String payloadText = new String(payload, StandardCharsets.UTF_8);
        Map<String, String> f = parseFields(payloadText.split("\n", -1), 0);
        require(f, "schema", "channel", "package", "versionName", "versionCode",
                "apkSize", "apkSha256", "apkSignerSha256", "rollbackIndex",
                "issuedAt", "expiresAt", "minSdk", "keyId");
        if (!SCHEMA.equals(f.get("schema"))) throw new OtaException("неподдерживаемая схема");
        if (!keyId.equals(f.get("keyId"))) throw new OtaException("keyId не совпадает с payload");
        if (!f.get("apkSha256").matches("[a-fA-F0-9]{64}")) throw new OtaException("некорректный apkSha256");
        if (!f.get("apkSignerSha256").matches("[a-fA-F0-9]{64}")) throw new OtaException("некорректный apkSignerSha256");
        if (!f.get("channel").matches("[a-z0-9._-]{1,32}")) throw new OtaException("некорректный channel");
        if (!f.get("package").matches("[A-Za-z0-9._-]{1,128}")) throw new OtaException("некорректный package");
        if (!f.get("versionName").matches("[0-9A-Za-z._-]{1,48}")) throw new OtaException("некорректный versionName");
        return new OtaManifest(f);
    }

    private static Map<String, String> parseFields(String[] lines, int start) throws OtaException {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = start; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) throw new OtaException("некорректная строка манифеста");
            String k = line.substring(0, eq).trim();
            String v = line.substring(eq + 1).trim();
            if (out.containsKey(k)) throw new OtaException("дубликат поля " + k);
            out.put(k, v);
        }
        return out;
    }

    private static void require(Map<String, String> f, String... names) throws OtaException {
        for (String n : names) if (empty(f.get(n))) throw new OtaException("нет поля " + n);
        Set<String> allowed = new java.util.HashSet<>();
        for (String n : names) allowed.add(n);
        for (String k : f.keySet()) if (!allowed.contains(k)) throw new OtaException("неизвестное поле " + k);
    }

    private static boolean empty(String s) { return s == null || s.trim().isEmpty(); }

    private static long parseLong(Map<String, String> f, String key) {
        try { return Long.parseLong(f.get(key)); }
        catch (Throwable t) { return -1; }
    }

    private static int parseInt(Map<String, String> f, String key) {
        try { return Integer.parseInt(f.get(key)); }
        catch (Throwable t) { return -1; }
    }
}
