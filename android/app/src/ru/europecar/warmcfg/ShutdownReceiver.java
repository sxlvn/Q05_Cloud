package ru.q05cloud.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Момент выключения ГУ: ACTION_SHUTDOWN_HU (android и mediatek).
 * Здесь ещё можно отменить переход в IPO — так делает стороннего приложения.
 */
public class ShutdownReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        String action = intent == null ? "" : String.valueOf(intent.getAction());
        try {
            String r = Hold.apply(ctx, "выключение: " + action);
            Booker.appendLog(r);
        } catch (Throwable t) {
            Booker.appendLog("[hold] ERR " + t);
        }
    }
}
