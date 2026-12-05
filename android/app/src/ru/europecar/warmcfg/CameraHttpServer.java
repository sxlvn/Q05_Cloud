package ru.q05cloud.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Локальный HTTP-сервер камер — по образцу стороннего приложения RemoteDaemonService/HttpServer.
 *
 * Телефон в одной сети с ГУ открывает / или /stream и получает MJPEG напрямую,
 * без Cloudflare, без WebSocket и без аренды. Захват кадра идёт через DvrFrames;
 * при выключенном зажигании используется тот же fallback DVR/фото.
 *
 * Порт 8766 (у стороннего приложения 8765, чтобы не конфликтовать). Меняется файлом
 * /data/local/tmp/camera-http-port.
 *
 * Доступ только по ключу камеры: ?key=..., X-Camera-Key, Authorization: Bearer.
 * Ключ уже хранится в Cam (SharedPreferences q05cam) и выдаётся после включения
 * «Разрешить доступ к камерам» на экране ГУ.
 */
final class CameraHttpServer {
    private static final int DEFAULT_PORT = 8766;
    private static final String CONF = "/data/local/tmp/camera-http-port";
    private static final int FRAME_DELAY_MS = 180;
    private static final int MAX_HEADER_BYTES = 16384;
    private static final int MAX_FRAME_BYTES = 256 * 1024;
    private static final String PREF = "q05cam";
    private static final String K_PAIR_CODE = "pairCode";
    private static final String K_PAIR_TOKEN = "pairToken";

    private static volatile ServerSocket serverSocket;
    private static volatile boolean running;
    private static volatile int port = DEFAULT_PORT;
    private static Thread acceptThread;

    private CameraHttpServer() { }

