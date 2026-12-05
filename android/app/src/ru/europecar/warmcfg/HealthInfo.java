package ru.q05cloud.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Структурированные данные о высоковольтной батарее.
 *
 * Источники (только чтение):
 *  1) системные свойства car_service через CarPropertyManager:
 *     BMS_SOHR_DISP 0x214036cb      — SOH, 0.1 %
 *     BMS_BCU_SOC_DISP 0x21403675   — точный SOC, 0.1 %
 *     BMS_BATT_RESID_PWR 0x2140368a — остаток энергии, 0.1 кВт·ч
 *     BMS_OPER_MOD 0x21403676, BMS_PWRUP_ALLW 0x21403589,
 *     BATT_OVER_HEAT 0x29403687 (area 0/1), CAR_VOLTAGE_STATUS 0x2140f063
 *  2) CAN-кадры в вендорском логе T-Box:
 *     34C — температуры (3 датчика, −40 °C), мин/макс ячейка (мВ) и их номера;
 *     63A — SOH (10 бит, /10);
 *     190 — пакет (напряжение 13 бит /10, ток 14 бит от 6000 /10);
 *     HandleRmuSignal — число ячеек, изоляция, ток/напряжение стороны батареи.
 *  3) расчётные значения помечаются "computed": true.
 *
 * Чего в доступных источниках нет: массива напряжений всех 111 ячеек
 * (в log и системных свойствах публикуются только min/max), поэтому
 * график всех ячеек не строится — это честно помечается в интерфейсе.
 */
final class HealthInfo {

    private static final String LOG = "/resources/incalllog/tboxlog/wtremotecontrol.log";
    private static final String CACHE = "q05-health.json";

    // Свойства car_service
    private static final int P_SOH_DISP = 0x214036cb;
    private static final int P_SOC_DISP = 0x21403675;
    private static final int P_RESID_PWR = 0x2140368a;
    private static final int P_OPER_MOD = 0x21403676;
    private static final int P_PWRUP_ALLW = 0x21403589;
    private static final int P_PACK_SWITCH = 0x21403586;
    private static final int P_OVER_HEAT = 0x29403687;
    private static final int P_CAR_VOLTAGE = 0x2140f063;

    private HealthInfo() { }

