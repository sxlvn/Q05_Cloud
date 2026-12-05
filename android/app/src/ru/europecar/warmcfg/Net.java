package ru.q05cloud.app;

import android.os.Process;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * Сеть без оглядки на ConnectivityService.
 *
 * На машине 4G принадлежит T-Box: интерфейс ccmni1 (10.75.134.169/8) живой,
 * но Android не регистрирует сотовую сеть, поэтому при выключенном Wi-Fi
 * «сети по умолчанию» у приложений нет. Спасают два приёма:
 *
 *  1. правило `ip rule ... lookup ccmni1 pref 29000` для uid приложения —
 *     оно срабатывает только если раньше не сработало правило Wi-Fi (22000),
 *     т.е. автоматически становится резервом;
 *  2. свой DNS поверх этого же канала (UDP 53 до 1.1.1.1) — системный
 *     резолвер привязан к сети Wi-Fi и без неё имён не знает.
 *
 * Проверено 24.11.2026: DNS и TCP/443 через ccmni1 проходят.
 */
public final class Net {

    /** Резолверы, доступные через сотовый канал (проверено пингом и DNS-запросом). */
    private static final String[] DNS = {"1.1.1.1", "77.88.8.8"};

    /** Запасные адреса, если DNS недоступен совсем. */
    private static final String[][] PINNED = {
            {"ntfy.sh", "144.126.249.138", "129.212.146.227", "159.203.148.75"},
    };

    private static final int TIMEOUT = 12000;

    private Net() { }

    /** Поставить резервное правило маршрутизации для uid приложения. Возвращает отчёт. */
    public static String ensureRoute() {
        StringBuilder sb = new StringBuilder();
        try {
            String uid = Integer.toString(Process.myUid());
            String range = "uidrange " + uid + "-" + uid;
            String rules = Booker.sh("ip rule");
            List<String> ifaces = cellIfaces();
            if (ifaces.isEmpty()) return "нет сотового интерфейса с адресом";
            for (String iface : ifaces) {
                if (rules != null && rules.contains(range + " lookup " + iface)) {
                    sb.append(iface).append(": есть; ");
                    continue;
                }
                Booker.sh("ip rule add " + range + " lookup " + iface + " pref 29000");
                sb.append(iface).append(": поставлено; ");
            }
            return sb.toString().trim();
        } catch (Throwable t) {
            return "правило ERR " + t;
        }
    }

