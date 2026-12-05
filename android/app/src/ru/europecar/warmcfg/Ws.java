package ru.q05cloud.app;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.SecureRandom;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * Минимальный клиент WebSocket (RFC 6455) поверх TLS.
 *
 * Зачем свой: постоянный канал нужен, чтобы не проходить DNS/TCP/TLS на каждый
 * кадр. Именно эти накладные расходы не давали потоку подняться выше
 * 0,5 кадра в секунду при отправке по одному HTTP-запросу на кадр.
 */
final class Ws {

    private Socket raw;
    private SSLSocket ssl;
    private InputStream in;
    private OutputStream out;
    private Thread reader;
    private volatile boolean open;
    private final SecureRandom rnd = new SecureRandom();
    private volatile Handler handler;

    /** Куда отдавать текстовые сообщения от сервера. */
    interface Handler {
        void onMessage(String text);
    }

    void setHandler(Handler h) {
        this.handler = h;
    }

    boolean isOpen() {
        return open;
    }

    boolean connect(String host, String path, String bearer) {
        close();
        try {
            InetAddress addr = Net.resolve(host);
            raw = new Socket();
            raw.connect(new InetSocketAddress(addr, 443), 12000);
            raw.setSoTimeout(20000);
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, null, null);
            ssl = (SSLSocket) sc.getSocketFactory().createSocket(raw, host, 443, true);
            ssl.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.getSession())) {
                throw new IOException("сертификат не для " + host);
            }
            byte[] nonce = new byte[16];
            rnd.nextBytes(nonce);
            String key = android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP);
            String request = "GET " + path + " HTTP/1.1\r\n"
                    + "Host: " + host + "\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + key + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n"
                    + "Authorization: " + bearer + "\r\n\r\n";
            Traffic traffic = path.startsWith("/api/camera/") ? Traffic.CAMERA : Traffic.TELEMETRY;
            out = traffic.output(ssl.getOutputStream());
            in = traffic.input(ssl.getInputStream());
            out.write(request.getBytes("UTF-8"));
            out.flush();
            String head = readHead();
            if (head == null || !head.startsWith("HTTP/1.1 101")) {
                close();
                return false;
            }
            // The wake channel can remain silent until an operator sends a label.
            if ("/api/wake/ws".equals(path)) ssl.setSoTimeout(0);
            open = true;
            startReader();
            return true;
        } catch (Throwable t) {
            close();
            return false;
        }
    }

    private String readHead() throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            sb.append((char) c);
            int n = sb.length();
            if (n >= 4 && sb.charAt(n - 4) == '\r' && sb.charAt(n - 3) == '\n'
                    && sb.charAt(n - 2) == '\r' && sb.charAt(n - 1) == '\n') {
                return sb.toString();
            }
            if (n > 8192) break;
        }
        return sb.toString();
    }

    /** Отправить бинарный кадр. false — канал потерян, нужно переподключиться. */
    synchronized boolean sendBinary(byte[] payload) {
        if (!open) return false;
        try {
            int len = payload.length;
            out.write(0x82); // FIN + binary
            if (len < 126) {
                out.write(0x80 | len);
            } else if (len < 65536) {
                out.write(0x80 | 126);
                out.write((len >> 8) & 0xff);
                out.write(len & 0xff);
            } else {
                out.write(0x80 | 127);
                for (int i = 7; i >= 0; i--) out.write((int) (((long) len >> (8 * i)) & 0xff));
            }
            byte[] mask = new byte[4];
            rnd.nextBytes(mask);
            out.write(mask);
            byte[] buf = new byte[len];
            for (int i = 0; i < len; i++) buf[i] = (byte) (payload[i] ^ mask[i & 3]);
            out.write(buf);
            out.flush();
            return true;
        } catch (Throwable t) {
            close();
            return false;
        }
    }

    /** Отправить текстовое сообщение (opcode 1). */
    synchronized boolean sendText(String text) {
        if (!open) return false;
        try {
            byte[] payload = text.getBytes("UTF-8");
            int len = payload.length;
            out.write(0x81); // FIN + text
            if (len < 126) {
                out.write(0x80 | len);
            } else if (len < 65536) {
                out.write(0x80 | 126);
                out.write((len >> 8) & 0xff);
                out.write(len & 0xff);
            } else {
                out.write(0x80 | 127);
                for (int i = 7; i >= 0; i--) out.write((int) (((long) len >> (8 * i)) & 0xff));
            }
            byte[] mask = new byte[4];
            rnd.nextBytes(mask);
            out.write(mask);
            byte[] buf = new byte[len];
            for (int i = 0; i < len; i++) buf[i] = (byte) (payload[i] ^ mask[i & 3]);
            out.write(buf);
            out.flush();
            return true;
        } catch (Throwable t) {
            close();
            return false;
        }
    }

    private void startReader() {
        reader = new Thread(new Runnable() {
            public void run() {
                try {
                    while (open) {
                        int b0 = in.read();
                        if (b0 < 0) break;
                        int b1 = in.read();
                        if (b1 < 0) break;
                        int opcode = b0 & 0x0f;
                        long len = b1 & 0x7f;
                        if (len == 126) {
                            len = ((long) in.read() << 8) | in.read();
                        } else if (len == 127) {
                            len = 0;
                            for (int i = 0; i < 8; i++) len = (len << 8) | in.read();
                        }
                        boolean masked = (b1 & 0x80) != 0;
                        byte[] mask = new byte[4];
                        if (masked) readFully(mask, 4);
                        byte[] body = new byte[(int) Math.min(len, 1024 * 1024)];
                        readFully(body, body.length);
                        if (opcode == 0x9) {            // ping → pong
                            pong(body);
                        } else if (opcode == 0x1) {     // text
                            Handler h = handler;
                            if (h != null) {
                                try {
                                    h.onMessage(new String(body, "UTF-8"));
                                } catch (Throwable ignored) { }
                            }
                        } else if (opcode == 0x8) {     // close
                            break;
                        }
                    }
                } catch (Throwable ignored) { }
                close();
            }
        }, "q05-ws-read");
        reader.setDaemon(true);
        reader.start();
    }

    private void readFully(byte[] buf, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) throw new IOException("eof");
            off += n;
        }
    }

    private synchronized void pong(byte[] body) {
        try {
            out.write(0x8a);
            out.write(0x80 | body.length);
            byte[] mask = new byte[4];
            rnd.nextBytes(mask);
            out.write(mask);
            for (int i = 0; i < body.length; i++) out.write(body[i] ^ mask[i & 3]);
            out.flush();
        } catch (Throwable ignored) { }
    }

    void close() {
        open = false;
        try { if (ssl != null) ssl.close(); } catch (Throwable ignored) { }
        try { if (raw != null) raw.close(); } catch (Throwable ignored) { }
        ssl = null;
        raw = null;
    }
}
