package ru.q05cloud.app;

import android.content.Context;

import java.io.RandomAccessFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Здоровье тяговой батареи — по тому же принципу, что в стороннего приложения:
 *  - алиасы polymeric/virtual car (SOH, предпрогрев, «низкий заряд»);
 *  - хвост вендорского лога T-Box wtremotecontrol.log: число ячеек, изоляция,
 *    перегрев, ток/напряжение стороны батареи.
 * Никаких новых команд на машину: только чтение.
 */
final class Health {

    private static final String LOG = "/resources/incalllog/tboxlog/wtremotecontrol.log";
    private static double frameSoh = -1;
    private static final long TAIL_BYTES = 8L * 1024L * 1024L;

    private Health() { }

    static String report(Context ctx) {
        StringBuilder sb = new StringBuilder("Здоровье батареи");
        try {
            org.json.JSONObject o = new org.json.JSONObject(HealthInfo.refresh(ctx));
            Integer soc = o.has("socPct") ? (int) Math.round(o.getDouble("socPct")) : null;
            if (soc == null) { try { soc = VCar.soc(); } catch (Throwable ignored) { } }
            sb.append("\nЗаряд: ").append(soc == null ? "нет данных" : soc + "%");
            if (o.has("soh")) sb.append("\nSOH: ").append(one(o.getDouble("soh"))).append("%");
            if (o.has("cellsTotal")) sb.append("\nЯчеек: ").append(o.getInt("cellsTotal"));
            if (o.has("cellDeltaMv")) sb.append("\nРазброс ячеек: ").append(o.getInt("cellDeltaMv")).append(" мВ");
            if (o.has("tempMin") && o.has("tempMax")) {
                sb.append("\nТемпература: ").append(o.getInt("tempMin"))
                  .append("…").append(o.getInt("tempMax")).append(" °C");
            }
            if (o.has("remainingKwh")) {
                sb.append("\nОстаток энергии: ").append(one(o.getDouble("remainingKwh"))).append(" кВт·ч");
            }
            if (o.has("insulationMOhm")) {
                sb.append("\nИзоляция: ").append(one(o.getDouble("insulationMOhm"))).append(" МОм");
            }
            String text = sb.toString();
            try {
                java.io.File cache = new java.io.File(ctx.getFilesDir(), "q05-health.txt");
                java.io.FileOutputStream out = new java.io.FileOutputStream(cache);
                try { out.write(text.getBytes("UTF-8")); } finally { out.close(); }
            } catch (Throwable ignored) { }
            return text;
        } catch (Throwable t) {
            Booker.appendLog("[health] report ERR " + t);
            return sb.append("\nнет данных: ").append(t).toString();
        }
    }

    private static String flag(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "нет данных";
        String v = raw.trim().toLowerCase();
        if (v.equals("1") || v.equals("true") || v.equals("on")) return "включён";
        if (v.equals("0") || v.equals("false") || v.equals("off")) return "выключен";
        return raw.trim();
    }

    private static String one(double v) {
        return String.valueOf(Math.round(v * 10.0) / 10.0);
    }

