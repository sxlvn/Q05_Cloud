package ru.q05cloud.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Reads a frame from the recorder without opening or controlling a camera session. */
final class DvrFrames {
    private static final long MAX_FILE_AGE_MS = 240_000;
    private static final int MAX_ATTEMPTS = 3;
    private static final int MAX_JPEG_BYTES = 256 * 1024;
    private static long lastPhotoRequest = -5000L;

    private DvrFrames() { }

    private static List<File> recentSegments(long now) {
        List<File> segments = new ArrayList<>();
        File[] volumes = new File("/storage").listFiles();
        if (volumes == null) return segments;
        for (File volume : volumes) {
            File[] files = new File(volume, "NOR").listFiles();
            if (files == null) continue;
            for (File file : files) {
                long age = now - file.lastModified();
                if (file.isFile() && file.getName().toLowerCase(Locale.ROOT).endsWith(".ts")
                        && age >= 0 && age <= MAX_FILE_AGE_MS && file.length() > 0) {
                    segments.add(file);
                }
            }
        }
        segments.sort(new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        return segments;
    }

    private static Bitmap decode(File segment) {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try (FileInputStream input = new FileInputStream(segment)) {
            reader.setDataSource(input.getFD());
            String duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (duration == null) return null;
            long durationMs = Long.parseLong(duration);
            if (durationMs <= 0) return null;
            String width = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String height = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            if (width == null || height == null) return null;
            int w = Integer.parseInt(width);
            int h = Integer.parseInt(height);
            if (w <= 0 || h <= 0) return null;
            double scale = Math.min(1, Math.min(960.0 / w, 720.0 / h));
            return reader.getScaledFrameAtTime(Math.max(0, durationMs - 1500) * 1000,
                    MediaMetadataRetriever.OPTION_PREVIOUS_SYNC,
                    Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)));
        } catch (Exception e) {
            return null;
        } finally {
            try { reader.release(); } catch (Exception ignored) { }
        }
    }

    enum View {
        OVERVIEW(-1), FRONT(0), REAR(1), LEFT(2), RIGHT(3);

        private final int quadrant;

        View(int quadrant) {
            this.quadrant = quadrant;
        }

        int[] bounds(int width, int height) {
            if (width < 2 || height < 2) throw new IllegalArgumentException("DVR frame too small");
            if (quadrant < 0) return new int[]{0, 0, width, height};
            int x = (quadrant & 1) == 0 ? 0 : width / 2;
            int y = quadrant < 2 ? 0 : height / 2;
            return new int[]{x, y, x == 0 ? width / 2 : width - x, y == 0 ? height / 2 : height - y};
        }

        Bitmap crop(Bitmap frame) {
            int[] rect = bounds(frame.getWidth(), frame.getHeight());
            return this == OVERVIEW ? frame : Bitmap.createBitmap(frame, rect[0], rect[1], rect[2], rect[3]);
        }
    }

    static final class Snapshot {
        final byte[] jpeg;
        final int width;
        final int height;
        final long recordingUpdatedAt;

        Snapshot(byte[] jpeg, int width, int height, long recordingUpdatedAt) {
            this.jpeg = jpeg;
            this.width = width;
            this.height = height;
            this.recordingUpdatedAt = recordingUpdatedAt;
        }
    }

    private static Snapshot encode(Bitmap frame, View view, long recordingUpdatedAt) {
        if (frame.getWidth() < 2 || frame.getHeight() < 2) return null;
        Bitmap selected = view.crop(frame);
        try {
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            for (int quality : new int[]{78, 55, 35}) {
                jpeg.reset();
                if (selected.compress(Bitmap.CompressFormat.JPEG, quality, jpeg)
                        && jpeg.size() > 0 && jpeg.size() <= MAX_JPEG_BYTES) {
                    return new Snapshot(jpeg.toByteArray(), selected.getWidth(), selected.getHeight(), recordingUpdatedAt);
                }
            }
            return null;
        } finally {
            if (selected != frame) selected.recycle();
        }
    }

    static Snapshot snapshot(View view) {
        return snapshot(view, MAX_FILE_AGE_MS);
    }

    private static Snapshot snapshot(View view, long maxAgeMs) {
        List<File> segments = recentSegments(System.currentTimeMillis());
        for (int i = 0; i < Math.min(segments.size(), MAX_ATTEMPTS); i++) {
            File file = segments.get(i);
            long recordingUpdatedAt = file.lastModified();
            if (System.currentTimeMillis() - recordingUpdatedAt > maxAgeMs) break;
            Bitmap frame = decode(file);
            if (frame == null) continue;
            try {
                Snapshot snapshot = encode(frame, view, recordingUpdatedAt);
                if (snapshot != null) return snapshot;
            } finally {
                frame.recycle();
            }
        }
        return null;
    }

    static Snapshot requestedSnapshot(Context context, View view, boolean ignitionOff) {
        if (ignitionOff) {
            // Пока машина выключена, DVR уже не пишет: свежий кадр может быть
            // старше 15 секунд. Сначала пробуем фото, затем свежие записи,
            // затем старую запись в пределах MAX_FILE_AGE_MS (как раньше).
            Snapshot photo = requestPhoto(context, view);
            if (photo != null) return photo;
            Snapshot recent = snapshot(view, 15_000L);
            return recent != null ? recent : snapshot(view);
        }
        Snapshot recording = snapshot(view);
        return recording != null ? recording : requestPhoto(context, view);
    }

    private static File newestPhoto() {
        File newest = null;
        for (String root : new String[]{"/storage", "/mnt/media_rw"}) {
            File[] volumes = new File(root).listFiles();
            if (volumes == null) continue;
            for (File volume : volumes) {
                File[] photos = new File(volume, "PHO").listFiles();
                if (photos == null) continue;
                for (File photo : photos) {
                    if (!photo.isFile() || !photo.getName().toLowerCase(Locale.ROOT).endsWith(".jpg")) continue;
                    if (photo.length() < 50000L) continue;
                    if (newest == null || photo.lastModified() > newest.lastModified()) newest = photo;
                }
            }
        }
        return newest;
    }

    private static synchronized Snapshot requestPhoto(Context context, View view) {
        long tick = SystemClock.elapsedRealtime();
        if (tick - lastPhotoRequest < 5000L) return null;
        lastPhotoRequest = tick;
        File previous = newestPhoto();
        long previousTime = previous == null ? 0L : previous.lastModified();
        long previousLength = previous == null ? 0L : previous.length();
        long wallTime = System.currentTimeMillis();
        try {
            context.sendBroadcast(new Intent("com.incall.dvr.action.TAKE_PHOTO"));
        } catch (RuntimeException e) {
            return null;
        }
        while (SystemClock.elapsedRealtime() - tick < 1800L) {
            File photo = newestPhoto();
            if (photo != null && photo.lastModified() >= wallTime - 2000L &&
                    (!photo.equals(previous) || photo.lastModified() != previousTime || photo.length() != previousLength)) {
                BitmapFactory.Options size = new BitmapFactory.Options();
                size.inSampleSize = 2;
                Bitmap image = BitmapFactory.decodeFile(photo.getAbsolutePath(), size);
                if (image != null) {
                    try {
                        return encode(image, view, photo.lastModified());
                    } finally {
                        image.recycle();
                    }
                }
            }
            SystemClock.sleep(100L);
        }
        return null;
    }

    /** Returns metadata only. The JPEG stays in process memory. */
    static String probe(String name) {
        View view;
        try {
            view = View.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return "камеры: неизвестный ракурс";
        }
        Snapshot frame = snapshot(view);
        if (frame == null) return "камеры: не удалось получить JPEG из свежей записи DVR";
        long age = Math.max(0, (System.currentTimeMillis() - frame.recordingUpdatedAt) / 1000);
        return "камеры: " + name + " " + frame.width + "x" + frame.height + ", "
                + frame.jpeg.length + " байт, запись обновлена " + age + " с назад";
    }
}
