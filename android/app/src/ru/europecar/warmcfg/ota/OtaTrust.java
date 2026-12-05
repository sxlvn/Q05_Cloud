package ru.europecar.warmcfg.ota;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** Загружает публичные ключи манифеста из assets/ota/trusted-keys.txt. */
public final class OtaTrust {
    private OtaTrust() { }

    public static Map<String, PublicKey> load(Context ctx) throws OtaException {
        Map<String, PublicKey> keys = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                ctx.getAssets().open("ota/trusted-keys.txt"), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) throw new OtaException("некорректная строка trusted-keys.txt");
                String id = line.substring(0, eq).trim();
                String b64 = line.substring(eq + 1).trim();
                byte[] der;
                try {
                    der = Base64.getDecoder().decode(b64);
                } catch (IllegalArgumentException e) {
                    throw new OtaException("некорректный base64 ключа " + id);
                }
                PublicKey key = KeyFactory.getInstance("EC")
                        .generatePublic(new X509EncodedKeySpec(der));
                keys.put(id, key);
            }
        } catch (OtaException e) {
            throw e;
        } catch (Throwable t) {
            throw new OtaException("не удалось загрузить доверенные ключи: " + t.getMessage());
        }
        if (keys.isEmpty()) throw new OtaException("нет доверенных ключей манифеста");
        return keys;
    }
}