    /** Поиск последних кадров по всему хвосту файла (с конца, кусками). */
    private static String[] findFrames(Context ctx) {
        String[] result = new String[3];
        try {
            RandomAccessFile f = new RandomAccessFile(LOG, "r");
            try {
                long len = f.length();
                long end = len;
                long chunk = 2L * 1024L * 1024L;
                int scanned = 0;
                java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                        "on_recved_(190|34C|63A)\\b.*?(?:is\\s*:?\\s*)((?:[0-9a-fA-F]{2}[ \\t]*){32,64})");
                while (end > 0 && scanned < 64 && (result[0] == null || result[1] == null || result[2] == null)) {
                    long from = Math.max(0L, end - chunk);
                    int size = (int) (end - from);
                    byte[] buf = new byte[size];
                    f.seek(from);
                    int read = f.read(buf);
                    scanned += Math.max(1, read / (1024 * 1024));
                    String part = new String(buf, 0, Math.max(0, read), "UTF-8");
                    for (String line : part.split("\n")) {
                        java.util.regex.Matcher m = p.matcher(line);
                        if (!m.find()) continue;
                        String id = m.group(1).toUpperCase(java.util.Locale.ROOT);
                        if (id.equals("190") && result[0] == null) result[0] = m.group(2);
                        else if (id.equals("34C") && result[1] == null) result[1] = m.group(2);
                        else if (id.equals("63A") && result[2] == null) result[2] = m.group(2);
                    }
                    end = from;
                }
                Booker.appendLog("[health] кадры: 190=" + (result[0] != null)
                        + " 34C=" + (result[1] != null) + " 63A=" + (result[2] != null)
                        + " прочитано МБ=" + scanned);
            } finally {
                f.close();
            }
        } catch (Throwable t) {
            Booker.appendLog("[health] поиск кадров ERR " + t);
            try {
                String tail = readTail(ctx);
                if (tail != null) {
                    java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                            "on_recved_(190|34C|63A)\\b.*?(?:is\\s*:?\\s*)((?:[0-9a-fA-F]{2}[ \\t]*){32,64})");
                    for (String line : tail.split("\n")) {
                        java.util.regex.Matcher m = p.matcher(line);
                        if (!m.find()) continue;
                        String id = m.group(1).toUpperCase(java.util.Locale.ROOT);
                        if (id.equals("190") && result[0] == null) result[0] = m.group(2);
                        else if (id.equals("34C") && result[1] == null) result[1] = m.group(2);
                        else if (id.equals("63A") && result[2] == null) result[2] = m.group(2);
                    }
                }
            } catch (Throwable ignored) { }
        }
        return result;
    }

    private static String readTail(Context ctx) {
        try {
            RandomAccessFile f = new RandomAccessFile(LOG, "r");
            try {
                long len = f.length();
                long from = Math.max(0L, len - TAIL_BYTES);
                f.seek(from);
                byte[] buf = new byte[(int) Math.min(TAIL_BYTES, len)];
                int read = f.read(buf);
                if (read > 0) return new String(buf, 0, read, "UTF-8");
            } finally {
                f.close();
            }
        } catch (Throwable t) {
            try {
                return Booker.sh("tail -c " + TAIL_BYTES + " " + LOG + " 2>/dev/null");
            } catch (Throwable ignored) { }
        }
        return null;
    }

    /**
     * Разбор CAN-кадров 190/34C/63A из лога (как в стороннего приложения 4.0.0):
     *  190 — пакет: напряжение (бит 7/13, /10), ток (бит 14/10, -6000, /10),
     *        мощность (бит 28/10, /10);
     *  34C — температуры (биты 207/237/199 по 8 бит, -40) и ячейки:
     *        мин/макс напряжение (биты 263/295 по 16 бит, мВ),
     *        индексы слабой/сильной ячейки (биты 279/311 по 8 бит);
     *  63A — SOH: бит 145, 10 бит, /10 (%).
     */
    private static void parseFrames(Context ctx, StringBuilder sb, String tail) {
        try {
            String[] found = findFrames(ctx);
            String hex190 = found[0], hex34c = found[1], hex63a = found[2];
            if (hex190 == null || hex34c == null || hex63a == null) {
                // резерв: тот же хвост, что уже прочитан
                java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                        "on_recved_(190|34C|63A)\\b.*?(?:is\\s*:?\\s*)((?:[0-9a-fA-F]{2}[ \\t]*){32,64})");
                for (String line : tail.split("\n")) {
                    java.util.regex.Matcher m = p.matcher(line);
                    if (!m.find()) continue;
                    String id = m.group(1).toUpperCase(java.util.Locale.ROOT);
                    String hex = m.group(2);
                    if (id.equals("190") && hex190 == null) hex190 = hex;
                    else if (id.equals("34C") && hex34c == null) hex34c = hex;
                    else if (id.equals("63A") && hex63a == null) hex63a = hex;
                }
            }
            if (hex34c != null) {
                byte[] d = hexBytes(hex34c);
                if (d.length >= 0x2c) {
                    int t1 = bits(d, 0xcf, 8);
                    int t2 = bits(d, 0xed, 8);
                    int t3 = bits(d, 0xc7, 8);
                    java.util.List<Integer> temps = new java.util.ArrayList<>();
                    if (t1 >= 0 && t1 < 0xfe) temps.add(t1 - 0x28);
                    if (t2 >= 0 && t2 < 0xfe) temps.add(t2 - 0x28);
                    if (t3 >= 0 && t3 < 0xfe) temps.add(t3 - 0x28);
                    if (!temps.isEmpty()) {
                        java.util.Collections.sort(temps);
                        int tMin = temps.get(0);
                        int tMax = temps.get(temps.size() - 1);
                        double sum = 0;
                        for (int v : temps) sum += v;
                        double avg = Math.round((sum / temps.size()) * 10.0) / 10.0;
                        sb.append("\nТемпература батареи: ").append(tMin).append("…").append(tMax)
                          .append(" °C, средняя ").append(avg).append(" °C");
                    }
                    int vMin = bits(d, 0x107, 16);
                    int vMax = bits(d, 0x127, 16);
                    int idxMin = bits(d, 0x117, 8);
                    int idxMax = bits(d, 0x137, 8);
                    if (vMin > 0 && vMin < 6000 && vMax > 0 && vMax < 6000 && vMax >= vMin) {
                        sb.append("\nЯчейки: ")
                          .append(String.format(java.util.Locale.US, "%.3f", vMin / 1000.0))
                          .append("…")
                          .append(String.format(java.util.Locale.US, "%.3f", vMax / 1000.0))
                          .append(" В");
                        if (idxMin > 0 && idxMin < 0xfe && idxMax > 0 && idxMax < 0xfe) {
                            sb.append(" (#").append(idxMin).append("/#").append(idxMax).append(")");
                        }
                        sb.append(", разброс ").append(vMax - vMin).append(" мВ");
                    }
                }
            }
            if (hex63a != null) {
                byte[] d = hexBytes(hex63a);
                if (d.length >= 0x20) {
                    int sohRaw = bits(d, 0x91, 10);
                    if (sohRaw > 0 && sohRaw <= 1000) {
                        frameSoh = sohRaw / 10.0;
                    }
                }
            }
        } catch (Throwable ignored) { }
    }

    /** Извлечение битового поля как в демоне стороннего приложения. */
    private static int bits(byte[] data, int bitPos, int count) {
        int value = 0;
        for (int i = 0; i < count; i++) {
            int byteIdx = bitPos / 8;
            int bitInByte = bitPos % 8;
            if (byteIdx < 0 || byteIdx >= data.length) return -1;
            int bit = (data[byteIdx] >> bitInByte) & 1;
            value = (value << 1) | bit;
            bitPos += (bitInByte == 0) ? 15 : -1;
        }
        return value;
    }

    private static byte[] hexBytes(String hex) {
        String clean = hex.replaceAll("[^0-9a-fA-F]", "");
        byte[] out = new byte[clean.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(clean.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    /** Последнее совпадение первой группы: группы сохраняем внутри цикла. */
    private static String lastGroup(String text, String regex) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex).matcher(text);
            String last = null;
            while (m.find()) last = m.group(1);
            return last;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Последнее совпадение двух групп. */
    private static String[] lastPair(String text, String regex) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex).matcher(text);
            String[] last = null;
            while (m.find()) last = new String[]{m.group(1), m.group(2)};
            return last;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String lastLogTime(String text) {
        Matcher m = Pattern.compile("(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3})").matcher(text);
        String last = null;
        while (m.find()) last = m.group(1);
        return last;
    }
}
