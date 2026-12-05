package ru.q05cloud.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Поездки и расход.
 *
 * Источники (только чтение):
 *  - виртуальные алиасы polymeric 1101/1014 (те же, что использует демон
 *    стороннего приложения 4.0.0 в get_trip_energy);
 *  - системные свойства car_service: PERF_ODOMETER 0x11600204,
 *    IP_CLUSTER_FUEL_CONSUMPTION 0x214035d1, RANGE_REMAINING 0x11600308.
 *
 * Классификация распределения энергии взята из его же кода (метод f(Object)):
 *   v2l_pct, hvac_pct, drive_pct, appliances_pct (значения в ‰ → %,
 *   индексы массива: 0=V2L, 1=климат, 2=движение, 3=приборы).
 *
 * Масштабы (из его кода): расход = (raw-200)/10 (˗20..99.9), скорость 0..300,
 * пробег 0..20000, время 0..100000 минут.
 */
final class TripInfo {

    private static final String CACHE = "q05-trips.json";

    private static final int P_ODOMETER = 0x11600204;
    private static final int P_INSTANT_CONSUMPTION = 0x214035d1;
    private static final int P_RANGE = 0x11600308;

    private TripInfo() { }

    // ---------- кэш и отчёт ----------

    // Временные данные держим только в оперативной памяти: без записи на диск.
    private static volatile String memJson = "";

    static String refresh(Context ctx) {
        try {
            memJson = build(ctx).toString();
        } catch (Throwable t) {
            Booker.appendLog("[trips] refresh ERR " + t);
        }
        return memJson;
    }

    static String cached(Context ctx) {
        return memJson;
    }

    static String report(Context ctx) {
        try {
            JSONObject o = new JSONObject(refresh(ctx));
            StringBuilder sb = new StringBuilder("Поездки и расход");
            JSONObject life = o.optJSONObject("lifetime");
            if (life != null && !life.isNull("avgKwh100km")) {
                sb.append("\nРасход (накопленный): ").append(life.optDouble("avgKwh100km", Double.NaN))
                        .append(" кВт·ч/100 км");
            }
            if (o.has("odometerKm")) sb.append("\nПробег: ").append(o.optDouble("odometerKm", Double.NaN)).append(" км");
            return sb.toString();
        } catch (Throwable t) {
            return "Поездки: нет данных";
        }
    }

    // ---------- сбор данных ----------

