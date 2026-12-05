package ru.q05cloud.app;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Автоматизация брони подогрева батареи через UI штатного приложения. */
public final class Booker {

    private static final ExecutorService BG = Executors.newSingleThreadExecutor();

    /** Фоновая очередь для файловых/root-операций из UI. */
    public static void bg(Runnable r) { BG.execute(r); }

    public static final String UI_XML = "/sdcard/ui_auto.xml";
    public static final String LOG = "/data/local/tmp/book.log";
    /** Рабочий файл журнала: приватный каталог приложения, куда запись
     *  разрешена (в /data/local/tmp системному приложению SELinux писать
     *  не даёт — журнал из-за этого «замирал»). */
    private static java.io.File logFile;

    public static synchronized void init(android.content.Context ctx) {
        try {
            if (logFile == null && ctx != null) {
                logFile = new java.io.File(ctx.getFilesDir(), "book.log");
            }
        } catch (Throwable ignored) { }
    }

    public static java.io.File logFile() {
        return logFile != null ? logFile : new java.io.File(LOG);
    }

    /** Перевернуть строки: журнал показываем сверху новые. */
    public static String reverseLines(String text) {
        if (text == null || text.isEmpty()) return "";
        String[] parts = text.split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = parts.length - 1; i >= 0; i--) {
            sb.append(parts[i]);
            if (i > 0) sb.append('\n');
        }
        return sb.toString();
    }
    public static final String AUTO_FLAG = "/data/local/tmp/autobook";
    public static final String BOOK_CACHE = "/data/local/tmp/book_cache";

    private Booker() { }

    /** Включена ли автобронь (по умолчанию — да). */
    public static boolean isAutoEnabled() {
        String v = sh("cat " + AUTO_FLAG + " 2>/dev/null").trim();
        return !"0".equals(v);
    }

    public static void setAutoEnabled(boolean on) {
        sh("echo " + (on ? "1" : "0") + " > " + AUTO_FLAG + "; chmod 666 " + AUTO_FLAG);
    }

    /** Жёсткий лимит на shell-команду: зависший вызов не должен останавливать опрос. */
    private static final long SH_TIMEOUT_MS = 8000;

    public static String sh(String cmd) {
        String direct = directRead(cmd);
        if (direct != null) return direct;
        final StringBuilder out = new StringBuilder();
        Process p = null;
        try {
            // timeout 7 — на случай, если процесс не реагирует на destroy
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", "timeout 7 sh -c '" + cmd.replace("'", "'\\''") + "' 2>&1"});
            final Process proc = p;
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream()));
                        String line;
                        while ((line = r.readLine()) != null) out.append(line).append('\n');
                        r.close();
                    } catch (Throwable ignored) { }
                }
            });
            reader.setDaemon(true);
            reader.start();
            reader.join(SH_TIMEOUT_MS);
            if (reader.isAlive()) {
                proc.destroy();
                out.append("\n[таймаут команды]");
            }
        } catch (Exception e) {
            out.append("ERR ").append(e.getMessage());
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) { }
            }
        }
        return out.toString().trim();
    }

    /**
     * Быстрое чтение простого «cat /path 2>/dev/null» без запуска su-процесса.
     * Возвращает null, если команда не подходит под шаблон (тогда идём через su).
     */
    private static String directRead(String cmd) {
        try {
            String c = cmd.trim();
            if (!c.startsWith("cat ")) return null;
            String rest = c.substring(4).trim();
            if (rest.endsWith("2>/dev/null")) {
                rest = rest.substring(0, rest.length() - "2>/dev/null".length()).trim();
            }
            if (rest.isEmpty() || rest.startsWith("-")) return null;
            if (rest.indexOf(' ') >= 0 || rest.indexOf('|') >= 0 || rest.indexOf('>') >= 0
                    || rest.indexOf(';') >= 0 || rest.indexOf('&') >= 0) return null;
            if (!rest.startsWith("/")) return null;
            File f = new File(rest);
            if (!f.exists()) return "";
            if (!f.canRead()) return null;
            long len = f.length();
            if (len > (1 << 20)) return null;
            FileInputStream in = new FileInputStream(f);
            try {
                byte[] buf = new byte[(int) len];
                int n = 0;
                while (n < buf.length) {
                    int r = in.read(buf, n, buf.length - n);
                    if (r <= 0) break;
                    n += r;
                }
                return new String(buf, 0, n, "UTF-8").trim();
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    static String dumpUi() {
        sh("uiautomator dump " + UI_XML + " >/dev/null 2>&1");
        return sh("cat " + UI_XML + " 2>/dev/null");
    }

    static int[] parseBounds(String b) {
        if (b == null) return null;
        Matcher m = Pattern.compile("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]").matcher(b);
        if (!m.find()) return null;
        int x1 = Integer.parseInt(m.group(1)), y1 = Integer.parseInt(m.group(2));
        int x2 = Integer.parseInt(m.group(3)), y2 = Integer.parseInt(m.group(4));
        return new int[]{(x1 + x2) / 2, (y1 + y2) / 2};
    }

    static String[] find(String text, boolean byDesc) {
        String xml = dumpUi();
        if (xml.isEmpty()) return null;
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(new StringReader(xml));
            int ev;
            while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (ev != XmlPullParser.START_TAG) continue;
                String v = p.getAttributeValue(null, byDesc ? "content-desc" : "text");
                if (text.equals(v)) {
                    int[] xy = parseBounds(p.getAttributeValue(null, "bounds"));
                    if (xy != null) return new String[]{String.valueOf(xy[0]), String.valueOf(xy[1])};
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    static boolean tap(String text, boolean byDesc, int tries) {
        for (int i = 0; i < tries; i++) {
            String[] xy = find(text, byDesc);
            if (xy != null) {
                sh("input tap " + xy[0] + " " + xy[1]);
                return true;
            }
            sleep(1200);
        }
        return false;
    }

    /** pkg/Activity того, что сейчас на экране (чтобы вернуть пользователя обратно). */
    public static String foreground() {
        String out = sh("dumpsys activity activities | grep mResumedActivity | head -1");
        Matcher m = Pattern.compile("(\\S+)/(\\S+?)\\s").matcher(out);
        if (m.find()) {
            String pkg = m.group(1);
            String cls = m.group(2);
            if (cls.startsWith(".")) cls = pkg + cls;
            return pkg + "/" + cls;
        }
        return null;
    }

    public static void restore(String comp) {
        if (comp == null || comp.isEmpty()) return;
        if (comp.contains("vehiclecenter")) return;
        sh("am start -n " + comp);
    }

    /** Последняя задача в 4G: {время триггера, возраст записи в секундах} или null. */
    public static long[] lastJob() {
        String line = sh("logcat -d -b all -v time | grep 'serFrom 4g job' | tail -1");
        if (line.isEmpty()) return null;
        Matcher tm = Pattern.compile("^(\\d\\d-\\d\\d) (\\d\\d:\\d\\d:\\d\\d)").matcher(line);
        Matcher jm = Pattern.compile("mSingleUseTriggerTime=(\\d+)").matcher(line);
        if (!jm.find()) return null;
        long trigger = Long.parseLong(jm.group(1));
        long age = -1;
        if (tm.find()) {
            try {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm:ss",
                        java.util.Locale.US);
                long t = f.parse(tm.group(1) + " " + tm.group(2)).getTime();
                age = (System.currentTimeMillis() - t) / 1000;
            } catch (Throwable ignored) { }
        }
        return new long[]{trigger, age};
    }

    /** Файл с временем выезда «ЧЧ:ММ» (по умолчанию 09:30). */
    public static final String TIME_CONF = "/data/local/tmp/book-time";
    /** Последняя поставленная бронью (мс), пишется при успехе через API. */
    public static final String LAST_BOOK = "/data/local/tmp/book-last";

    public static String departureHHmm() {
        String v = sh("cat " + TIME_CONF + " 2>/dev/null").trim();
        return v.matches("\\d{1,2}:\\d{2}") ? v : "09:30";
    }

    public static void saveDepartureHHmm(String hhmm) {
        if (hhmm == null || !hhmm.matches("\\d{1,2}:\\d{2}")) return;
        String[] p = hhmm.split(":");
        int h = Integer.parseInt(p[0]);
        int m = Integer.parseInt(p[1]);
        if (h < 0 || h > 23 || m < 0 || m > 59) return;
        sh("printf '%s' " + hhmm + " > " + TIME_CONF + "; chmod 666 " + TIME_CONF);
    }

    /** Минимальный запас до выезда: прогрев не ставится, если ехать меньше часа. */
    public static final long MIN_LEAD_MS = 60L * 60L * 1000L;

    /** Ближайшее наступление «ЧЧ:ММ» по местному времени ГУ. */
    public static long nextDepartureMs() {
        return nextDepartureMs(departureHHmm());
    }

    public static long nextDepartureMs(String hhmm) {
        String[] hm = (hhmm != null && hhmm.matches("\\d{1,2}:\\d{2}"))
                ? hhmm.split(":") : "09:30".split(":");
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, Integer.parseInt(hm[0]));
        c.set(java.util.Calendar.MINUTE, Integer.parseInt(hm[1]));
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() <= System.currentTimeMillis()) {
            c.add(java.util.Calendar.DAY_OF_MONTH, 1);
        }
        return c.getTimeInMillis();
    }

    public static String fmtTime(long ms) {
        return new java.text.SimpleDateFormat("dd.MM в HH:mm", java.util.Locale.US)
                .format(new java.util.Date(ms));
    }

    /**
     * Снять бронь и забыть локальную отметку.
     */
    public static String cancelBooking() {
        String r = Reserve.cancelPreheat();
        sh("rm -f " + LAST_BOOK);
        return r;
    }

    /**
     * Реальное состояние брони по T-Box: время выезда (мс) или 0, если заданий нет.
     * Спрашиваем сервис (2206) и ждём новую строку `queryTboxPropertyInfo onSuccess`.
     */
    public static long bookedFromTbox() {
        long t = bookedFromTboxFresh();
        sh("echo " + t + " > " + BOOK_CACHE + "; chmod 666 " + BOOK_CACHE);
        return t;
    }

    /** Последняя известная бронь из кэша — быстро, без опроса tbox. */
    public static long bookedCached() {
        try {
            String s = sh("cat " + BOOK_CACHE + " 2>/dev/null").trim();
            return s.isEmpty() ? 0L : Long.parseLong(s);
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static long bookedFromTboxFresh() {
        String cnt0 = sh("logcat -d | grep -c 'queryTboxPropertyInfo onSuccess'").trim();
        Reserve.get();
        for (int i = 0; i < 12; i++) {
            sleep(350);
            String cnt = sh("logcat -d | grep -c 'queryTboxPropertyInfo onSuccess'").trim();
            if (cnt.isEmpty() || cnt.equals(cnt0)) continue;
            String line = sh("logcat -d | grep 'queryTboxPropertyInfo onSuccess' | tail -1");
            if (line == null || line.isEmpty()) return 0L;
            if (line.contains("\"jobs\":[]")) return 0L;
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"timeOnce\":(\\d+)").matcher(line);
            if (m.find()) {
                long t = Long.parseLong(m.group(1));
                if (t > 1_600_000_000_000L) return t;
            }
            return 0L;
        }
        return 0L;
    }

    /**
     * Бронь напрямую через polymeric_service (3.18): без тапов, без экрана.
     * Если сервис отказал — падаем на старый путь тапами.
     */
    public static String bookDirect() {
        long t0 = System.currentTimeMillis();
        long at = nextDepartureMs();
        if (at - t0 < MIN_LEAD_MS) {
            return "выезд менее 60 минут — бронь не ставлю";
        }
        String r = Reserve.setPreheat(at);
        if (r != null && r.contains("code=000000")) {
            sh("echo " + at + " > " + LAST_BOOK);
            return "бронь: " + fmtTime(at);
        }
        String fb = book(departureHHmm());
        return "API отказал (" + r + "), тапы: " + fb;
    }

    /** Ставит бронь подогрева. Координаты + проверка по логу (без uiautomator). */
    public static String book(String expectedHHmm) {
        long t0 = System.currentTimeMillis();
        String before = foreground();
        try {
            sh("logcat -c");
            sh("am start -n com.wt.vehiclecenter/.activities.VehicleCenterActivity");
            sleep(1300);

            // попытка 1: приложение уже на странице Энергии
            if (tryBook()) return done(t0);

            // попытка 2: через левое меню
            sh("input tap 203 754");
            sleep(1300);
            if (tryBook()) return done(t0);

            // попытка 3: через разметку (если вдруг работает)
            String xml = dumpUi();
            String[] card = findIn(xml, "Задайте время выезда", true);
            if (card != null) {
                sh("input tap " + card[0] + " " + card[1]);
                sleep(1500);
                String[] act = findIn(dumpUi(), "Активировать", false);
                if (act != null) sh("input tap " + act[0] + " " + act[1]);
                sleep(1500);
                if (confirmed()) return done(t0);
            }
            return "бронь не подтвердилась";
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            restore(before);
        }
    }

    private static String done(long t0) {
        return "бронь: " + bookedTime() + "  (" + (System.currentTimeMillis() - t0) / 1000 + " с)";
    }

    private static boolean tryBook() {
        sh("input tap 1683 876");   // карточка «Подогрев батареи»
        sleep(1300);
        sh("input tap 960 838");    // «Активировать»
        sleep(1600);
        return confirmed();
    }

    private static boolean confirmed() {
        return sh("logcat -d -b all | grep reserveDeepalPreheat | tail -1").contains("timeOnce");
    }

    private static String bookedTime() {
        String out = sh("logcat -d -b all | grep reserveDeepalPreheat | tail -1");
        Matcher m = Pattern.compile("timeOnce=(\\d+)").matcher(out);
        if (m.find()) {
            long t = Long.parseLong(m.group(1));
            return new java.text.SimpleDateFormat("dd.MM в HH:mm", java.util.Locale.US)
                    .format(new java.util.Date(t));
        }
        return "неизвестно";
    }

    /** Поиск узла в уже полученном XML (без нового дампа). */
    static String[] findIn(String xml, String text, boolean byDesc) {
        if (xml == null || xml.isEmpty()) return null;
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(new StringReader(xml));
            int ev;
            while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (ev != XmlPullParser.START_TAG) continue;
                String v = p.getAttributeValue(null, byDesc ? "content-desc" : "text");
                if (text.equals(v)) {
                    int[] xy = parseBounds(p.getAttributeValue(null, "bounds"));
                    if (xy != null) return new String[]{String.valueOf(xy[0]), String.valueOf(xy[1])};
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** Держим журнал в разумных рамках: не больше ~512 КБ. */
    private static void rotateIfNeeded() {
        try {
            java.io.File f = logFile();
            if (f.length() < 512 * 1024L) return;
            byte[] tail = readTailBytes(f, 256 * 1024);
            java.io.FileOutputStream out = new java.io.FileOutputStream(f, false);
            try {
                out.write(tail);
            } finally {
                out.close();
            }
        } catch (Throwable ignored) { }
    }

    /**
     * Строка журнала. Пишем напрямую в файл: он доступен на запись, а
     * запуск su на каждую строку на загруженной голове подвисал и терял
     * записи — из-за этого журнал «замирал».
     */
    public static synchronized void appendLog(String line) {
        try {
            String ts = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(new java.util.Date());
            byte[] bytes = (ts + " " + line + "\n").getBytes("UTF-8");
            java.io.FileOutputStream out = new java.io.FileOutputStream(LOG, true);
            try {
                out.write(bytes);
            } finally {
                out.close();
            }
            rotateIfNeeded();
        } catch (Throwable t) {
            try {
                String ts = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                        .format(new java.util.Date());
                sh("echo '" + ts + " " + line.replace("'", "") + "' >> " + logFile().getAbsolutePath());
            } catch (Throwable ignored) { }
        }
    }

    /**
     * Журнал новой HMI: читает и приватный файл, и старый /data/local/tmp/book.log,
     * объединяет без дублей и не удаляет ни одну из историй. Кэш строится по
     * длине/времени файлов, поэтому render не перечитывает большой файл.
     */
    private static String journalCache;
    private static long journalCacheKey = Long.MIN_VALUE;

    public static synchronized String tailJournal(int lines) {
        try {
            java.io.File app = logFile();
            java.io.File legacy = new java.io.File(LOG);
            long key = lines;
            key = key * 31 + fileKey(app);
            key = key * 31 + fileKey(legacy);
            if (journalCache != null && key == journalCacheKey) return journalCache;
            String a = readTailText(app, 96 * 1024);
            String l = readTailText(legacy, 256 * 1024);
            if (l.isEmpty()) {
                // shell_data_file не читается app UID напрямую; su-тайл разрешён и ограничен.
                l = sh("tail -n " + Math.max(lines, 600) + " " + LOG);
            }
            java.util.LinkedHashMap<String, String> uniq = new java.util.LinkedHashMap<>();
            for (String src : new String[]{a, l}) {
                for (String line : src.split("\\n")) {
                    String s = line.trim();
                    if (s.isEmpty()) continue;
                    uniq.put(s, s);
                }
            }
            java.util.List<String> all = new java.util.ArrayList<>(uniq.values());
            java.util.Collections.sort(all, new java.util.Comparator<String>() {
                public int compare(String x, String y) {
                    String tx = x.length() >= 19 ? x.substring(0, 19) : x;
                    String ty = y.length() >= 19 ? y.substring(0, 19) : y;
                    return tx.compareTo(ty);
                }
            });
            int from = Math.max(0, all.size() - lines);
            StringBuilder sb = new StringBuilder();
            for (int i = from; i < all.size(); i++) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(all.get(i));
            }
            journalCache = sb.toString();
            journalCacheKey = key;
            return journalCache;
        } catch (Throwable t) {
            return tail(lines);
        }
    }

    private static long fileKey(java.io.File f) {
        return f != null && f.exists() ? (f.length() * 31L + f.lastModified()) : 0L;
    }

    /** Tail без первого обрезанного строки. */
    private static String readTailText(java.io.File f, int maxBytes) {
        try {
            if (f == null || !f.exists() || !f.canRead()) return "";
            boolean truncated = f.length() > maxBytes;
            byte[] bytes = readTailBytes(f, maxBytes);
            String text = new String(bytes, "UTF-8");
            if (truncated) {
                int nl = text.indexOf('\n');
                if (nl >= 0) text = text.substring(nl + 1);
            }
            return text;
        } catch (Throwable t) {
            return "";
        }
    }

    /** Последние строки журнала, прочитанные напрямую из файла. */
    public static String tail(int lines) {
        try {
            java.io.File f = logFile();
            if (!f.exists()) return "";
            byte[] bytes = readTailBytes(f, 64 * 1024);
            String text = new String(bytes, "UTF-8");
            String[] parts = text.split("\n");
            int from = Math.max(0, parts.length - lines);
            StringBuilder sb = new StringBuilder();
            for (int i = from; i < parts.length; i++) {
                if (i > from) sb.append('\n');
                sb.append(parts[i]);
            }
            return sb.toString();
        } catch (Throwable t) {
            try {
                return sh("tail -" + lines + " " + logFile().getAbsolutePath());
            } catch (Throwable ignored) {
                return "";
            }
        }
    }

    /** Читает последние maxBytes байт файла. */
    private static byte[] readTailBytes(java.io.File f, int maxBytes) {
        try {
            long len = f.length();
            int size = (int) Math.min((long) maxBytes, len);
            byte[] buf = new byte[size];
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r");
            try {
                raf.seek(len - size);
                raf.readFully(buf);
            } finally {
                raf.close();
            }
            return buf;
        } catch (Throwable t) {
            return new byte[0];
        }
    }
}