    static synchronized void start(Context context) {
        if (running) return;
        final Context ctx = context.getApplicationContext();
        if (!Cam.allowed(ctx)) {
            Booker.appendLog("[camera-http] камеры не разрешены — сервер не запускаю");
            return;
        }
        String key = Cam.cameraKey(ctx);
        if (key == null || key.isEmpty()) {
            Booker.appendLog("[camera-http] нет ключа камеры");
            return;
        }
        port = readPort();
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress("0.0.0.0", port));
            serverSocket = ss;
            running = true;
            acceptThread = new Thread(new Runnable() {
                @Override public void run() { acceptLoop(ctx, ss); }
            }, "q05-camera-http");
            acceptThread.start();
            Booker.appendLog("[camera-http] слушаю 0.0.0.0:" + port
                    + " (/snapshot, /stream; ключ камеры)");
        } catch (Throwable t) {
            running = false;
            try { if (serverSocket != null) serverSocket.close(); } catch (Throwable ignored) { }
            serverSocket = null;
            Booker.appendLog("[camera-http] не запустился на " + port + ": " + t);
        }
    }

    static synchronized void stop() {
        running = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (Throwable ignored) { }
        serverSocket = null;
        acceptThread = null;
        Booker.appendLog("[camera-http] остановлен");
    }

    private static int readPort() {
        try {
            String s = Booker.sh("cat " + CONF + " 2>/dev/null").trim();
            int p = Integer.parseInt(s);
            if (p >= 1024 && p <= 65535) return p;
        } catch (Throwable ignored) { }
        return DEFAULT_PORT;
    }

    static int port() { return port; }

    static String pairingCode(Context ctx) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String code = sp.getString(K_PAIR_CODE, "");
        if (code == null || code.length() != 6) {
            code = String.format(Locale.ROOT, "%06d", new Random().nextInt(1000000));
            sp.edit().putString(K_PAIR_CODE, code).apply();
        }
        return code;
    }

    private static String pairToken(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getString(K_PAIR_TOKEN, "");
    }

    private static boolean pair(Context ctx, String code) {
        if (code == null || !pairingCode(ctx).equals(code.trim())) return false;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String token = UUID.randomUUID().toString().replace("-", "");
        String next = String.format(Locale.ROOT, "%06d", new Random().nextInt(1000000));
        sp.edit().putString(K_PAIR_TOKEN, token).putString(K_PAIR_CODE, next).apply();
        return true;
    }

    private static boolean paired(Context ctx, Map<String, String> headers) {
        String token = pairToken(ctx);
        if (token == null || token.isEmpty()) return false;
        String cookie = headers.get("cookie");
        if (cookie == null) return false;
        for (String part : cookie.split(";")) {
            int p = part.indexOf('=');
            if (p < 0) continue;
            if ("q05cam".equals(part.substring(0, p).trim())
                    && token.equals(part.substring(p + 1).trim())) return true;
        }
        return false;
    }

    private static void acceptLoop(Context ctx, ServerSocket ss) {
        while (running) {
            try {
                final Socket socket = ss.accept();
                new Thread(new Runnable() {
                    @Override public void run() { handle(ctx, socket); }
                }, "q05-camera-http-client").start();
            } catch (Throwable t) {
                if (running) Booker.appendLog("[camera-http] accept: " + t);
                if (!running) return;
                SystemClock.sleep(500L);
            }
        }
    }

    private static void handle(Context ctx, Socket socket) {
        try {
            socket.setSoTimeout(15000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            Map<String, String> headers = new HashMap<>();
            String line;
            int total = requestLine.length();
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                total += line.length();
                if (total > MAX_HEADER_BYTES) return;
                int p = line.indexOf(':');
                if (p > 0) headers.put(line.substring(0, p).trim().toLowerCase(Locale.ROOT),
                        line.substring(p + 1).trim());
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2 || !"GET".equalsIgnoreCase(parts[0])) {
                sendText(socket, 405, "text/plain; charset=utf-8", "method not allowed");
                return;
            }
            URI uri;
            try { uri = URI.create(parts[1]); } catch (Throwable t) {
                sendText(socket, 400, "text/plain; charset=utf-8", "bad request");
                return;
            }
            String path = uri.getPath() == null ? "/" : uri.getPath();
            Map<String, String> query = parseQuery(uri.getRawQuery());
            pairingCode(ctx);
            if (path.equals("/pair")) {
                if (pair(ctx, query.get("code"))) {
                    String token = pairToken(ctx);
                    sendRedirect(socket, "/", "q05cam=" + token + "; Path=/; HttpOnly; SameSite=Lax; Max-Age=2592000");
                } else {
                    sendText(socket, 200, "text/html; charset=utf-8", pairPage("Неверный код"));
                }
                return;
            }
            boolean isPaired = paired(ctx, headers);
            String key = Cam.key(ctx);
            if (!path.equals("/") && !path.equals("/index.html") && !isPaired) {
                String got = query.get("key");
                if (got == null) got = headers.get("x-camera-key");
                if (got == null) {
                    String auth = headers.get("authorization");
                    if (auth != null && auth.startsWith("Bearer ")) got = auth.substring(7).trim();
                }
                if (key == null || key.isEmpty() || got == null || !key.equals(got)) {
                    sendText(socket, 401, "text/plain; charset=utf-8", "unauthorized");
                    return;
                }
            }
            if (path.equals("/") || path.equals("/index.html")) {
                sendText(socket, 200, "text/html; charset=utf-8", isPaired ? viewPage() : pairPage(""));
                return;
            }
            DvrFrames.View view;
            try { view = DvrFrames.View.valueOf(query.getOrDefault("view", "overview")
                    .toUpperCase(Locale.ROOT)); }
            catch (Throwable t) { view = DvrFrames.View.OVERVIEW; }
            boolean ignitionOff = Boolean.FALSE.equals(Body.ignitionOn(ctx));
            if (path.equals("/snapshot") || path.equals("/snapshot.jpg")) {
                byte[] jpeg = grab(ctx, view, ignitionOff);
                if (jpeg == null) { sendText(socket, 503, "text/plain; charset=utf-8", "no frame"); return; }
                sendJpeg(socket, jpeg);
                return;
            }
            if (path.equals("/stream") || path.equals("/stream.mjpg")) {
                stream(ctx, socket, view, ignitionOff);
                return;
            }
            sendText(socket, 404, "text/plain; charset=utf-8", "not found");
        } catch (Throwable t) {
            // телефон отключился / таймаут — это нормальный конец потока
        } finally {
            try { socket.close(); } catch (Throwable ignored) { }
        }
    }

    private static byte[] grab(Context ctx, DvrFrames.View view, boolean ignitionOff) {
        try {
            byte[] jpeg = CameraFrames.capture(ctx, view, ignitionOff);
            if (jpeg == null) return null;
            byte[] compact = compact(jpeg, view);
            return compact != null ? compact : jpeg;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void stream(Context ctx, Socket socket, DvrFrames.View view, boolean ignitionOff) throws IOException {
        OutputStream out = socket.getOutputStream();
        out.write(("HTTP/1.1 200 OK\r\n"
                + "Content-Type: multipart/x-mixed-replace; boundary=--frame\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Cache-Control: no-cache, no-store, must-revalidate\r\n"
                + "Pragma: no-cache\r\n"
                + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        while (running) {
            byte[] jpeg = grab(ctx, view, ignitionOff);
            if (jpeg != null && jpeg.length > 0 && jpeg.length <= MAX_FRAME_BYTES) {
                out.write(("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: "
                        + jpeg.length + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(jpeg);
                out.write("\r\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            try { Thread.sleep(FRAME_DELAY_MS); } catch (InterruptedException e) { return; }
        }
    }

    private static byte[] compact(byte[] jpeg, DvrFrames.View view) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
            if (bounds.outWidth <= 0) return jpeg;
            int sample = 1;
            if (view == DvrFrames.View.OVERVIEW && bounds.outWidth > 960) sample = 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, opts);
            if (bmp == null) return jpeg;
            try {
                if (view == DvrFrames.View.OVERVIEW && bmp.getWidth() > 640) {
                    int h = Math.max(1, bmp.getHeight() * 640 / bmp.getWidth());
                    Bitmap scaled = Bitmap.createScaledBitmap(bmp, 640, h, true);
                    try {
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        scaled.compress(Bitmap.CompressFormat.JPEG, 60, bo);
                        return bo.toByteArray();
                    } finally { scaled.recycle(); }
                }
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 60, bo);
                return bo.toByteArray();
            } finally { bmp.recycle(); }
        } catch (Throwable t) {
            return jpeg;
        }
    }

    private static void sendJpeg(Socket socket, byte[] jpeg) throws IOException {
        OutputStream out = socket.getOutputStream();
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: "
                + jpeg.length + "\r\nCache-Control: no-store\r\n"
                + "Access-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(jpeg);
        out.flush();
    }

    private static void sendText(Socket socket, int code, String type, String body) {
        try {
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            OutputStream out = socket.getOutputStream();
            out.write(("HTTP/1.1 " + code + " " + (code == 200 ? "OK" : "Error") + "\r\n"
                    + "Content-Type: " + type + "\r\nContent-Length: " + b.length
                    + "\r\nCache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(b);
            out.flush();
        } catch (Throwable ignored) { }
    }

    private static String pairPage(String error) {
        return "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<title>Q05 камеры</title><style>body{background:#101418;color:#e8edf2;font:16px system-ui;padding:18px}"
                + "input,button{font:16px system-ui;padding:10px;border-radius:8px;border:1px solid #39434d;background:#191f25;color:#e8edf2}"
                + "button{background:#2c6fc4;border:0;color:#fff}a{color:#79b4ee}</style>"
                + "<h2>Привязка камер Q05</h2><p>Введите код с экрана ГУ. Это нужно один раз.</p>"
                + (error == null || error.isEmpty() ? "" : "<p style='color:#ffb020'>" + error + "</p>")
                + "<form action='/pair' method='get'><input name='code' inputmode='numeric' pattern='[0-9]{6}' maxlength='6' placeholder='6 цифр'> "
                + "<button type='submit'>Привязать</button></form>";
    }

    private static String viewPage() {
        return "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<title>Q05 камеры</title><style>body{background:#101418;color:#e8edf2;font:16px system-ui;padding:18px}"
                + "img{width:100%;max-width:960px;background:#0c1014;margin-top:14px;border-radius:10px}"
                + "a{color:#79b4ee}</style><h2>Q05 камеры</h2>"
                + "<p><a href='/snapshot?view=overview'>Снимок</a></p>"
                + "<img id=i alt='поток'><script>document.getElementById('i').src='/stream?view=overview';</script>";
    }

    private static void sendRedirect(Socket socket, String location, String cookie) {
        try {
            java.io.OutputStream out = socket.getOutputStream();
            out.write(("HTTP/1.1 303 See Other\r\nLocation: " + location
                    + "\r\nSet-Cookie: " + cookie + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Throwable ignored) { }
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> out = new HashMap<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String pair : raw.split("&")) {
            int p = pair.indexOf('=');
            if (p < 0) continue;
            try {
                out.put(URLDecoder.decode(pair.substring(0, p), "UTF-8"),
                        URLDecoder.decode(pair.substring(p + 1), "UTF-8"));
            } catch (Throwable ignored) { }
        }
        return out;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > MAX_HEADER_BYTES) throw new IOException("header too long");
        }
        if (c < 0 && b.size() == 0) return null;
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }
}