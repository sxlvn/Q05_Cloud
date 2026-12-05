package ru.q05cloud.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

/**
 * Сетевой сторож, как у демона стороннего приложения.
 *
 * В его коде есть строка «Cellular NetworkCallback.onAvailable -> waking MQTT
 * reconnect»: при смене сети MQTT-клиент сразу переподключается, а не ждёт
 * таймаута. Делаем то же для нашего канала: как только сеть появилась или
 * пропала, закрываем текущий сокет и заставляем канал переподключиться.
 */
final class NetWatch {

    private static volatile boolean started;

    private NetWatch() { }

    static void start(Context ctx) {
        if (started) return;
        started = true;
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                Booker.appendLog("[net] нет ConnectivityManager");
                return;
            }
            NetworkRequest request = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            cm.registerNetworkCallback(request, new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    Booker.appendLog("[net] сеть есть: переподключаю канал");
                    WakeChannel.nudge();
                }

                @Override
                public void onLost(Network network) {
                    Booker.appendLog("[net] сеть потеряна");
                    WakeChannel.nudge();
                }
            });
            Booker.appendLog("[net] сетевой сторож запущен");
        } catch (Throwable t) {
            Booker.appendLog("[net] ERR " + t);
        }
    }
}
