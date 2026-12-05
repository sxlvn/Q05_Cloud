package ru.q05cloud.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;

/** Кадр для облачного снимка: DVR/фото, затем EVS (как у стороннего приложения для 4G). */
final class CameraFrames {

    private CameraFrames() { }

    static byte[] capture(Context ctx, DvrFrames.View view, boolean ignitionOff) {
        try {
            DvrFrames.Snapshot frame = DvrFrames.requestedSnapshot(ctx, view, ignitionOff);
            if (frame != null && frame.jpeg != null && frame.jpeg.length > 0) return frame.jpeg;
        } catch (Throwable ignored) { }
        try {
            String r = EvsCamera.start();
            Booker.appendLog("[камеры] EVS fallback: " + r);
            if (!"EVS: сессия открыта".equals(r)) return null;
            try {
                byte[] jpeg = EvsCamera.frame(1500L);
                if (jpeg == null) return null;
                return prepare(jpeg, view);
            } finally {
                try { EvsCamera.stop(); } catch (Throwable ignored) { }
            }
        } catch (Throwable t) {
            Booker.appendLog("[камеры] EVS fallback ERR " + t);
            return null;
        }
    }

    private static byte[] prepare(byte[] jpeg, DvrFrames.View view) {
        if (view == DvrFrames.View.OVERVIEW) return jpeg;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            Bitmap bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            if (bmp == null) return jpeg;
            try {
                int[] r = view.bounds(bmp.getWidth(), bmp.getHeight());
                Bitmap crop = Bitmap.createBitmap(bmp, r[0], r[1], r[2], r[3]);
                try {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    crop.compress(Bitmap.CompressFormat.JPEG, 60, out);
                    return out.toByteArray();
                } finally { crop.recycle(); }
            } finally { bmp.recycle(); }
        } catch (Throwable t) {
            return jpeg;
        }
    }

    /** Cloud relay accepts <=256 KB; 4G uplink is safer with a compact payload. */
    static byte[] fitCloud(byte[] jpeg) {
        if (jpeg == null) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            int max = 320;
            int sample = 1;
            while (o.outWidth / (sample * 2) >= max || o.outHeight / (sample * 2) >= max) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            if (bmp == null) return jpeg;
            try {
                int w = bmp.getWidth(), h = bmp.getHeight();
                float scale = Math.min(1f, Math.min(max / (float) w, max / (float) h));
                Bitmap scaled = scale < 1f
                        ? Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), true)
                        : bmp;
                try {
                    byte[] best = null;
                    for (int q = 58; q >= 12; q -= 6) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        scaled.compress(Bitmap.CompressFormat.JPEG, q, out);
                        byte[] bytes = out.toByteArray();
                        if (best == null || bytes.length < best.length) best = bytes;
                        if (bytes.length <= 4096) return bytes;
                    }
                    if (best != null) return best;
                } finally { if (scaled != bmp) scaled.recycle(); }
            } finally { bmp.recycle(); }
        } catch (Throwable ignored) { }
        return jpeg;
    }
}