    static JSONObject build(Context ctx) {
        JSONObject root = new JSONObject();
        try {
            root.put("ts", System.currentTimeMillis() / 1000);
            try { root.put("soc", VCar.soc()); } catch (Throwable ignored) { }

            Float rangeF = CarProbe.readFloat(ctx, P_RANGE, 0);
            Double range = rangeF == null ? null : rangeF.doubleValue();
            if (range != null && range > 0 && range < 2000) root.put("rangeKm", round(range, 0));

            Float odoF = CarProbe.readFloat(ctx, P_ODOMETER, 0);
            Double odometer = odoF == null ? null : odoF.doubleValue();
            if (odometer == null) {
                Double all = value(ctx, 2000000, "vc_alias_journey_all_distance", null);
                if (all != null) {
                    odometer = all;
                    root.put("odometerSource", "vc_alias_journey_all_distance");
                }
            }
            if (odometer != null && odometer > 0 && odometer < 2000000) {
                root.put("odometerKm", round(odometer, 1));
                root.put("odometerSource", "PERF_ODOMETER 0x11600204");
            }
            Integer instant = CarProbe.readInt(ctx, P_INSTANT_CONSUMPTION, 0);
            if (instant != null && instant >= 0 && instant < 2000) {
                root.put("instantRaw", instant);
            }

            // ---- Поездка (текущая) ----
            JSONObject trip = new JSONObject();
            Double dist = value(ctx, 20000, "vc_alias_this_journey_drive_distance", null);
            if (dist != null) trip.put("distanceKm", round(dist, 1));
            Integer minutes = intValue(ctx, 100000,
                    "vc_alias_this_journey_drive_time_minute",
                    "vc_alias_this_electric_driving_time_without_range_extender");
            if (minutes != null) trip.put("timeMin", minutes);
            Double speed = speedValue(ctx, "vc_alias_this_journey_average_speed");
            if (speed == null && dist != null && minutes != null && minutes > 0) {
                speed = dist / (minutes / 60.0);
                trip.put("avgSpeedComputed", true);
            }
            if (speed != null) trip.put("avgSpeedKmh", round(speed, 1));
            Double cons = consumption(ctx,
                    "vc_alias_this_journey_average_electric_consumption",
                    "vc_alias_this_journey_average_energy_consumption");
            if (cons != null) trip.put("avgKwh100km", round(cons, 1));
            addDistribution(ctx, trip, "vc_alias_this_consumption_distribution",
                    dist, cons);
            if (cons != null && cons > 0) trip.put("kmPerKwh", round(100.0 / cons, 1));
            if (trip.length() > 0) root.put("trip", trip);

            // ---- После последней зарядки ----
            JSONObject since = new JSONObject();
            Double sDist = value(ctx, 20000, "vc_alias_journey_supplement_elec_distance", null);
            if (sDist != null) since.put("distanceKm", round(sDist, 1));
            Integer sMin = intValue(ctx, 100000,
                    "vc_alias_journey_supplement_elec_time",
                    "vc_alias_journey_supplement_energy_time");
            if (sMin != null) since.put("timeMin", sMin);
            Double sSpeed = speedValue(ctx, "vc_alias_journey_supplement_energy_speed");
            if (sSpeed == null && sDist != null && sMin != null && sMin > 0) {
                sSpeed = sDist / (sMin / 60.0);
                since.put("avgSpeedComputed", true);
            }
            if (sSpeed != null) since.put("avgSpeedKmh", round(sSpeed, 1));
            Double sCons = consumption(ctx, "vc_alias_journey_supplement_elec", null);
            if (sCons != null) {
                since.put("avgKwh100km", round(sCons, 1));
                if (sCons > 0) since.put("kmPerKwh", round(100.0 / sCons, 1));
            }
            addDistribution(ctx, since, "vc_alias_supplement_consumption_distribution",
                    sDist, sCons);
            if (since.length() > 0) root.put("sinceCharge", since);

            // ---- Сброс (счётчик поездок) ----
            JSONObject reset = new JSONObject();
            Double rDist = value(ctx, 20000, "vc_alias_subtotal_mileage_without_range_extender",
                    "vc_alias_subtotal_journey_drive_distance");
            if (rDist != null) reset.put("distanceKm", round(rDist, 1));
            Integer rMin = intValue(ctx, 100000,
                    "vc_alias_subtotal_mileage_driving_time_without_range_extender", null);
            if (rMin == null) {
                Double rHours = value(ctx, 100000, "vc_alias_subtotal_journey_drive_time_hour", null);
                if (rHours != null) rMin = (int) Math.round(rHours * 60);
            }
            if (rMin != null) reset.put("timeMin", rMin);
            Double rSpeed = speedValue(ctx, "vc_alias_subtotal_journey_average_speed");
            if (rSpeed == null && rDist != null && rMin != null && rMin > 0) {
                rSpeed = rDist / (rMin / 60.0);
                reset.put("avgSpeedComputed", true);
            }
            if (rSpeed != null) reset.put("avgSpeedKmh", round(rSpeed, 1));
            Double rCons = consumption(ctx,
                    "vc_alias_subtotal_journey_average_electric_consumption",
                    "vc_alias_subtotal_journey_average_electric_consumption_new");
            if (rCons != null) {
                reset.put("avgKwh100km", round(rCons, 1));
                if (rCons > 0) reset.put("kmPerKwh", round(100.0 / rCons, 1));
            }
            addDistribution(ctx, reset, "vc_alias_subtotal_consumption_distribution",
                    rDist, rCons);
            if (reset.length() > 0) root.put("reset", reset);

            // ---- Накопленный (long term) ----
            JSONObject life = new JSONObject();
            Double lDist = value(ctx, 20000, "vc_alias_long_term_journey_drive_distance", null);
            if (lDist != null) life.put("distanceKm", round(lDist, 1));
            Integer lMin = intValue(ctx, 100000, "vc_alias_journey_long_elec_time", null);
            if (lMin != null) life.put("timeMin", lMin);
            Double lSpeed = null;
            if (lDist != null && lMin != null && lMin > 0) {
                lSpeed = lDist / (lMin / 60.0);
                life.put("avgSpeedComputed", true);
            }
            if (lSpeed != null) life.put("avgSpeedKmh", round(lSpeed, 1));
            Double lCons = consumption(ctx,
                    "vc_alias_long_term_journey_average_electric_consumption",
                    "vc_alias_long_term_journey_average_electric_consumption_new");
            if (lCons != null) {
                life.put("avgKwh100km", round(lCons, 1));
                if (lCons > 0) life.put("kmPerKwh", round(100.0 / lCons, 1));
            }
            addDistribution(ctx, life, "vc_alias_long_consumption_distribution",
                    lDist, lCons);
            if (life.length() > 0) root.put("lifetime", life);

            // Эффективность на 1 кВт·ч: берём период, где есть расход
            JSONObject efficiency = null;
            if (!life.isNull("kmPerKwh")) efficiency = new JSONObject().put("kmPerKwh", life.get("kmPerKwh"));
            else if (!trip.isNull("kmPerKwh")) efficiency = new JSONObject().put("kmPerKwh", trip.get("kmPerKwh"));
            if (efficiency != null) {
                efficiency.put("computed", true);
                root.put("efficiency", efficiency);
            }
        } catch (Throwable t) {
            try { root.put("error", String.valueOf(t)); } catch (Throwable ignored) { }
        }
        return root;
    }