    /** Сотовые интерфейсы, у которых есть адрес. Имя канала может меняться: ccmni0/ccmni1. */
    public static List<String> cellIfaces() {
        List<String> out = new ArrayList<>();
        try {
            String all = Booker.sh("ip -o addr show 2>/dev/null");
            if (all == null) return out;
            for (String line : all.split("\n")) {
                if (!line.contains("ccmni")) continue;
                if (!line.contains("inet ")) continue;
                for (String part : line.split("\\s+")) {
                    // ip -o печатает длинные строки с завершающим обратным слэшем
                    part = part.replace("\\", "").trim();
                    if (part.startsWith("ccmni") && !out.contains(part)) out.add(part);
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    /** Снять правило (для отладки). */
    public static String dropRoute() {
        try {
            String uid = Integer.toString(Process.myUid());
            return Booker.sh("ip rule del uidrange " + uid + "-" + uid + " lookup ccmni1 pref 29000");
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    /** Куда фактически уйдёт пакет к адресу — для диагностики. */
    public static String routeTo(String host) {
        try {
            InetAddress a = resolve(host);
            String uid = Integer.toString(Process.myUid());
            return Booker.sh("ip route get " + a.getHostAddress() + " uid " + uid);
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    /** Имя → адрес: сначала системный резолвер, затем свой DNS, затем запасной адрес. */
    public static InetAddress resolve(String host) throws IOException {
        try {
            return InetAddress.getByName(host);
        } catch (UnknownHostException ignored) { }
        for (String server : DNS) {
            try {
                List<String> ips = dnsA(host, server, 2500);
                if (!ips.isEmpty()) return InetAddress.getByName(ips.get(0));
            } catch (Throwable ignored) { }
        }
        for (String[] row : PINNED) {
            if (row[0].equals(host)) return InetAddress.getByName(row[1]);
        }
        throw new UnknownHostException(host);
    }

    /** GET/POST по HTTPS с проверкой сертификата и имени хоста. */
    public static String https(String host, String path, String method, String body) throws IOException {
        InetAddress addr = resolve(host);
        Socket raw = new Socket();
        SSLSocket s = null;
        try {
            raw.connect(new InetSocketAddress(addr, 443), TIMEOUT);
            raw.setSoTimeout(TIMEOUT);
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, null, null);
            s = (SSLSocket) sc.getSocketFactory().createSocket(raw, host, 443, true);
            s.setSoTimeout(TIMEOUT);
            s.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.getSession())) {
                throw new IOException("сертификат выдан не для " + host);
            }
            byte[] payload = body == null ? new byte[0] : body.getBytes("UTF-8");
            StringBuilder h = new StringBuilder();
            h.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            h.append("Host: ").append(host).append("\r\n");
            h.append("Connection: close\r\n");
            h.append("Accept-Encoding: identity\r\n");
            h.append("User-Agent: warmcfg\r\n");
            if (payload.length > 0) {
                h.append("Content-Type: text/plain; charset=utf-8\r\n");
                h.append("Content-Length: ").append(payload.length).append("\r\n");
            }
            h.append("\r\n");
            OutputStream o = s.getOutputStream();
            o.write(h.toString().getBytes("UTF-8"));
            if (payload.length > 0) o.write(payload);
            o.flush();
            return readResponse(s.getInputStream());
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e.toString());
        } finally {
            try {
                if (s != null) s.close(); else raw.close();
            } catch (Throwable ignored) { }
        }
    }

    /** Диагностика: разрешить имя своим DNS в обход системного резолвера. */
    public static String dnsTest(String host) {
        StringBuilder sb = new StringBuilder();
        for (String server : DNS) {
            sb.append(server).append(": ");
            try {
                sb.append(dnsA(host, server, 3000));
            } catch (Throwable t) {
                sb.append("ERR ").append(t.getMessage());
            }
            sb.append("; ");
        }
        return sb.toString().trim();
    }

    /** Короткая сводка состояния сети для журнала после пробуждения. */
    public static String netState() {
        try {
            List<String> ifaces = cellIfaces();
            String route = Booker.sh("ip route get 1.1.1.1 uid " + Process.myUid()
                    + " 2>/dev/null | head -1").trim();
            return "сота[" + (ifaces.isEmpty() ? "нет" : ifaces) + "] route[" + route + "]";
        } catch (Throwable t) {
            return "ERR " + t;
        }
    }

    // ---- простой HTTP (для своего облака по локальной сети) ----

    /** GET по обычному HTTP. Возвращает тело или null при 204. */
    /** GET бинарного содержимого через наш сокет (HTTP/1.0, без chunked). */
    public static byte[] httpGetBytes(String url, String token, int timeoutMs) throws IOException {
        java.net.URL u = new java.net.URL(url);
        String host = u.getHost();
        boolean tls = "https".equalsIgnoreCase(u.getProtocol());
        int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);
        String path = u.getFile().isEmpty() ? "/" : u.getFile();
        Socket raw = new Socket();
        Socket s = null;
        try {
            raw.connect(new InetSocketAddress(resolve(host), port), timeoutMs);
            raw.setSoTimeout(timeoutMs);
            if (tls) {
                SSLContext sc = SSLContext.getInstance("TLS");
                sc.init(null, null, null);
                SSLSocket ssl = (SSLSocket) sc.getSocketFactory().createSocket(raw, host, port, true);
                ssl.setSoTimeout(timeoutMs);
                ssl.startHandshake();
                s = ssl;
            } else {
                s = raw;
            }
            String req = "GET " + path + " HTTP/1.0\r\nHost: " + host
                    + "\r\nConnection: close\r\nAccept-Encoding: identity\r\nX-Token: "
                    + (token == null ? "" : token) + "\r\n\r\n";
            OutputStream o = Traffic.UPDATE.output(s.getOutputStream());
            o.write(req.getBytes("UTF-8"));
            o.flush();
            InputStream in = Traffic.UPDATE.input(s.getInputStream());
            StringBuilder h = new StringBuilder();
            int c;
            while ((c = in.read()) >= 0) {
                h.append((char) c);
                int n = h.length();
                if (n >= 4 && h.charAt(n - 4) == '\r' && h.charAt(n - 3) == '\n'
                        && h.charAt(n - 2) == '\r' && h.charAt(n - 1) == '\n') break;
            }
            String head = h.toString();
            if (head.startsWith("HTTP/") && !head.startsWith("HTTP/1.0 200") && !head.startsWith("HTTP/1.1 200")) {
                throw new IOException("HTTP " + head.split("\r\n")[0]);
            }
            java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) > 0) body.write(buf, 0, r);
            return body.toByteArray();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e.toString());
        } finally {
            try { if (s != null) s.close(); else raw.close(); } catch (Throwable ignored) { }
        }
    }

