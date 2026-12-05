package ru.q05cloud.app;

import android.os.SystemClock;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicLong;

/** Counts application bytes before TLS encryption, including partial reads. */
enum Traffic {
    TELEMETRY, CAMERA, UPDATE, VOICE;

    private final AtomicLong rx = new AtomicLong();
    private final AtomicLong tx = new AtomicLong();
    private static long lastLogAt = -60_000L;

    InputStream input(InputStream stream) {
        return new FilterInputStream(stream) {
            @Override public int read() throws IOException {
                int value = in.read();
                if (value >= 0) rx.incrementAndGet();
                return value;
            }

            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                int count = in.read(buffer, offset, length);
                if (count > 0) rx.addAndGet(count);
                return count;
            }
        };
    }

    OutputStream output(OutputStream stream) {
        return new FilterOutputStream(stream) {
            @Override public void write(int value) throws IOException {
                out.write(value);
                tx.incrementAndGet();
            }

            @Override public void write(byte[] buffer, int offset, int length) throws IOException {
                out.write(buffer, offset, length);
                tx.addAndGet(length);
            }
        };
    }

    static synchronized void log() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastLogAt < 60_000L) return;
        lastLogAt = now;
        StringBuilder line = new StringBuilder("[traffic] totals bytes");
        for (Traffic category : values()) {
            line.append(' ').append(category.name()).append(" rx=").append(category.rx.get())
                    .append(" tx=").append(category.tx.get());
        }
        Booker.appendLog(line.toString());
    }
}