    /**
     * Распределение энергии: массив в ‰, индексы 0=V2L, 1=климат,
     * 2=движение, 3=приборы (как в f(Object) демона).
     */
    private static void addDistribution(Context ctx, JSONObject period, String alias,
                                        Double distanceKm, Double avgKwh100km) {
        try {
            Object data = Poly.aliasRaw(ctx, alias);
            if (data == null) return;
            List<Double> raw = numbers(data);
            if (raw == null || raw.size() < 4) return;
            double sum = 0;
            for (int i = 0; i < 4; i++) sum += Math.abs(raw.get(i));
            if (sum <= 0) return;
            boolean permille = sum > 100;
            int[] pct = new int[4];
            for (int i = 0; i < 4; i++) {
                double v = Math.abs(raw.get(i));
                int value = (int) Math.round(permille ? v * 0.1 : v);
                pct[i] = Math.max(0, Math.min(100, value));
            }
            // Порядок и названия как в штатном ГУ: Разряд, A/C, Привод, Электро
            JSONObject d = new JSONObject();
            d.put("discharge", pct[0]);
            d.put("ac", pct[1]);
            d.put("drive", pct[2]);
            d.put("electronics", pct[3]);
            d.put("raw", new JSONArray(raw.subList(0, 4)));
            // Абсолютные кВт·ч по категориям — только если период тот же и
            // известна суммарная энергия этого периода.
            if (distanceKm != null && avgKwh100km != null && distanceKm > 0 && avgKwh100km > 0) {
                double total = distanceKm * avgKwh100km / 100.0;
                d.put("totalKwh", round(total, 2));
                d.put("totalComputed", true);
                JSONObject kwh = new JSONObject();
                kwh.put("discharge", round(total * pct[0] / 100.0, 2));
                kwh.put("ac", round(total * pct[1] / 100.0, 2));
                kwh.put("drive", round(total * pct[2] / 100.0, 2));
                kwh.put("electronics", round(total * pct[3] / 100.0, 2));
                d.put("kwh", kwh);
            }
            period.put("distribution", d);
        } catch (Throwable t) {
            Booker.appendLog("[trips] distribution ERR " + t);
        }
    }