    public static String httpGet(String url, String token, int timeoutMs) throws IOException {        return http("GET", url, token, null, timeoutMs);
    }

    public static String httpPost(String url, String token, String body, int timeoutMs) throws IOException {
        return http("POST", url, token, body, timeoutMs);
    }

    /** SHA-256 сертификата подписи APK (привязка к сборке на сервере). */
    private static volatile String certHash = "";

    static void setCert(String hash) {
        certHash = hash == null ? "" : hash.trim().toLowerCase();
    }

    static String cert() {
        return certHash;
    }

    private static String http(String method, String url, String token, String body,
                               int timeoutMs) throws IOException {
        byte[] payload = body == null ? new byte[0] : body.getBytes("UTF-8");
        return http(method, url, "X-Token", token == null ? "" : token, payload,
                "application/json; charset=utf-8", timeoutMs);
    }


    /** Upload JPEG через стандартный HTTP stack: raw TLS на Cloudflare давал Connection reset. */
    static int cameraUpload(String url, String key, byte[] jpeg) throws IOException {
        if (!url.startsWith("https://") || key == null || !key.matches("[A-Za-z0-9_-]{32,128}")) {
            throw new IOException("invalid camera upload");
        }
        javax.net.ssl.HttpsURLConnection c = null;
        boolean ok = false;
        long started = android.os.SystemClock.elapsedRealtime();
        try {
            c = (javax.net.ssl.HttpsURLConnection) new java.net.URL(url).openConnection();
            c.setRequestMethod("PUT");
            c.setDoOutput(true);
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            c.setFixedLengthStreamingMode(jpeg.length);
            c.setRequestProperty("Authorization", "Bearer " + key);
            c.setRequestProperty("Content-Type", "image/jpeg");
            c.setRequestProperty("Accept-Encoding", "identity");
            // Keep-alive: поток отправляет кадры непрерывно, новый TLS на каждый
            // JPEG давал ~1 кадр/с. Не закрываем соединение после 204.
            c.setRequestProperty("Connection", "keep-alive");
            OutputStream o = Traffic.CAMERA.output(c.getOutputStream());
            try { o.write(jpeg); } finally { o.close(); }
            int code = c.getResponseCode();
            if (code >= 400) {
                InputStream in = c.getErrorStream();
                if (in != null) { try { while (in.read() >= 0) { } } finally { in.close(); } }
                throw new IOException("HTTP " + code);
            }
            // 204 не имеет тела. Не читаем getInputStream(): на этом стеке
            // чтение «пустого» ответа зависало до read timeout. Для 204
            // HttpURLConnection может вернуть сокет в пул сам.
            ok = true;
            long ms = android.os.SystemClock.elapsedRealtime() - started;
            if (ms > 700) Booker.appendLog("[stream] upload " + ms + " мс, байт " + jpeg.length);
            return code;
        } finally {
            if (c != null && !ok) c.disconnect();
        }
    }

