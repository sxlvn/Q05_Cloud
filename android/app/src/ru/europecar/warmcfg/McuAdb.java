package ru.q05cloud.app;

import android.content.Context;

/**
 * Включает USB-ADB через MCU (то же, что делает приложение ADB Toggle).
 * Свойство MCU 0x2141342d, значение {0, 1} = ADB включён.
 * Классы android.car.hardware.mcu.CarMcuManager в SDK нет, поэтому всё через рефлексию.
 */
public final class McuAdb {

    /** Файл-флаг: "1" (или нет файла) — включать ADB при старте, "0" — не включать. */
    public static final String CONF = "/data/local/tmp/adb-auto";

    private static final int USB_MODE_PROP = 0x2141342d;

    private McuAdb() { }

    public static boolean isEnabled() {
        String v = Booker.sh("cat " + CONF + " 2>/dev/null").trim();
        return !"0".equals(v);
    }

    public static void setEnabledAsync(final boolean on) {
        Booker.bg(new Runnable() {
            public void run() { setEnabled(on); }
        });
    }

    public static void setEnabled(boolean on) {
        Booker.sh("echo " + (on ? "1" : "0") + " > " + CONF + "; chmod 666 " + CONF);
    }

    public static String enable(Context ctx) {
        for (int attempt = 1; attempt <= 5; attempt++) {
            try {
                Object mcu = CarLink.manager(ctx, "mcu");
                if (mcu == null) {
                    Thread.sleep(3000);
                    continue;
                }
                mcu.getClass().getMethod("setIntVecProperty", int.class, Integer[].class)
                        .invoke(mcu, USB_MODE_PROP, new Integer[]{0, 1});
                return "ADB включён (попытка " + attempt + ")";
            } catch (Throwable t) {
                try { Thread.sleep(3000); } catch (InterruptedException ignored) { }
            }
        }
        return "не удалось включить ADB через MCU";
    }
}