    private static List<Double> numbers(Object data) {
        try {
            List<Double> values = new ArrayList<>();
            if (data instanceof int[]) {
                for (int v : (int[]) data) values.add((double) v);
            } else if (data instanceof Integer[]) {
                for (Integer v : (Integer[]) data) values.add(v == null ? 0.0 : (double) v);
            } else if (data instanceof long[]) {
                for (long v : (long[]) data) values.add((double) v);
            } else if (data instanceof Long[]) {
                for (Long v : (Long[]) data) values.add(v == null ? 0.0 : (double) v);
            } else if (data instanceof float[]) {
                for (float v : (float[]) data) values.add((double) v);
            } else if (data instanceof double[]) {
                for (double v : (double[]) data) values.add(v);
            } else if (data instanceof List) {
                for (Object item : (List<?>) data) values.add(parseNumber(item));
            } else {
                String text = String.valueOf(data);
                if (text.startsWith("[") && text.endsWith("]")) {
                    text = text.substring(1, text.length() - 1);
                }
                for (String part : text.split("[,;\\s]+")) {
                    if (part.isEmpty()) continue;
                    try { values.add(Double.parseDouble(part.replace(',', '.'))); } catch (Throwable ignored) { }
                }
            }
            return values.isEmpty() ? null : values;
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------- алиасы ----------

    private static Double value(Context ctx, double max, String primary, String fallback) {
        Double v = number(ctx, primary);
        if (v != null && v >= 0 && v <= max) return v;
        if (fallback != null) {
            v = number(ctx, fallback);
            if (v != null && v >= 0 && v <= max) return v;
        }
        return null;
    }

    private static Integer intValue(Context ctx, int max, String primary, String fallback) {
        Double v = value(ctx, max, primary, fallback);
        return v == null ? null : (int) Math.round(v);
    }

    private static Double speedValue(Context ctx, String primary) {
        return value(ctx, 300, primary, null);
    }

    private static Double consumption(Context ctx, String primary, String fallback) {
        for (String alias : new String[]{primary, fallback}) {
            if (alias == null) continue;
            Double raw = number(ctx, alias);
            if (raw == null || raw < 0 || raw >= 510) continue;
            double v = round((raw - 200) / 10.0, 1);
            if (v >= -20 && v <= 99.9) return v;
        }
        return null;
    }

    private static Double number(Context ctx, String alias) {
        if (alias == null) return null;
        try {
            String raw = Poly.alias(ctx, alias);
            if (raw == null) return null;
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) return null;
            double v = Double.parseDouble(trimmed.replace(',', '.'));
            return Double.isFinite(v) ? v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static double parseNumber(Object item) {
        try {
            if (item instanceof Number) return ((Number) item).doubleValue();
            return Double.parseDouble(String.valueOf(item).trim().replace(',', '.'));
        } catch (Throwable t) {
            return 0.0;
        }
    }

    private static double round(double v, int decimals) {
        double f = Math.pow(10, decimals);
        return Math.round(v * f) / f;
    }

    // ---------- диагностика (только чтение) ----------

    static String probe(Context ctx) {
        String[] names = {
            "vc_alias_this_journey_drive_distance",
            "vc_alias_this_journey_drive_time_minute",
            "vc_alias_this_journey_average_speed",
            "vc_alias_this_journey_average_electric_consumption",
            "vc_alias_this_consumption_distribution",
            "vc_alias_journey_supplement_elec_distance",
            "vc_alias_journey_supplement_elec_time",
            "vc_alias_journey_supplement_energy_speed",
            "vc_alias_journey_supplement_consumption_distribution",
            "vc_alias_subtotal_mileage_without_range_extender",
            "vc_alias_subtotal_mileage_driving_time_without_range_extender",
            "vc_alias_subtotal_journey_average_speed",
            "vc_alias_subtotal_consumption_distribution",
            "vc_alias_long_term_journey_drive_distance",
            "vc_alias_journey_long_elec_time",
            "vc_alias_long_term_journey_average_electric_consumption",
            "vc_alias_long_consumption_distribution",
            "vc_alias_supplement_consumption_distribution",
            "vc_alias_journey_supplement_elec",
            "vc_alias_journey_supplement_energy_new",
            "vc_alias_journey_supplement_elec_new",
            "vc_alias_subtotal_journey_average_electric_consumption",
            "vc_alias_subtotal_journey_average_electric_consumption_new",
            "vc_alias_long_term_journey_average_electric_consumption_new",
            "vc_alias_journey_all_distance",
            "vc_alias_journey_energy_consumption_statistics"
        };
        for (String name : names) {
            String v;
            try { v = Poly.alias(ctx, name); } catch (Throwable t) { v = "ERR " + t; }
            Booker.appendLog("[taprobe] " + name + " = " + v);
        }
        Booker.appendLog("[taprobe] odometer=" + CarProbe.readFloat(ctx, P_ODOMETER, 0)
                + " instant=" + CarProbe.readInt(ctx, P_INSTANT_CONSUMPTION, 0)
                + " range=" + CarProbe.readFloat(ctx, P_RANGE, 0));
        return "taprobe: записано в журнал";
    }
}