    static String cameraRequest(String method, String url, String key, byte[] jpeg) throws IOException {
        if (!url.startsWith("https://") || key == null || !key.matches("[A-Za-z0-9_-]{32,128}")) {
            throw new IOException("invalid camera configuration");
        }
        return http(method, url, "Authorization", "Bearer " + key,
                jpeg == null ? new byte[0] : jpeg, "image/jpeg", 30000);
    }

    private static String http(String method, String url, String authName, String authValue,
                               byte[] payload, String contentType, int timeoutMs) throws IOException {
        java.net.URL u = new java.net.URL(url);
        String host = u.getHost();
        boolean tls = "https".equalsIgnoreCase(u.getProtocol());
        int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);
        String path = u.getFile().isEmpty() ? "/" : u.getFile();
        String hostHeader = port == (tls ? 443 : 80) ? host : host + ":" + port;
        Socket raw = new Socket();
        Socket s = null;
        try {
            raw.connect(new InetSocketAddress(resolve(host), port), timeoutMs);
            raw.setSoTimeout(timeoutMs);
            if (tls) {
                SSLContext sc = SSLContext.getInstance("TLS");
                sc.init(null, null, null);
                SSLSocket ssl = (SSLSocket) sc.getSocketFactory()
                        .createSocket(raw, host, port, true);
                ssl.setSoTimeout(timeoutMs);
                ssl.startHandshake();
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.getSession())) {
                    throw new IOException("сертификат выдан не для " + host);
                }
                s = ssl;
            } else {
                s = raw;
            }
            StringBuilder h = new StringBuilder();
            h.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            h.append("Host: ").append(hostHeader).append("\r\n");
            h.append("Connection: close\r\n");
            h.append("Accept-Encoding: identity\r\n");
            h.append(authName).append(": ").append(authValue).append("\r\n");
            if (certHash.length() == 64) {
                h.append("X-Cert: ").append(certHash).append("\r\n");
            }
            if (payload.length > 0) {
                h.append("Content-Type: ").append(contentType).append("\r\n");
                h.append("Content-Length: ").append(payload.length).append("\r\n");
            }
            h.append("\r\n");
            Traffic traffic = path.startsWith("/api/camera/") ? Traffic.CAMERA :
                    path.equals("/api/version") ? Traffic.UPDATE : Traffic.TELEMETRY;
            OutputStream o = traffic.output(s.getOutputStream());
            o.write(h.toString().getBytes("UTF-8"));
            if (payload.length > 0) o.write(payload);
            o.flush();
            return readResponse(traffic.input(s.getInputStream()));
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e.toString());
        } finally {
            try {
                if (s != null) s.close(); else raw.close();
            } catch (Throwable ignored) { }
        }
    }

    // ---- DNS ----

    private static List<String> dnsA(String host, String server, int timeout) throws IOException {
        ByteArrayOutputStream q = new ByteArrayOutputStream();
        int id = (int) (System.nanoTime() & 0xffff);
        q.write(id >> 8);
        q.write(id & 0xff);
        q.write(0x01); q.write(0x00);            // RD
        q.write(0x00); q.write(0x01);            // QDCOUNT = 1
        for (int i = 0; i < 6; i++) q.write(0);  // AN/NS/AR = 0
        for (String part : host.split("\\.")) {
            byte[] b = part.getBytes("UTF-8");
            if (b.length == 0 || b.length > 63) throw new IOException("плохое имя " + host);
            q.write(b.length);
            q.write(b, 0, b.length);
        }
        q.write(0);
        q.write(0x00); q.write(0x01);            // A
        q.write(0x00); q.write(0x01);            // IN
        byte[] req = q.toByteArray();

        DatagramSocket s = new DatagramSocket();
        try {
            s.setSoTimeout(timeout);
            s.connect(InetAddress.getByName(server), 53);
            s.send(new DatagramPacket(req, req.length));
            byte[] buf = new byte[1500];
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            s.receive(p);
            return parseA(buf, p.getLength());
        } finally {
            s.close();
        }
    }

    private static List<String> parseA(byte[] b, int len) {
        List<String> out = new ArrayList<>();
        int qd = ((b[4] & 0xff) << 8) | (b[5] & 0xff);
        int an = ((b[6] & 0xff) << 8) | (b[7] & 0xff);
        int pos = 12;
        for (int i = 0; i < qd; i++) {
            pos = skipName(b, pos) + 4;
        }
        for (int i = 0; i < an && pos < len; i++) {
            pos = skipName(b, pos);
            if (pos + 10 > len) break;
            int type = ((b[pos] & 0xff) << 8) | (b[pos + 1] & 0xff);
            int rdlen = ((b[pos + 8] & 0xff) << 8) | (b[pos + 9] & 0xff);
            pos += 10;
            if (type == 1 && rdlen == 4 && pos + 4 <= len) {
                out.add((b[pos] & 0xff) + "." + (b[pos + 1] & 0xff) + "."
                        + (b[pos + 2] & 0xff) + "." + (b[pos + 3] & 0xff));
            }
            pos += rdlen;
        }
        return out;
    }

    private static int skipName(byte[] b, int pos) {
        while (pos < b.length) {
            int l = b[pos] & 0xff;
            if (l == 0) return pos + 1;
            if ((l & 0xc0) == 0xc0) return pos + 2;
            pos += l + 1;
        }
        return pos;
    }

    // ---- поток (длинное соединение) ----

    /**
     * Открыть постоянное соединение и читать тело по мере поступления.
     * Нужно для проверки, будит ли модем систему по входящему пакету.
     */
    public static java.io.InputStream openStream(String host, String path) throws IOException {
        InetAddress addr = resolve(host);
        Socket raw = new Socket();
        try {
            raw.connect(new InetSocketAddress(addr, 443), TIMEOUT);
            raw.setSoTimeout(0);   // ждём пакет сколько угодно
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, null, null);
            SSLSocket s = (SSLSocket) sc.getSocketFactory().createSocket(raw, host, 443, true);
            s.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.getSession())) {
                throw new IOException("сертификат выдан не для " + host);
            }
            String h = "GET " + path + " HTTP/1.1\r\n"
                    + "Host: " + host + "\r\n"
                    + "Connection: close\r\n"
                    + "Accept-Encoding: identity\r\n"
                    + "User-Agent: warmcfg\r\n\r\n";
            OutputStream o = s.getOutputStream();
            o.write(h.getBytes("UTF-8"));
            o.flush();
            java.io.InputStream in = s.getInputStream();
            // заголовки
            ByteArrayOutputStream hb = new ByteArrayOutputStream();
            int state = 0;
            while (state < 4) {
                int c = in.read();
                if (c < 0) throw new IOException("соединение закрыто до заголовков");
                hb.write(c);
                if ((c == '\r' && (state == 0 || state == 2)) || (c == '\n' && (state == 1 || state == 3))) state++;
                else if (c != '\r' && c != '\n') state = 0;
            }
            String head = hb.toString("ISO-8859-1").toLowerCase();
            if (head.contains("transfer-encoding: chunked")) return new Chunked(in);
            return in;
        } catch (IOException e) {
            try { raw.close(); } catch (Throwable ignored) { }
            throw e;
        } catch (Exception e) {
            try { raw.close(); } catch (Throwable ignored) { }
            throw new IOException(e.toString());
        }
    }

    /** Разбор chunked по мере чтения. */
    private static final class Chunked extends java.io.InputStream {
        private final java.io.InputStream in;
        private int left;
        private boolean done;

        Chunked(java.io.InputStream in) { this.in = in; }

        @Override
        public int read() throws IOException {
            byte[] b = new byte[1];
            int n = read(b, 0, 1);
            return n <= 0 ? -1 : (b[0] & 0xff);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (done) return -1;
            if (left <= 0) {
                String line = readLine();
                if (line == null) { done = true; return -1; }
                int semi = line.indexOf(';');
                if (semi >= 0) line = line.substring(0, semi);
                int n;
                try { n = Integer.parseInt(line.trim(), 16); } catch (Exception e) { done = true; return -1; }
                if (n <= 0) { readLine(); done = true; return -1; }
                left = n;
            }
            int r = in.read(b, off, Math.min(len, left));
            if (r < 0) { done = true; return -1; }
            left -= r;
            if (left == 0) readLine();
            return r;
        }

        private String readLine() throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) >= 0) {
                if (c == '\n') break;
                if (c != '\r') b.write(c);
                if (b.size() > 4096) break;
            }
            if (c < 0 && b.size() == 0) return null;
            return b.toString("US-ASCII");
        }

        @Override
        public void close() throws IOException { in.close(); }
    }

    // ---- HTTP ----

    /**
     * Читает ответ по правилам HTTP/1.1, а не «до закрытия сокета».
     * Иначе сервер, оставивший соединение открытым, даёт Read timed out
     * и теряет сообщение.
     */
    private static String readResponse(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int c = in.read();
            if (c < 0) break;
            head.write(c);
            if ((c == '\r' && (state == 0 || state == 2)) || (c == '\n' && (state == 1 || state == 3))) {
                state++;
            } else if (c != '\r' && c != '\n') {
                state = 0;
            }
            if (head.size() > 16384) throw new IOException("слишком длинные заголовки");
        }
        String h = head.toString("ISO-8859-1");
        int code = 0;
        try {
            String[] first = h.substring(0, h.indexOf("\r\n")).split(" ");
            code = Integer.parseInt(first[1]);
        } catch (Throwable ignored) { }
        String low = h.toLowerCase();
        ByteArrayOutputStream bodyBuf = new ByteArrayOutputStream();
        // 204/304/1xx не имеют тела. Если сервер не прислал Content-Length и
        // оставил keep-alive, чтение «до EOF» висит до socket timeout —
        // именно так ломался /api/camera/device/poll при пустом тикете.
        if (code == 204 || code == 304 || (code >= 100 && code < 200)) {
            return "";
        }
        if (low.contains("transfer-encoding: chunked")) {
            while (true) {
                String line = readLine(in);
                if (line == null) break;
                int semi = line.indexOf(';');
                if (semi >= 0) line = line.substring(0, semi);
                int n;
                try {
                    n = Integer.parseInt(line.trim(), 16);
                } catch (NumberFormatException e) {
                    break;
                }
                if (n <= 0) {
                    readLine(in);   // завершающий CRLF
                    break;
                }
                byte[] chunk = new byte[n];
                int got = 0;
                while (got < n) {
                    int r = in.read(chunk, got, n - got);
                    if (r < 0) break;
                    got += r;
                }
                bodyBuf.write(chunk, 0, got);
                readLine(in);
            }
        } else {
            int len = -1;
            for (String line : low.split("\r\n")) {
                if (line.startsWith("content-length:")) {
                    try {
                        len = Integer.parseInt(line.substring("content-length:".length()).trim());
                    } catch (Throwable ignored) { }
                }
            }
            if (len >= 0) {
                byte[] b = new byte[len];
                int got = 0;
                while (got < len) {
                    int r = in.read(b, got, len - got);
                    if (r < 0) break;
                    got += r;
                }
                bodyBuf.write(b, 0, got);
            } else {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bodyBuf.write(buf, 0, n);
            }
        }
        String text = bodyBuf.toString("UTF-8");
        if (code >= 400) throw new IOException("HTTP " + code + ": " + text.trim());
        return text;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 4096) break;
        }
        if (c < 0 && b.size() == 0) return null;
        return b.toString("US-ASCII");
    }
}
