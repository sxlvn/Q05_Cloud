package ru.q05cloud.app;

import android.content.Context;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/**
 * Поток с камер, как у стороннего приложения: пока телефон держит аренду в облаке, приложение
 * непрерывно снимает кадр с регистратора и отправляет его. Телефон забирает
 * последний кадр и показывает подряд — получается живая картинка примерно
 * 2–3 кадра в секунду, столько даёт извлечение кадра из записи DVR
 * (замер: 308–353 мс на кадр).
 */
final class CameraStream {
    private static final AtomicBoolean busy = new AtomicBoolean();
    private static volatile long lastNoLeaseLog;

    private CameraStream() { }

    /** Вызывается из цикла сервиса: если есть аренда и поток ещё не идёт — запускаем. */
    private static long busySince = 0L;

    static void check(Context context) {
        if (!Cam.allowed(context)) return;
        if (busy.get()) {
            if (busySince > 0 && System.currentTimeMillis() - busySince > 120000L) {
                Booker.appendLog("[stream] висит > 120 с — сбрасываю");
                busy.set(false);
                busySince = 0L;
            }
            return;
        }
        String key = Cloud.cameraKey();
        if (key == null || !key.matches("[A-Za-z0-9_-]{32,128}")) {
            Booker.appendLog("[stream] нет ключа устройства");
            return;
        }
        if (!Cloud.base().startsWith("https://")) return;
        if (!busy.compareAndSet(false, true)) return;
        busySince = System.currentTimeMillis();
        final Context ctx = context.getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                try {
                    CameraStream.run(ctx);
                } catch (Throwable t) {
                    Booker.appendLog("[stream] ошибка: " + t);
                } finally {
                    busy.set(false);
                    busySince = 0L;
                }
            }
        }, "q05-stream").start();
    }

    /** Отдельные ракурсы уже 480×288 — только пережимаем, без масштабирования. */
    private static byte[] recompress(byte[] jpeg) {
        try {
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory
                    .decodeByteArray(jpeg, 0, jpeg.length);
            if (bmp == null) return null;
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 55, out);
            bmp.recycle();
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Потоковый кадр: 480 px по ширине и сжатие 55 — иначе сотовая не успевает. */
    private static byte[] shrink(byte[] jpeg) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            if (o.outWidth <= 0) return null;
            int scale = Math.max(1, o.outWidth / 480);
            android.graphics.BitmapFactory.Options d = new android.graphics.BitmapFactory.Options();
            d.inSampleSize = scale;
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory
                    .decodeByteArray(jpeg, 0, jpeg.length, d);
            if (bmp == null) return null;
            if (bmp.getWidth() > 480) {
                int h = Math.max(1, bmp.getHeight() * 480 / bmp.getWidth());
                bmp = android.graphics.Bitmap.createScaledBitmap(bmp, 480, h, true);
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 55, out);
            bmp.recycle();
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    private static long framesSent = 0L;

    private static boolean evsStarted;

    /** Кадр для потока: на выключенной машине сначала старый DVR-путь, затем EVS. */
    private static byte[] grabFrame(Context ctx, DvrFrames.View v, boolean ignitionOff) {
        if (ignitionOff) {
            // Старый проверенный путь: последний кадр/фото DVR. Если он есть,
            // не открываем EVS и не мешаем камерному модулю.
            DvrFrames.Snapshot frame = DvrFrames.requestedSnapshot(ctx, v, true);
            if (frame != null) {
                // HQ-тест: обзор без downscale/recompress, отдаём кадр DVR как есть.
                return frame.jpeg;
            }
            byte[] evs = evsFrame();
            if (evs != null) return prepareEvs(evs, v);
            return null;
        }
        DvrFrames.Snapshot frame = DvrFrames.requestedSnapshot(ctx, v, false);
        if (frame == null) return null;
        // HQ-тест: обзор без downscale/recompress, отдаём кадр DVR как есть.
        return frame.jpeg;
    }

    /** Открыть EVS-сессию (один раз) и взять из неё кадр. */
    private static byte[] evsFrame() {
        if (!evsStarted) {
            String r = EvsCamera.start();
            Booker.appendLog("[stream] " + r);
            evsStarted = "EVS: сессия открыта".equals(r);
            if (!evsStarted) return null;
        }
        return EvsCamera.frame(1200L);
    }

    /** Закрыть EVS-сессию: это ещё и отключает питание камерного модуля. */
    private static void stopEvs() {
        if (!evsStarted) return;
        evsStarted = false;
        try { EvsCamera.stop(); } catch (Throwable ignored) { }
        Booker.appendLog("[stream] EVS остановлен");
    }

    /** Вырезать нужный ракурс из общего кадра EVS (обзор 360). */
    private static byte[] prepareEvs(byte[] jpeg, DvrFrames.View v) {
        if (jpeg == null) return null;
        if (v == DvrFrames.View.OVERVIEW) return jpeg;
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = 2;
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory
                    .decodeByteArray(jpeg, 0, jpeg.length, o);
            if (bmp == null) return jpeg;
            try {
                int[] r = v.bounds(bmp.getWidth(), bmp.getHeight());
                android.graphics.Bitmap crop = android.graphics.Bitmap
                        .createBitmap(bmp, r[0], r[1], r[2], r[3]);
                try {
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    crop.compress(android.graphics.Bitmap.CompressFormat.JPEG, 60, out);
                    return out.toByteArray();
                } finally {
                    crop.recycle();
                }
            } finally {
                bmp.recycle();
            }
        } catch (Throwable t) {
            return jpeg;
        }
    }

    /** Очередь «только последний кадр»: захват не ждёт медленный upload. */
    private static final class LatestFrame {
        private byte[] data;

        synchronized void put(byte[] frame) {
            data = frame;
            notifyAll();
        }

        synchronized byte[] take() throws InterruptedException {
            while (data == null) wait();
            byte[] frame = data;
            data = null;
            return frame;
        }
    }

    private static void run(Context ctx) throws Exception {
        String key = Cloud.cameraKey();
        String base = Cloud.base();
        long until = 0L;
        long lastLeaseCheck = 0L;
        String view = "overview";
        boolean ignitionOff = false;
        final LatestFrame latest = new LatestFrame();
        final String streamUrl = base + "/api/camera/device/stream";
        final String streamKey = key;
        Thread uploader = new Thread(new Runnable() {
            public void run() {
                long count = 0L;
                while (!Thread.currentThread().isInterrupted()) {
                    byte[] payload;
                    try {
                        payload = latest.take();
                    } catch (InterruptedException e) {
                        return;
                    }
                    try {
                        long uploadStarted = android.os.SystemClock.elapsedRealtime();
                        int status = Net.cameraUpload(streamUrl, streamKey, payload);
                        long uploadMs = android.os.SystemClock.elapsedRealtime() - uploadStarted;
                        if (status != 204) throw new java.io.IOException("HTTP " + status);
                        if (count++ % 20 == 0) {
                            Booker.appendLog("[stream] timing upload=" + uploadMs + " bytes=" + payload.length);
                        }
                    } catch (java.io.IOException error) {
                        Booker.appendLog("[stream] передача JPEG не подтверждена: " + error.getMessage());
                        try { Thread.sleep(1000L); } catch (InterruptedException ignored) { return; }
                    }
                }
            }
        }, "q05-stream-upload");
        uploader.start();
        try {
            long captureCount = 0L;
            while (true) {
                long now = System.currentTimeMillis();
                if (now > until || now - lastLeaseCheck > 15000L) {
                    String lease = Net.cameraRequest("GET", streamUrl, streamKey, null);
                    org.json.JSONObject o = new org.json.JSONObject(lease == null ? "{}" : lease);
                    if (!o.optBoolean("active", false) || !"stream".equals(o.optString("transport"))) {
                        long nowMs = System.currentTimeMillis();
                        if (nowMs - lastNoLeaseLog > 5 * 60_000L) {
                            lastNoLeaseLog = nowMs;
                            Booker.appendLog("[stream] аренды нет — выходим");
                        }
                        return;
                    }
                    view = o.optString("view", "overview");
                    ignitionOff = Boolean.FALSE.equals(Body.ignitionOn(ctx));
                    until = o.optLong("until", 0L);
                    lastLeaseCheck = now;
                    if (until <= now) return;
                }

                DvrFrames.View v;
                try {
                    v = DvrFrames.View.valueOf(view.toUpperCase(Locale.ROOT));
                } catch (Throwable t) {
                    v = DvrFrames.View.OVERVIEW;
                }
                long grabStarted = android.os.SystemClock.elapsedRealtime();
                byte[] payload = grabFrame(ctx, v, ignitionOff);
                long grabMs = android.os.SystemClock.elapsedRealtime() - grabStarted;
                if (payload != null) {
                    if (captureCount++ % 20 == 0) {
                        Booker.appendLog("[stream] timing grab=" + grabMs + " bytes=" + payload.length);
                    }
                    latest.put(payload);
                } else {
                    Thread.sleep(500L);
                }
            }
        } finally {
            uploader.interrupt();
            stopEvs();
        }
    }
}
