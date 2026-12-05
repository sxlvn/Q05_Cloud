package ru.q05cloud.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Приёмник сторожа: по будильнику и по событиям питания проверяет озвучку. */
public class WatchReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        VoiceService.ensureRunning(ctx);
    }
}
