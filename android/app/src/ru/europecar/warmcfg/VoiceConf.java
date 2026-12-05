package ru.q05cloud.app;

/**
 * Настройки озвучки событий. Флаги — файлами в /data/local/tmp, как у AVAS и автоброни:
 *   /data/local/tmp/voice-events : "0" — не озвучивать, иначе (или файла нет) — озвучивать
 *   /data/local/tmp/voice-out    : "outside" — говорить в наружный динамик, иначе — в салон
 */
public final class VoiceConf {

    public static final String EVENTS = "/data/local/tmp/voice-events";
    public static final String OUT = "/data/local/tmp/voice-out";
    /** Общая громкость старого формата; используется как запасное значение. */
    public static final String VOL = "/data/local/tmp/voice-vol";
    /** Раздельные громкости: салон и улица. */
    public static final String VOL_CABIN = "/data/local/tmp/voice-vol-cabin";
    public static final String VOL_OUT = "/data/local/tmp/voice-vol-out";
    /** Предупреждение об открытой двери на ходу (всегда в салон). */
    public static final String DOORS = "/data/local/tmp/voice-doors";
    /** Багажник открыт на ходу (в салон). */
    public static final String TRUNK = "/data/local/tmp/voice-trunk";
    /** Низкое давление в шинах (в салон). */
    public static final String TIRES = "/data/local/tmp/voice-tires";
    /** Флаги фраз: 4 символа «1/0» — подключено, заряжается, завершена, остановлена. */
    public static final String FLAGS = "/data/local/tmp/voice-flags";
    /** Расписание озвучки событий зарядки: 0/1, начало и конец в минутах суток. */
    public static final String CHARGE_SCHEDULE_ON = "/data/local/tmp/voice-charge-schedule-on";
    public static final String CHARGE_START = "/data/local/tmp/voice-charge-schedule-start";
    public static final String CHARGE_END = "/data/local/tmp/voice-charge-schedule-end";

    private VoiceConf() { }

    private static int index(String ev) {
        if (ChargeWatch.EV_PLUG.equals(ev)) return 0;
        if (ChargeWatch.EV_START.equals(ev)) return 1;
        if (ChargeWatch.EV_END.equals(ev)) return 2;
        if (ChargeWatch.EV_CUT.equals(ev)) return 3;
        return -1;
    }

    private static String flags() {
        String f = Booker.sh("cat " + FLAGS + " 2>/dev/null").trim();
        if (f.length() < 4) f = "1111";
        return f;
    }

    /** Включена ли конкретная фраза (с учётом общего тумблера). */
    public static boolean eventOn(String ev) {
        if (!eventsOn()) return false;
        int i = index(ev);
        if (i < 0) return true;
        return flags().charAt(i) != '0';
    }

    public static void setEventOnAsync(final String ev, final boolean on) {
        Booker.bg(new Runnable() {
            public void run() { setEventOn(ev, on); }
        });
    }

    public static void setEventOn(String ev, boolean on) {
        int i = index(ev);
        if (i < 0) return;
        char[] c = flags().toCharArray();
        c[i] = on ? '1' : '0';
        Booker.sh("echo " + new String(c) + " > " + FLAGS + "; chmod 666 " + FLAGS);
    }

    public static String flagsInfo() {
        String f = flags();
        return "plug=" + f.charAt(0) + " start=" + f.charAt(1)
                + " end=" + f.charAt(2) + " cut=" + f.charAt(3);
    }

    /** Громкость для выбранного направления, 5..100. */
    public static int volume(boolean outside) {
        String path = outside ? VOL_OUT : VOL_CABIN;
        String v = Booker.sh("cat " + path + " 2>/dev/null").trim();
        if (v.isEmpty()) v = Booker.sh("cat " + VOL + " 2>/dev/null").trim();
        try {
            int n = Integer.parseInt(v);
            return n < 5 ? 5 : (n > 100 ? 100 : n);
        } catch (Throwable t) {
            return 5;
        }
    }

    /** Старое API: громкость текущего направления. */
    public static int volume() {
        return volume(outside());
    }

    public static void setVolumeCabinAsync(final int pct) {
        Booker.bg(new Runnable() {
            public void run() { setVolume(false, pct); }
        });
    }

    public static void setVolumeOutsideAsync(final int pct) {
        Booker.bg(new Runnable() {
            public void run() { setVolume(true, pct); }
        });
    }

    public static void setVolume(boolean outside, int pct) {
        if (pct < 5) pct = 5;
        if (pct > 100) pct = 100;
        String path = outside ? VOL_OUT : VOL_CABIN;
        Booker.sh("echo " + pct + " > " + path + "; chmod 666 " + path);
    }

    /** Старое API: задать громкость текущего направления. */
    public static void setVolume(int pct) {
        setVolume(outside(), pct);
    }

    public static float volumeF(boolean outside) {
        return volume(outside) / 100f;
    }

    public static float volumeF() {
        return volumeF(outside());
    }

