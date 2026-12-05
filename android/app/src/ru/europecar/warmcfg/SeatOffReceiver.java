package ru.q05cloud.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Таймер сиденья: выключает подогрев и вентиляцию выбранного места. */
public class SeatOffReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        final int area = intent != null ? intent.getIntExtra("area", SeatComfort.DRIVER)
                : SeatComfort.DRIVER;
        final PendingResult pending = goAsync();
        new Thread(new Runnable() {
            public void run() {
                try {
                    String h = Air.setSeatHeatLevel(area, 0);
                    String v = Air.setSeatVentLevel(area, 0);
                    Booker.appendLog("[сиденья] таймер " + (area == 1 ? "водитель" : "пассажир")
                            + ": подогрев=" + (h != null && h.contains("code=000000") ? "выкл" : "ошибка")
                            + " вентиляция=" + (v != null && v.contains("code=000000") ? "выкл" : "ошибка"));
                } catch (Throwable t) {
                    Booker.appendLog("[сиденья] таймер: ошибка " + t);
                } finally {
                    pending.finish();
                }
            }
        }).start();
    }
}
