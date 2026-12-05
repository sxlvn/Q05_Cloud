package ru.q05cloud.app;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Голосовой пакет не входит в APK: приложение скачивает две части с нашего
 * Worker, проверяет SHA-256 и распаковывает WAV в files/tts. Пока пакета нет,
 * VoiceService использует прежний Google TTS. Загрузка идёт в фоне и не
 * задерживает события/озвучку.
 */
final class VoicePack {
    private static final String PART1 = "/tts-pack-v1.part1";
    private static final String PART2 = "/tts-pack-v1.part2";
    private static final String ZIP_SHA256 = "88DDB3F92D23B2787B87EBA7DE31AA3543A3D82C2684511B6DE620BD522C28F7";
    private static final int TIMEOUT_MS = 180000;
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final String MARKER = ".ready";

    private VoicePack() { }

    static void start(Context context) {
        final Context ctx = context.getApplicationContext();
        if (!RUNNING.compareAndSet(false, true)) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    ensure(ctx);
                } catch (Throwable t) {
                    Booker.appendLog("[voicepack] ошибка: " + t);
                } finally {
                    RUNNING.set(false);
                }
            }
        }, "q05-voicepack").start();
    }

    private static void ensure(Context ctx) throws Exception {
        File files = ctx.getFilesDir();
        File tts = new File(files, "tts");
        if (new File(tts, MARKER).isFile() && new File(tts, "plug.wav").isFile()) {
            return;
        }
        // На этой машине пакет может быть уже разложен вручную в /data/local/tmp/tts.
        if (new File("/data/local/tmp/tts/plug.wav").isFile()) {
            Booker.appendLog("[voicepack] используется внешняя папка /data/local/tmp/tts");
            return;
        }
        String base = Cloud.base();
        if (base == null || !base.startsWith("https://")) {
            Booker.appendLog("[voicepack] облако не настроено");
            return;
        }
        File work = new File(files, "voicepack.tmp");
        deleteRecursive(work);
        if (!work.mkdirs()) throw new Exception("не создал временную папку");
        Booker.appendLog("[voicepack] скачиваю голосовой пакет");
        File p1 = new File(work, "part1");
        File p2 = new File(work, "part2");
        download(base + PART1, p1, "часть 1");
        download(base + PART2, p2, "часть 2");
        File zip = new File(work, "pack.zip");
        FileOutputStream out = new FileOutputStream(zip);
        try {
            copyFile(p1, out);
            copyFile(p2, out);
        } finally {
            out.close();
        }
        String hash = sha256(zip);
        if (!ZIP_SHA256.equalsIgnoreCase(hash)) {
            throw new Exception("SHA-256 не совпал: " + hash);
        }
        File unpacked = new File(work, "tts");
        if (!unpacked.mkdirs()) throw new Exception("не создал папку распаковки");
        unzip(zip, unpacked);
        if (!new File(unpacked, "plug.wav").isFile()) throw new Exception("в пакете нет plug.wav");
        int count = 0;
        File[] filesInPack = unpacked.listFiles();
        if (filesInPack != null) for (File f : filesInPack) if (f.isFile() && f.getName().endsWith(".wav")) count++;
        if (count < 300) throw new Exception("в пакете мало WAV: " + count);
        File old = new File(files, "tts.old");
        deleteRecursive(old);
        if (tts.exists() && !tts.renameTo(old)) throw new Exception("не отодвинул старую папку");
        if (!unpacked.renameTo(tts)) {
            if (old.exists()) old.renameTo(tts);
            throw new Exception("не переключил папку озвучки");
        }
        deleteRecursive(old);
        FileOutputStream marker = new FileOutputStream(new File(tts, MARKER));
        try { marker.write("v1\n".getBytes("UTF-8")); } finally { marker.close(); }
        deleteRecursive(work);
        Booker.appendLog("[voicepack] готов, WAV=" + count);
    }

    private static void unzip(File zip, File dir) throws Exception {
        ZipInputStream in = new ZipInputStream(new java.io.BufferedInputStream(new FileInputStream(zip)));
        try {
            ZipEntry e;
            byte[] buf = new byte[16384];
            while ((e = in.getNextEntry()) != null) {
                String name = e.getName();
                if (name == null || name.isEmpty() || name.contains("..") || name.startsWith("/")) continue;
                File target = new File(dir, name.replace('\\', '/'));
                if (e.isDirectory()) {
                    target.mkdirs();
                    continue;
                }
                File parent = target.getParentFile();
                if (parent != null) parent.mkdirs();
                FileOutputStream out = new FileOutputStream(target);
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } finally {
                    out.close();
                }
            }
        } finally {
            in.close();
        }
    }

    private static void download(String url, File target, String label) throws Exception {
        java.net.URL u = new URL(url);
        String host = u.getHost();
        int port = u.getPort() > 0 ? u.getPort() : ("https".equalsIgnoreCase(u.getProtocol()) ? 443 : 80);
        String path = u.getFile().isEmpty() ? "/" : u.getFile();
        InetAddress addr = Net.resolve(host);
        Socket raw = new Socket();
        SSLSocket s = null;
        InputStream in = null;
        FileOutputStream out = null;
        try {
            raw.connect(new InetSocketAddress(addr, port), 30000);
            raw.setSoTimeout(120000);
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, null, null);
            s = (SSLSocket) sc.getSocketFactory().createSocket(raw, host, port, true);
            s.setSoTimeout(120000);
            s.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.getSession())) {
                throw new Exception(label + ": сертификат не для " + host);
            }
            String req = "GET " + path + " HTTP/1.1\r\n"
                    + "Host: " + host + "\r\n"
                    + "Connection: close\r\n"
                    + "Accept-Encoding: identity\r\n\r\n";
            Traffic.VOICE.output(s.getOutputStream()).write(req.getBytes("UTF-8"));
            s.getOutputStream().flush();
            in = Traffic.VOICE.input(s.getInputStream());
            String status = readLine(in);
            if (status == null || !status.contains(" 200")) throw new Exception(label + ": " + status);
            long expected = -1L;
            String line;
            while ((line = readLine(in)) != null) {
                if (line.isEmpty()) break;
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                String name = line.substring(0, colon).trim();
                String value = line.substring(colon + 1).trim();
                if ("content-length".equalsIgnoreCase(name)) {
                    try { expected = Long.parseLong(value); } catch (Throwable ignored) { }
                }
            }
            out = new FileOutputStream(target);
            byte[] buf = new byte[65536];
            long total = 0L;
            long mark = 0L;
            int n;
            if (expected >= 0) {
                while (total < expected && (n = in.read(buf, 0, (int) Math.min(buf.length, expected - total))) > 0) {
                    out.write(buf, 0, n);
                    total += n;
                    if (total - mark >= 4L * 1024L * 1024L) {
                        mark = total;
                        Booker.appendLog("[voicepack] " + label + ": " + (total / 1024L / 1024L) + " МБ");
                    }
                }
            } else {
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    total += n;
                    if (total - mark >= 4L * 1024L * 1024L) {
                        mark = total;
                        Booker.appendLog("[voicepack] " + label + ": " + (total / 1024L / 1024L) + " МБ");
                    }
                }
            }
            out.close(); out = null;
            if (expected >= 0 && total != expected) throw new Exception(label + ": размер " + total + " вместо " + expected);
            Booker.appendLog("[voicepack] " + label + " готова, " + total + " байт");
        } finally {
            if (out != null) try { out.close(); } catch (Throwable ignored) { }
            if (in != null) try { in.close(); } catch (Throwable ignored) { }
            if (s != null) try { s.close(); } catch (Throwable ignored) { }
            try { raw.close(); } catch (Throwable ignored) { }
        }
    }

    private static String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
        }
        if (c < 0 && b.size() == 0) return null;
        return new String(b.toByteArray(), "UTF-8");
    }

    private static void copyFile(File file, FileOutputStream out) throws Exception {
        InputStream in = new FileInputStream(file);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            in.close();
        }
    }

    private static String sha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new FileInputStream(file);
        try {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } finally {
            in.close();
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteRecursive(c);
        }
        f.delete();
    }
}