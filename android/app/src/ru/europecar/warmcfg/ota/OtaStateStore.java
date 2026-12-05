package ru.europecar.warmcfg.ota;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * Хранит принятую версию и rollbackIndex.
 *
 * Две копии: SharedPreferences (может попасть в backup) и noBackupFilesDir
 * (не восстанавливается из backup). При чтении берётся максимум; старая
 * восстановленная копия не может понизить порог. Дополнительный нижний порог —
 * фактически установленный versionCode.
 */
public final class OtaStateStore {
    private static final String PREFS = "q05_ota_state";
    private static final String K_VERSION = "versionCode";
    private static final String K_ROLLBACK = "rollbackIndex";
    private static final String FILE = "q05-ota-state";

    public static final class State {
        public final long versionCode;
        public final long rollbackIndex;
        public State(long v, long r) { versionCode = v; rollbackIndex = r; }
    }

    private final Context ctx;

    public OtaStateStore(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    public State read() {
        long v = 0, r = 0;
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        v = Math.max(v, p.getLong(K_VERSION, 0));
        r = Math.max(r, p.getLong(K_ROLLBACK, 0));
        long[] f = readFile();
        v = Math.max(v, f[0]);
        r = Math.max(r, f[1]);
        return new State(v, r);
    }

    /** Записывает обе копии. Возвращает false, если noBackup-копия не записалась. */
    public boolean write(long versionCode, long rollbackIndex) {
        if (versionCode < 0 || rollbackIndex < 0) return false;
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        p.edit().putLong(K_VERSION, versionCode).putLong(K_ROLLBACK, rollbackIndex).apply();
        return writeFile(versionCode, rollbackIndex);
    }

    private long[] readFile() {
        File f = new File(ctx.getNoBackupFilesDir(), FILE);
        if (!f.isFile()) return new long[]{0, 0};
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 4096)];
            int n = in.read(b);
            if (n <= 0) return new long[]{0, 0};
            String[] lines = new String(b, 0, n, "UTF-8").split("\n");
            long v = 0, r = 0;
            for (String line : lines) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq).trim();
                String val = line.substring(eq + 1).trim();
                if (K_VERSION.equals(k)) v = Long.parseLong(val);
                if (K_ROLLBACK.equals(k)) r = Long.parseLong(val);
            }
            return new long[]{v, r};
        } catch (Throwable t) {
            return new long[]{0, 0};
        }
    }

    private boolean writeFile(long versionCode, long rollbackIndex) {
        File dir = ctx.getNoBackupFilesDir();
        File f = new File(dir, FILE);
        File tmp = new File(dir, FILE + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(("versionCode=" + versionCode + "\nrollbackIndex=" + rollbackIndex + "\n")
                    .getBytes("UTF-8"));
            out.flush();
        } catch (Throwable t) {
            return false;
        }
        if (f.exists() && !f.delete()) return false;
        return tmp.renameTo(f);
    }
}
