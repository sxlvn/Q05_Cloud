package ru.q05cloud.app;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Локальные голосовые фрагменты из assets/tts — работают без интернета и сразу.
 * Фразы собраны из кусков: «Заряжается.» + «семьдесят пять процентов.»,
 * между кусками вставляем короткую паузу.
 */
public final class Clips {

    private static final String DIR = "tts/";
    private static final int GAP_MS = 120;
    /** Между «…два часа» и «пятнадцать минут» пауза длиннее — звучит спокойнее. */
    private static final int GAP_HOUR_MS = 200;

    private Clips() { }

    /**
     * Клипы для события. Новые файлы (chg_*, left_*) подключаются, только если
     * они уже лежат в assets — иначе фраза играет без них, а не падает.
     */
    public static String[] forEvent(Context ctx, String ev, int soc, int edte, int limit) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        if (ChargeWatch.EV_PLUG.equals(ev)) {
            out.add("plug.wav");
            if (soc >= 0) addIfExists(ctx, out, chargeName(soc));
        } else if (ChargeWatch.EV_START.equals(ev)) {
            out.add("start.wav");
            String[] left = leftNames(edte);
            if (left != null) {
                // Пока нужного клипа нет в assets (например, left_h7 ещё не
                // сгенерирован), откатываемся на старое «больше пяти часов»,
                // иначе из фразы выпадут часы и останутся одни минуты.
                if (!allExist(ctx, left)) left = new String[]{"left_more.wav"};
                for (String n : left) addIfExists(ctx, out, n);
            }
            if (limit > 0 && limit <= 100) addIfExists(ctx, out, limitName(limit));
        } else if (ChargeWatch.EV_END.equals(ev)) {
            out.add("end.wav");
            if (soc >= 0) addIfExists(ctx, out, chargeName(soc));
        } else if (ChargeWatch.EV_CUT.equals(ev)) {
            out.add("cut.wav");
            if (soc >= 0) addIfExists(ctx, out, chargeName(soc));
        } else {
            return null;
        }
        return out.toArray(new String[0]);
    }

    /** «Лимит N процентов» — lim_*; ползунок 50…100 с шагом 1. */
    static String limitName(int limit) {
        if (limit < 50 || limit > 100) return null;
        return String.format("lim_%03d.wav", limit);
    }

    private static void addIfExists(Context ctx, java.util.ArrayList<String> out, String name) {
        if (name != null && exists(ctx, name)) out.add(name);
    }

    /** Все клипы на месте? Нужно, чтобы не терять часы при неполном наборе. */
    private static boolean allExist(Context ctx, String[] names) {
        for (String n : names) {
            if (!exists(ctx, n)) return false;
        }
        return true;
    }

    static String numName(int soc) {
        if (soc < 0) soc = 0;
        if (soc > 100) soc = 100;
        return String.format("num_%03d.wav", soc);
    }

    /** «Заряд N процентов» — chg_*. */
    static String chargeName(int soc) {
        if (soc < 0) soc = 0;
        if (soc > 100) soc = 100;
        return String.format("chg_%03d.wav", soc);
    }

    /**
     * «До окончания …»: до часа — готовые фразы `left_001…left_059`,
     * от часа — склейка `left_hN` («… два часа») + `rest_MM` («пятнадцать минут»).
     * Часы 6…15 называем точно; 16 часов и больше — заведомо мусор датчика,
     * для него остаётся старый `left_more`.
     */
    static String[] leftNames(int min) {
        if (min <= 0) return null;
        if (min > 959) return new String[]{"left_more.wav"};
        if (min < 60) return new String[]{String.format("left_%03d.wav", min)};
        int h = min / 60;
        int m = min % 60;
        if (m == 0) return new String[]{String.format("left_h%d.wav", h)};
        return new String[]{String.format("left_h%d.wav", h),
                String.format("rest_%03d.wav", m)};
    }

    /** Есть ли клип в assets. */
    public static boolean exists(Context ctx, String name) {
        return load(ctx, name) != null;
    }

    /** Играет набор клипов; возвращает диагностику. */
    public static String play(Context ctx, String[] names, String bus, float vol) {
        if (names == null || names.length == 0) return "нет клипов";
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int rate = 22050;
            int ch = 1;
            int i = 0;
            for (String n : names) {
                Wav w = load(ctx, n);
                if (w == null) return "нет файла " + n;
                if (i == 0) { rate = w.rate; ch = w.ch; }
                if (w.rate != rate || w.ch != ch) return "разный формат " + n;
                if (i > 0) {
                    int gap = gapMs(names[i - 1], n);
                    out.write(new byte[rate * 2 * ch * gap / 1000]);
                }
                out.write(w.pcm);
                i++;
            }
            byte[] all = out.toByteArray();
            String r = Speech.playPcm(ctx, all, rate, ch, bus, vol);
            return r + " клип=" + names.length + " " + all.length + "б";
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    /** Пауза перед клипом next после prev. */
    static int gapMs(String prev, String next) {
        if (prev != null && prev.startsWith("left_h")
                && next != null && next.startsWith("rest_")) {
            return GAP_HOUR_MS;
        }
        return GAP_MS;
    }

    /** Проверка без звука: собирает фразу и сообщает размер/длительность. */
    public static String measure(Context ctx, String ev, int soc, int edte, int limit) {
        String[] names = forEvent(ctx, ev, soc, edte, limit);
        if (names == null) return ev + ": нет";
        int total = 0;
        int rate = 0;
        int ch = 0;
        String prev = null;
        for (String n : names) {
            Wav w = load(ctx, n);
            if (w == null) return ev + ": нет файла " + n;
            if (rate == 0) {
                rate = w.rate;
                ch = w.ch;
            }
            if (prev != null) total += rate * 2 * ch * gapMs(prev, n) / 1000;
            total += w.pcm.length;
            prev = n;
        }
        int ms = total / (2 * ch) * 1000 / rate;
        return ev + ": " + java.util.Arrays.toString(names) + " " + total + "б "
                + ms + "мс " + rate + "/" + ch;
    }

    /** Проверка без звука: все ли файлы читаются. */
    public static String check(Context ctx) {
        StringBuilder sb = new StringBuilder();
        try {
            String[] roots = ctx.getAssets().list("");
            String[] tts = ctx.getAssets().list("tts");
            sb.append("assets=").append(roots == null ? "null" : java.util.Arrays.toString(roots))
              .append(" tts=").append(tts == null ? "null" : tts.length).append(" | ");
        } catch (Throwable t) {
            sb.append("list ERR ").append(t).append(" | ");
        }
        String[] names = {"plug.wav", "start.wav", "end.wav", "cut.wav", "test.wav",
                "num_000.wav", "num_007.wav", "num_021.wav", "num_100.wav",
                "chg_063.wav", "left_040.wav", "left_h1.wav", "left_h6.wav",
                "rest_015.wav",
                "left_more.wav", "lim_080.wav", "door_fl.wav", "trunk.wav",
                "tire_fl.wav", "tire_fr.wav", "tire_rl.wav", "tire_rr.wav"};
        for (String n : names) {
            Wav w = load(ctx, n);
            sb.append(n).append('=').append(w == null ? "нет"
                    : (w.pcm.length / (2 * w.ch) * 1000 / w.rate) + "мс/" + w.rate).append(' ');
        }
        return sb.toString().trim() + (sErr.isEmpty() ? "" : " | ошибка: " + sErr);
    }

    static final class Wav {
        byte[] pcm;
        int rate;
        int ch;
    }

    static Wav load(Context ctx, String name) {
        InputStream in = null;
        try {
            // Сначала скачанный голосовой пакет, затем старая внешняя папка,
            // затем ассеты APK (в компактной сборке их может не быть).
            java.io.File downloaded = new java.io.File(ctx.getFilesDir(), "tts/" + name);
            java.io.File ext = new java.io.File("/data/local/tmp/tts/" + name);
            if (downloaded.exists()) {
                in = new java.io.FileInputStream(downloaded);
            } else if (ext.exists()) {
                in = new java.io.FileInputStream(ext);
            } else {
                in = ctx.getAssets().open(DIR + name);
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            Wav w = parseWav(bo.toByteArray());
            if (w == null) sErr = name + ": не разобрался WAV (" + bo.size() + "б)";
            return w;
        } catch (Throwable t) {
            sErr = name + ": " + t;
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) { }
        }
    }

    static String sErr = "";

    /** Минимальный разбор WAV: fmt (rate, channels, 16 бит) + data. */
    static Wav parseWav(byte[] w) {
        if (w == null || w.length < 44) return null;
        if (w[0] != 'R' || w[1] != 'I' || w[2] != 'F' || w[3] != 'F') return null;
        Wav out = new Wav();
        int pos = 12;
        boolean haveFmt = false;
        while (pos + 8 <= w.length) {
            String id = "" + (char) w[pos] + (char) w[pos + 1] + (char) w[pos + 2] + (char) w[pos + 3];
            int size = (w[pos + 4] & 0xff) | ((w[pos + 5] & 0xff) << 8)
                    | ((w[pos + 6] & 0xff) << 16) | ((w[pos + 7] & 0xff) << 24);
            int body = pos + 8;
            if ("fmt ".equals(id) && body + 16 <= w.length) {
                int channels = (w[body + 2] & 0xff) | ((w[body + 3] & 0xff) << 8);
                int rate = (w[body + 4] & 0xff) | ((w[body + 5] & 0xff) << 8)
                        | ((w[body + 6] & 0xff) << 16) | ((w[body + 7] & 0xff) << 24);
                int bits = (w[body + 14] & 0xff) | ((w[body + 15] & 0xff) << 8);
                if (bits != 16 || channels < 1) return null;
                out.rate = rate;
                out.ch = channels;
                haveFmt = true;
            } else if ("data".equals(id)) {
                int end = Math.min(w.length, body + size);
                out.pcm = new byte[end - body];
                System.arraycopy(w, body, out.pcm, 0, out.pcm.length);
                return haveFmt && out.pcm.length > 0 ? out : null;
            }
            pos = body + size + (size & 1);
        }
        return null;
    }
}
