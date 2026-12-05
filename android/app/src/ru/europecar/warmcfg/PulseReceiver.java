package ru.q05cloud.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Приёмник импульса: просыпаемся, поднимаем сервис и канал, планируем следующий. */
public class PulseReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        try { Booker.init(ctx); } catch (Throwable ignored) { }
        boolean backup = intent != null && "ru.q05cloud.app.BACKUP".equals(intent.getAction());
        if (backup) {
            // Страховочный сигнал: сервис мог умереть — поднимаем, но точный
            // импульс не перепланируем (он живёт своей цепочкой).
            try { RemoteService.start(ctx); } catch (Throwable ignored) { }
            return;
        }
        Booker.appendLog("[pulse] просыпаюсь");
        try { SocGuard.refresh(ctx); } catch (Throwable ignored) { }
        try { Pulse.schedule(ctx); } catch (Throwable ignored) { }
        if (SocGuard.blocked(ctx)) {
            Booker.appendLog("[pulse] заряд " + SocGuard.known(ctx) + "% — машину не бужу");
            return;
        }
        try { RemoteService.start(ctx); } catch (Throwable ignored) { }
        try { WakeChannel.start(ctx); } catch (Throwable ignored) { }
    }
}
