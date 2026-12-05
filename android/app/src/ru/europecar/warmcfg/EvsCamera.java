package ru.q05cloud.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Кадры с камер через EVS-сервис — так же, как делает демон стороннего приложения.
 *
 * Не декодирует записи DVR: открывает превью-сессию у native.evsserver
 * (интерфейс changan.car.evs.ICarEvsCoreService, транзакция 4):
 *   код 1001 — старт превью с Surface от ImageReader (RGBA_8888),
 *   код 1002 — стоп и отключение питания камерного модуля.
 * Кадры приходят прямо в ImageReader, без MediaMetadataRetriever.
 */
final class EvsCamera {

    private static final String SERVICE = Protocol.EVS_SERVICE;
    private static final String DESC = Protocol.EVS_DESCRIPTOR;
    private static final int TRANSACT = Protocol.EVS_TRANSACT;
    private static final int START = Protocol.EVS_START;
    private static final int STOP = Protocol.EVS_STOP;

    private static final Object LOCK = new Object();
    private static IBinder binder;
    private static ImageReader reader;
    private static HandlerThread thread;
    private static volatile byte[] lastFrame;
    private static volatile long lastFrameAt;

    private EvsCamera() { }

    private static IBinder binder() {
        try {
            Class<?> sm = Refl.forName("android.os.ServiceManager");
            java.lang.reflect.Method get = sm.getDeclaredMethod("getService", String.class);
            get.setAccessible(true);
            Object o = get.invoke(null, SERVICE);
            return o instanceof IBinder ? (IBinder) o : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Собрать сообщение для EVS-сервиса (точно как у стороннего приложения). */
    private static boolean send(int code, Surface surface, int[] ints) {
        IBinder b = binder();
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC);
            data.writeInt(1);
            data.writeInt(code);
            if (surface != null) {
                data.writeInt(1);
                surface.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            int count = ints == null ? 0 : ints.length;
            data.writeInt(count);
            for (int value : ints) {
                data.writeInt(1);        // признак значения
                data.writeInt(value);    // EvsVal.intVal
                data.writeLong(0L);      // longVal
                data.writeByte((byte) 0);// byteVal
                data.writeDouble(0.0);   // douVal
                data.writeString(null);  // strVal
            }
            boolean ok = b.transact(TRANSACT, data, reply, 0);
            try { reply.readException(); } catch (Throwable ignored) { }
            return ok;
        } catch (Throwable t) {
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** Открыть сессию превью. */
    static synchronized String start() {
        stop();
        try {
            thread = new HandlerThread("q05-evs");
            thread.start();
            Handler handler = new Handler(thread.getLooper());
            reader = ImageReader.newInstance(960, 576, PixelFormat.RGBA_8888, 2);
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader r) {
                    convert(r);
                }
            }, handler);
            boolean ok = send(START, reader.getSurface(), new int[]{4, 1});
            if (!ok) {
                stop();
                return "EVS: старт не принят";
            }
            return "EVS: сессия открыта";
        } catch (Throwable t) {
            stop();
            return "EVS ERR " + t;
        }
    }

    /** Кадр из сессии в JPEG. Возвращает null, если кадра не дождались. */
    static byte[] frame(long timeoutMs) {
        synchronized (LOCK) {
            if (reader == null) return null;
            lastFrame = null;
            lastFrameAt = 0L;
            long until = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < until) {
                if (lastFrame != null) return lastFrame;
                try { LOCK.wait(120L); } catch (Throwable ignored) { }
            }
            return lastFrame;
        }
    }

    /** Закрыть сессию и отключить питание камерного модуля. */
    static synchronized void stop() {
        try {
            if (reader != null) {
                send(STOP, null, new int[0]);
            }
        } catch (Throwable ignored) { }
        try { if (reader != null) reader.close(); } catch (Throwable ignored) { }
        reader = null;
        try { if (thread != null) thread.quitSafely(); } catch (Throwable ignored) { }
        thread = null;
        lastFrame = null;
    }

    /** Кадр из ImageReader → JPEG (сразу освобождаем буферы). */
    private static void convert(ImageReader r) {
        try {
            Image image = r.acquireLatestImage();
            if (image == null) return;
            try {
                int w = image.getWidth();
                int h = image.getHeight();
                Image.Plane plane = image.getPlanes()[0];
                ByteBuffer buf = plane.getBuffer();
                int rowStride = plane.getRowStride();
                int pixelStride = plane.getPixelStride();
                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                if (rowStride == w * pixelStride) {
                    bmp.copyPixelsFromBuffer(buf);
                } else {
                    int[] row = new int[w];
                    byte[] line = new byte[rowStride];
                    for (int y = 0; y < h; y++) {
                        buf.position(y * rowStride);
                        buf.get(line, 0, Math.min(rowStride, buf.remaining()));
                        for (int x = 0; x < w; x++) {
                            int o = x * pixelStride;
                            int rr = line[o] & 0xFF;
                            int gg = line[o + 1] & 0xFF;
                            int bb = line[o + 2] & 0xFF;
                            int aa = pixelStride > 3 ? (line[o + 3] & 0xFF) : 0xFF;
                            row[x] = (aa << 24) | (rr << 16) | (gg << 8) | bb;
                        }
                        bmp.setPixels(row, 0, w, 0, y, w, 1);
                    }
                }
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 35, out);
                bmp.recycle();
                byte[] jpeg = out.toByteArray();
                synchronized (LOCK) {
                    lastFrame = jpeg;
                    lastFrameAt = System.currentTimeMillis();
                    LOCK.notifyAll();
                }
            } finally {
                image.close();
            }
        } catch (Throwable ignored) { }
    }
}
