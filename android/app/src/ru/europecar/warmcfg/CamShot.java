package ru.q05cloud.app;

import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;

import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Прямой снимок с камеры через Camera2. Нужен для камер на выключенной
 * машине: DVR-запись там не идёт, а вот камеры (в том числе EVS) могут
 * отдавать кадр, как это делает демон стороннего приложения.
 */
final class CamShot {

    private CamShot() { }

    static String list(Context ctx) {
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return "нет менеджера камер";
            StringBuilder sb = new StringBuilder();
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                sb.append(id).append("(facing=").append(facing).append(") ");
            }
            return sb.length() == 0 ? "камер нет" : sb.toString().trim();
        } catch (Throwable t) {
            return "list ERR " + t;
        }
    }

    /** Снимок с камеры id. Возвращает JPEG или null. */
    static byte[] shot(Context ctx, String id, long timeoutMs) {
        HandlerThread thread = new HandlerThread("q05-cam");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        final CountDownLatch done = new CountDownLatch(1);
        final byte[][] out = new byte[1][];
        final ImageReader[] readerRef = new ImageReader[1];
        final CameraDevice[] deviceRef = new CameraDevice[1];
        final CameraCaptureSession[] sessionRef = new CameraCaptureSession[1];
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return null;
            final ImageReader reader = ImageReader.newInstance(1280, 720, ImageFormat.JPEG, 2);
            readerRef[0] = reader;
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader r) {
                    try {
                        Image image = r.acquireNextImage();
                        if (image != null) {
                            try {
                                ByteBuffer buf = image.getPlanes()[0].getBuffer();
                                byte[] data = new byte[buf.remaining()];
                                buf.get(data);
                                out[0] = data;
                            } finally {
                                image.close();
                            }
                        }
                    } catch (Throwable ignored) { }
                    done.countDown();
                }
            }, handler);

            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice device) {
                    deviceRef[0] = device;
                    try {
                        device.createCaptureSession(java.util.Collections.singletonList(reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    @Override
                                    public void onConfigured(CameraCaptureSession session) {
                                        sessionRef[0] = session;
                                        try {
                                            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                                            b.addTarget(reader.getSurface());
                                            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                                            session.capture(b.build(), new CameraCaptureSession.CaptureCallback() { }, handler);
                                        } catch (Throwable t) {
                                            done.countDown();
                                        }
                                    }

                                    @Override
                                    public void onConfigureFailed(CameraCaptureSession session) {
                                        done.countDown();
                                    }
                                }, handler);
                    } catch (Throwable t) {
                        done.countDown();
                    }
                }

                @Override
                public void onDisconnected(CameraDevice device) {
                    done.countDown();
                }

                @Override
                public void onError(CameraDevice device, int error) {
                    done.countDown();
                }
            }, handler);

            done.await(timeoutMs, TimeUnit.MILLISECONDS);
            return out[0];
        } catch (Throwable t) {
            return null;
        } finally {
            try { if (sessionRef[0] != null) sessionRef[0].close(); } catch (Throwable ignored) { }
            try { if (deviceRef[0] != null) deviceRef[0].close(); } catch (Throwable ignored) { }
            try { if (readerRef[0] != null) readerRef[0].close(); } catch (Throwable ignored) { }
            try { thread.quitSafely(); } catch (Throwable ignored) { }
        }
    }
}