    static JSONObject build(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            o.put("ts", System.currentTimeMillis() / 1000);

            // 1. Свойства BMS
            Double soh = scaled(ctx, P_SOH_DISP, 10.0);
            if (soh != null) {
                o.put("soh", soh);
                o.put("sohSource", "BMS_SOHR_DISP 0x214036cb");
            }
            Double soc = scaled(ctx, P_SOC_DISP, 10.0);
            if (soc != null) {
                o.put("socPct", soc);
                o.put("socSource", "BMS_BCU_SOC_DISP 0x21403675");
            }
            Double resid = scaled(ctx, P_RESID_PWR, 10.0);
            if (resid != null) {
                o.put("remainingKwh", resid);
                o.put("remainingSource", "BMS_BATT_RESID_PWR 0x2140368a");
            }
            Integer operMod = CarProbe.readInt(ctx, P_OPER_MOD, 0);
            if (operMod != null) o.put("operMode", operMod);
            Integer pwrUp = CarProbe.readInt(ctx, P_PWRUP_ALLW, 0);
            if (pwrUp != null) o.put("bmsPowerUpAllowed", pwrUp);
            Integer psw = CarProbe.readInt(ctx, P_PACK_SWITCH, 0);
            if (psw != null) o.put("packSwitch", psw);
            Integer carVolt = CarProbe.readInt(ctx, P_CAR_VOLTAGE, 0);
            if (carVolt != null) o.put("carVoltageStatus", carVolt);
            Integer heat0 = CarProbe.readInt(ctx, P_OVER_HEAT, 0);
            if (heat0 != null) o.put("overHeat", heat0);

            // 2. Расчётные ёмкости: заводская = остаток / (SOC/100), текущая = заводская * SOH
            if (soc != null && soc > 0 && resid != null && resid > 0) {
                double factory = resid / (soc / 100.0);
                o.put("factoryKwh", round(factory, 1));
                o.put("factoryComputed", true);
                if (soh != null) {
                    o.put("currentKwh", round(factory * soh / 100.0, 1));
                    o.put("currentComputed", true);
                }
            }

            // 3. Лог: кадры и поля HandleRmuSignal
            fillFromLog(ctx, o);
        } catch (Throwable t) {
            try { o.put("error", String.valueOf(t)); } catch (Throwable ignored) { }
        }
        return o;
    }

    /** Построить данные и сохранить их в кэш для отчётов в облако. */
    static String refresh(Context ctx) {
        String json = "";
        try {
            JSONObject o = build(ctx);
            json = o.toString();
            File cache = new File(ctx.getFilesDir(), CACHE);
            FileOutputStream out = new FileOutputStream(cache);
            try { out.write(json.getBytes("UTF-8")); } finally { out.close(); }
        } catch (Throwable t) {
            Booker.appendLog("[health] refresh ERR " + t);
        }
        return json;
    }

    /** Кэш последних данных (без обращения к логу и свойствам). */
    static String cached(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), CACHE);
            if (!f.exists()) return "";
            FileInputStream in = new FileInputStream(f);
            try {
                byte[] buf = new byte[(int) Math.min(f.length(), 8192)];
                int n = in.read(buf);
                return n > 0 ? new String(buf, 0, n, "UTF-8") : "";
            } finally { in.close(); }
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * Один экономный проход по хвосту лога с конца (буфер 512 КБ, без
     * map/split всего файла): находит кадры 190/34C/63A и последние строки
     * HandleRmuSignal. Это критично: приложение работает в общем процессе
     * вендора с лимитом памяти, большие аллокации приводили к OOM.
     */
    private static void fillFromLog(Context ctx, JSONObject o) throws Exception {
        Scan scan = scanLog();
        if (scan.hex190 != null) {
            byte[] d = hexBytes(scan.hex190);
            int vRaw = bits(d, 7, 13);
            if (vRaw > 0 && vRaw < 0x1ffe) o.put("packVoltageCan", round(vRaw / 10.0, 1));
        }
        if (scan.hex34c != null) {
            byte[] d = hexBytes(scan.hex34c);
            if (d.length >= 0x2c) {
                List<Integer> temps = new ArrayList<>();
                addIfValid(temps, bits(d, 0xcf, 8) - 0x28);
                addIfValid(temps, bits(d, 0xed, 8) - 0x28);
                addIfValid(temps, bits(d, 0xc7, 8) - 0x28);
                if (!temps.isEmpty()) {
                    Collections.sort(temps);
                    JSONArray arr = new JSONArray();
                    for (int v : temps) arr.put(v);
                    o.put("temps", arr);
                    o.put("tempMin", temps.get(0));
                    o.put("tempMax", temps.get(temps.size() - 1));
                    double sum = 0;
                    for (int v : temps) sum += v;
                    o.put("tempAvg", round(sum / temps.size(), 1));
                    o.put("tempSensors", temps.size());
                }
                int vMin = bits(d, 0x107, 16);
                int vMax = bits(d, 0x127, 16);
                int idxMin = bits(d, 0x117, 8);
                int idxMax = bits(d, 0x137, 8);
                if (vMin > 0 && vMin < 6000 && vMax > 0 && vMax < 6000 && vMax >= vMin) {
                    o.put("cellMinMv", vMin);
                    o.put("cellMaxMv", vMax);
                    o.put("cellDeltaMv", vMax - vMin);
                    if (idxMin > 0 && idxMin < 0xfe) o.put("cellMinIdx", idxMin);
                    if (idxMax > 0 && idxMax < 0xfe) o.put("cellMaxIdx", idxMax);
                    o.put("cellArrayAvailable", false);
                }
            }
        }
        if (scan.hex63a != null) {
            byte[] d = hexBytes(scan.hex63a);
            if (d.length >= 0x20) {
                int sohRaw = bits(d, 0x91, 10);
                if (sohRaw > 0 && sohRaw <= 1000) {
                    if (!o.has("soh")) {
                        o.put("soh", round(sohRaw / 10.0, 1));
                        o.put("sohSource", "BMS 63A");
                    }
                    o.put("sohFrame", round(sohRaw / 10.0, 1));
                }
            }
        }
        if (scan.cells != null) o.put("cellsTotal", Integer.parseInt(scan.cells));
        if (scan.insulation != null) {
            int kohm = Integer.parseInt(scan.insulation);
            o.put("insulationMOhm", round(kohm / 1000.0, 1));
        }
        if (scan.current != null && scan.voltage != null) {
            try {
                double amps = (Integer.parseInt(scan.current) - 8000) / 10.0;
                double volts = Integer.parseInt(scan.voltage) / 10.0;
                o.put("packVoltage", round(volts, 1));
                o.put("packCurrent", round(amps, 1));
                o.put("packPowerKw", round(volts * amps / 1000.0, 2));
            } catch (Throwable ignored) { }
        }
        if (scan.time != null) o.put("frameTime", scan.time);

        // Среднее напряжение ячейки: напряжение пакета / число ячеек.
        try {
            Integer cellsTotal = o.has("cellsTotal") ? o.getInt("cellsTotal") : null;
            double packV = o.has("packVoltageCan") ? o.getDouble("packVoltageCan")
                    : (o.has("packVoltage") ? o.getDouble("packVoltage") : 0);
            if (cellsTotal != null && cellsTotal > 0 && packV > 0) {
                o.put("cellAvgMv", Math.round(packV * 1000.0 / cellsTotal));
                o.put("cellAvgComputed", true);
            }
        } catch (Throwable ignored) { }
    }

    /** Результат одного прохода по логу. */
    private static final class Scan {
        String hex190, hex34c, hex63a, cells, insulation, current, voltage, time;
    }

    private static final Pattern FRAME_RE = Pattern.compile(
            "on_recved_(190|34C|63A)\\b.*?(?:is\\s*:?\\s*)((?:[0-9a-fA-F]{2}[ \\t]*){32,64})");
    private static final Pattern CELLS_RE = Pattern.compile("BMS_CellNrTotGb:\\s*([0-9]{1,4})");
    private static final Pattern INS_RE = Pattern.compile("BMS_InsulationRGb:\\s*([0-9]{1,6})");
    private static final Pattern PAIR_RE = Pattern.compile(
            "TM1_BattSide_DCUIAct\\s+([0-9]{1,5}),\\s*TM1_BattSide_DCUUAct\\s+([0-9]{1,5})");
    private static final Pattern TIME_RE = Pattern.compile(
            "(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3})");

    private static Scan scanLog() {
        Scan scan = new Scan();
        RandomAccessFile f = null;
        try {
            f = new RandomAccessFile(LOG, "r");
            long end = f.length();
            byte[] buf = new byte[512 * 1024];
            int scannedChunks = 0;
            while (end > 0 && scannedChunks < 32) {
                long from = Math.max(0L, end - buf.length);
                int size = (int) (end - from);
                f.seek(from);
                int read = f.read(buf, 0, size);
                if (read <= 0) break;
                // Идём по строкам внутри буфера без split(): экономим память
                int lineStart = 0;
                for (int i = 0; i < read; i++) {
                    if (buf[i] != (byte) 10) continue;
                    if (processLine(buf, lineStart, i - lineStart, scan)) {
                        // строка обработана
                    }
                    lineStart = i + 1;
                }
                if (lineStart < read) processLine(buf, lineStart, read - lineStart, scan);
                end = from;
                scannedChunks++;
                if (scan.hex190 != null && scan.hex34c != null && scan.hex63a != null
                        && scan.cells != null && scan.insulation != null && scan.time != null) break;
            }
        } catch (OutOfMemoryError oom) {
            Booker.appendLog("[health] OOM при чтении лога, показываю что есть");
        } catch (Throwable t) {
            Booker.appendLog("[health] scan ERR " + t);
        } finally {
            if (f != null) try { f.close(); } catch (Throwable ignored) { }
        }
        return scan;
    }

    /** Быстрая проверка байтов на вхождение подстроки (без декодирования). */
    private static boolean contains(byte[] buf, int start, int len, String needle) {
        byte[] n = needle.getBytes();
        int limit = start + len - n.length;
        outer:
        for (int i = start; i <= limit; i++) {
            for (int k = 0; k < n.length; k++) {
                if (buf[i + k] != n[k]) continue outer;
            }
            return true;
        }
        return false;
    }

    private static boolean processLine(byte[] buf, int start, int len, Scan scan) {
        if (len <= 0) return false;
        try {
            if (scan.hex190 == null || scan.hex34c == null || scan.hex63a == null) {
                if (contains(buf, start, len, "on_recved_")) {
                    String line = new String(buf, start, len, "UTF-8");
                    Matcher m = FRAME_RE.matcher(line);
                    if (m.find()) {
                        String id = m.group(1).toUpperCase(Locale.ROOT);
                        if (id.equals("190") && scan.hex190 == null) scan.hex190 = m.group(2);
                        else if (id.equals("34C") && scan.hex34c == null) scan.hex34c = m.group(2);
                        else if (id.equals("63A") && scan.hex63a == null) scan.hex63a = m.group(2);
                    }
                }
            }
            if (scan.cells == null || scan.insulation == null || scan.current == null || scan.time == null) {
                if (contains(buf, start, len, "HandleRmuSignal") || contains(buf, start, len, "TM1_BattSide")) {
                    String line = new String(buf, start, len, "UTF-8");
                    if (scan.cells == null) {
                        Matcher m = CELLS_RE.matcher(line);
                        if (m.find()) scan.cells = m.group(1);
                    }
                    if (scan.insulation == null) {
                        Matcher m = INS_RE.matcher(line);
                        if (m.find()) scan.insulation = m.group(1);
                    }
                    if (scan.current == null) {
                        Matcher m = PAIR_RE.matcher(line);
                        if (m.find()) {
                            scan.current = m.group(1);
                            scan.voltage = m.group(2);
                        }
                    }
                }
            }
            if (scan.time == null) {
                Matcher m = TIME_RE.matcher(new String(buf, start, Math.min(len, 64), "UTF-8"));
                if (m.find()) scan.time = m.group(1);
            }
        } catch (Throwable ignored) { }
        return true;
    }

    private static void addIfValid(List<Integer> list, int value) {
        if (value > -60 && value < 60) list.add(value);
    }

    private static Double scaled(Context ctx, int propId, double scale) {
        Integer raw = CarProbe.readInt(ctx, propId, 0);
        if (raw == null || raw < 0) return null;
        return round(raw / scale, 1);
    }

    private static double round(double value, int decimals) {
        double factor = Math.pow(10, decimals);
        return Math.round(value * factor) / factor;
    }

    // ---- чтение лога ----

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
}