    /** Озвучивать события (по умолчанию включено, как было в машине). */
    public static boolean eventsOn() {
        return !"0".equals(Booker.sh("cat " + EVENTS + " 2>/dev/null").trim());
    }

    public static void setEventsOnAsync(final boolean on) {
        Booker.bg(new Runnable() {
            public void run() { setEventsOn(on); }
        });
    }

    public static void setEventsOn(boolean on) {
        Booker.sh("echo " + (on ? "1" : "0") + " > " + EVENTS + "; chmod 666 " + EVENTS);
    }

    /** true — наружный динамик, false — салон. */
    public static boolean outside() {
        return "outside".equals(Booker.sh("cat " + OUT + " 2>/dev/null").trim());
    }

    /** Озвучивать открытую дверь на ходу (по умолчанию включено, только салон). */
    public static boolean doorsOn() {
        return !"0".equals(Booker.sh("cat " + DOORS + " 2>/dev/null").trim());
    }

    public static void setDoorsOnAsync(final boolean on) {
        Booker.bg(new Runnable() {
            public void run() { setDoorsOn(on); }
        });
    }

    public static void setDoorsOn(boolean on) {
        Booker.sh("echo " + (on ? "1" : "0") + " > " + DOORS + "; chmod 666 " + DOORS);
    }

    public static boolean trunkOn() {
        return !"0".equals(Booker.sh("cat " + TRUNK + " 2>/dev/null").trim());
    }

    public static void setTrunkOn(boolean on) {
        Booker.sh("echo " + (on ? "1" : "0") + " > " + TRUNK + "; chmod 666 " + TRUNK);
    }

    public static void setTrunkOnAsync(final boolean on) {
        Booker.bg(new Runnable() {
            public void run() { setTrunkOn(on); }
        });
    }

    public static boolean tiresOn() {
        return !"0".equals(Booker.sh("cat " + TIRES + " 2>/dev/null").trim());
    }

    public static void setTiresOn(boolean on) {
        Booker.sh("echo " + (on ? "1" : "0") + " > " + TIRES + "; chmod 666 " + TIRES);
    }

    public static void setTiresOnAsync(final boolean on) {
        Booker.bg(new Runnable() {
            public void run() { setTiresOn(on); }
        });
    }

    public static void setOutsideAsync(final boolean outside) {
        Booker.bg(new Runnable() {
            public void run() { setOutside(outside); }
        });
    }

    public static void setOutside(boolean outside) {
        Booker.sh("echo " + (outside ? "outside" : "cabin") + " > " + OUT + "; chmod 666 " + OUT);
    }

    /** Адрес шины для озвучки событий. */
    public static boolean chargeScheduleOn() {
        return "1".equals(Booker.sh("cat " + CHARGE_SCHEDULE_ON + " 2>/dev/null").trim());
    }

    public static int chargeScheduleStart() {
        return clampMinutes(readInt(CHARGE_START, 8 * 60));
    }

    public static int chargeScheduleEnd() {
        return clampMinutes(readInt(CHARGE_END, 23 * 60));
    }

    private static int readInt(String path, int fallback) {
        try {
            return Integer.parseInt(Booker.sh("cat " + path + " 2>/dev/null").trim());
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static int clampMinutes(int value) {
        return value < 0 ? 0 : (value > 1439 ? 1439 : value);
    }

    public static void setChargeScheduleOnAsync(final boolean on) {
        Booker.bg(new Runnable() { public void run() { setChargeScheduleOn(on); } });
    }

    public static void setChargeScheduleOn(boolean on) {
        Booker.sh("echo " + (on ? "1" : "0") + " > " + CHARGE_SCHEDULE_ON + "; chmod 666 " + CHARGE_SCHEDULE_ON);
    }

    public static void setChargeStartAsync(final int minutes) {
        Booker.bg(new Runnable() { public void run() { setChargeStart(minutes); } });
    }

    public static void setChargeStart(int minutes) {
        int v = clampMinutes(minutes);
        Booker.sh("echo " + v + " > " + CHARGE_START + "; chmod 666 " + CHARGE_START);
    }

    public static void setChargeEndAsync(final int minutes) {
        Booker.bg(new Runnable() { public void run() { setChargeEnd(minutes); } });
    }

    public static void setChargeEnd(int minutes) {
        int v = clampMinutes(minutes);
        Booker.sh("echo " + v + " > " + CHARGE_END + "; chmod 666 " + CHARGE_END);
    }

    /** Разрешено ли озвучивать событие зарядки сейчас: [start, end), с переходом через полночь. */
    public static boolean chargeScheduleAllowsNow() {
        if (!chargeScheduleOn()) return true;
        java.util.Calendar c = java.util.Calendar.getInstance();
        int now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
        int start = chargeScheduleStart();
        int end = chargeScheduleEnd();
        if (start == end) return true;
        if (start < end) return now >= start && now < end;
        return now >= start || now < end;
    }

    public static String bus() {
        return outside() ? Speech.BUS_OUTSIDE : Speech.BUS_CABIN;
    }
}
