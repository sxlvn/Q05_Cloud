package ru.q05cloud.app;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;

import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Координаты автомобиля с GPS-приёмника головного устройства.
 *
 * Используется только штатный LocationManager:
 *  - в обычном отчёте отдаём последнюю известную точку (getLastKnownLocation);
 *  - по кнопке «Обновить координаты» делаем ОДИН запрос фикса (requestSingleUpdate),
 *    без фонового опроса и без постоянной службы.
 *
 * Приложение работает как android.uid.system и имеет ACCESS_FINE_LOCATION,
 * поэтому отдельного запроса разрешения не требуется.
 */
final class Gps {

    private static JSONObject last = null;
    private static long lastAt = 0L;

    private Gps() { }

    /** Последняя известная точка (кэш фикса или lastKnown из штатных провайдеров). */
    static JSONObject read(Context ctx) {
        long now = System.currentTimeMillis();
        if (last != null && now - lastAt <= 180000L) return last;
        Location best = lastKnown(ctx);
        if (best == null) return last;
        JSONObject json = toJson(best);
        if (json != null) {
            last = json;
            lastAt = now;
        }
        return last;
    }

    /** Один запрос свежего фикса с ожиданием до timeoutMs. */
    static JSONObject requestFix(Context ctx, long timeoutMs) {
        try {
            LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return read(ctx);
            final CountDownLatch latch = new CountDownLatch(1);
            final Location[] result = new Location[1];
            LocationListener listener = new LocationListener() {
                @Override public void onLocationChanged(Location location) {
                    if (location != null) result[0] = location;
                    latch.countDown();
                }
                @Override public void onProviderDisabled(String provider) { }
                @Override public void onProviderEnabled(String provider) { }
                @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
            };
            boolean requested = false;
            for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                try {
                    if (!lm.isProviderEnabled(provider)) continue;
                    lm.requestSingleUpdate(provider, listener, Looper.getMainLooper());
                    requested = true;
                    break;
                } catch (SecurityException se) {
                    Booker.appendLog("[gps] нет разрешения: " + se.getMessage());
                } catch (Throwable t) {
                    Booker.appendLog("[gps] requestSingleUpdate ERR " + t);
                }
            }
            if (!requested) return read(ctx);
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            try { lm.removeUpdates(listener); } catch (Throwable ignored) { }
            if (result[0] != null) {
                JSONObject json = toJson(result[0]);
                if (json != null) {
                    last = json;
                    lastAt = System.currentTimeMillis();
                    Booker.appendLog("[gps] получен фикс: " + result[0].getProvider()
                            + " точность " + Math.round(result[0].getAccuracy()) + " м");
                    return json;
                }
            }
            Booker.appendLog("[gps] свежий фикс не получен за " + timeoutMs + " мс");
        } catch (Throwable t) {
            Booker.appendLog("[gps] requestFix ERR " + t);
        }
        return read(ctx);
    }

    /** Текст ответа для команды обновления. */
    static String describe(JSONObject gps) {
        if (gps == null) return "GPS: координаты недоступны";
        return "GPS: координаты обновлены (" + gps.optDouble("lat", 0) + ", "
                + gps.optDouble("lng", 0) + ")";
    }

    private static boolean passiveRegistered = false;
    private static LocationListener passiveListener = null;

    /** Один раз подписываемся на пассивные фиксы: чужие GPS-запросы (навигация, T-Box)
     *  будут обновлять нашу кэшированную точку без собственного пробуждения приёмника. */
    static void ensurePassive(Context ctx) {
        if (passiveRegistered) return;
        try {
            final LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return;
            passiveListener = new LocationListener() {
                @Override public void onLocationChanged(Location location) {
                    if (location == null) return;
                    JSONObject json = toJson(location);
                    if (json != null) { last = json; lastAt = System.currentTimeMillis(); }
                }
                @Override public void onProviderDisabled(String provider) { }
                @Override public void onProviderEnabled(String provider) { }
                @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
            };
            lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 15000L, 5.0f,
                    passiveListener, Looper.getMainLooper());
            passiveRegistered = true;
            Booker.appendLog("[gps] пассивная подписка на фиксы включена");
        } catch (Throwable t) {
            Booker.appendLog("[gps] passive ERR " + t);
        }
    }

    private static Location lastKnown(Context ctx) {
        try {
            LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;
            Location best = null;
            List<String> providers = lm.getProviders(true);
            for (String provider : providers) {
                try {
                    Location loc = lm.getLastKnownLocation(provider);
                    if (loc == null) continue;
                    if (best == null || loc.getTime() > best.getTime()) best = loc;
                } catch (Throwable ignored) { }
            }
            return best;
        } catch (Throwable t) {
            Booker.appendLog("[gps] lastKnown ERR " + t);
            return null;
        }
    }

    private static JSONObject toJson(Location location) {
        try {
            JSONObject o = new JSONObject();
            o.put("lat", Math.round(location.getLatitude() * 1000000.0) / 1000000.0);
            o.put("lng", Math.round(location.getLongitude() * 1000000.0) / 1000000.0);
            if (location.hasAccuracy()) o.put("acc", Math.round(location.getAccuracy() * 10.0) / 10.0);
            o.put("at", location.getTime() / 1000L);
            o.put("src", location.getProvider());
            return o;
        } catch (Throwable t) {
            return null;
        }
    }
}
