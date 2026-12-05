package ru.q05cloud.app;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/**
 * Набор линейных иконок, нарисованных на Canvas в сетке 24×24.
 * Своя библиотека не нужна: проект собирается без Gradle/зависимостей,
 * а системные drawable на этом ГУ выглядят устаревшими.
 */
final class Icons {

    static final int SHIELD = 1;
    static final int BATTERY = 2;
    static final int FAN = 3;
    static final int STEERING = 4;
    static final int SLIDERS = 5;
    static final int SPEAKER = 6;
    static final int JOURNAL = 7;
    static final int REFRESH = 8;
    static final int PLAY = 9;
    static final int CLOCK = 10;
    static final int CHEVRON_DOWN = 11;
    static final int CHEVRON_UP = 12;
    static final int WIFI = 13;
    static final int BLUETOOTH = 14;
    static final int MINUS = 15;
    static final int PLUS = 16;
    static final int INFO = 17;
    static final int TERMINAL = 18;
    static final int CHECK = 19;
    static final int SUN = 20;
    static final int SNOW = 21;
    static final int SEAT = 22;
    static final int CAMERA = 23;
    static final int CLOSE = 24;
    static final int LOW_BEAM = 25;
    static final int POSITION = 26;
    static final int FOG = 27;
    static final int PLAY_OUTLINE = 28;
    static final int BATTERY_HEAT = 29;
    static final int DOTS = 30;

    private Icons() { }

    static void draw(Canvas canvas, int type, int color, float sizePx, float strokePx) {
        if (sizePx <= 0) return;
        float s = sizePx / 24f;
        canvas.save();
        canvas.scale(s, s);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        float sw = Math.max(0.7f, strokePx / s);

        switch (type) {
            case SHIELD: shield(canvas, p, sw); break;
            case BATTERY: battery(canvas, p, sw); break;
            case FAN: fan(canvas, p, sw); break;
            case STEERING: steering(canvas, p, sw); break;
            case SLIDERS: sliders(canvas, p, sw); break;
            case SPEAKER: speaker(canvas, p, sw); break;
            case JOURNAL: journal(canvas, p, sw); break;
            case REFRESH: refresh(canvas, p, sw); break;
            case PLAY: play(canvas, p); break;
            case CLOCK: clock(canvas, p, sw); break;
            case CHEVRON_DOWN: chevron(canvas, p, sw, false); break;
            case CHEVRON_UP: chevron(canvas, p, sw, true); break;
            case WIFI: wifi(canvas, p, sw); break;
            case BLUETOOTH: bluetooth(canvas, p, sw); break;
            case MINUS: line(canvas, p, sw, 6, 12, 18, 12); break;
            case PLUS:
                line(canvas, p, sw, 6, 12, 18, 12);
                line(canvas, p, sw, 12, 6, 12, 18);
                break;
            case INFO: info(canvas, p, sw); break;
            case TERMINAL: terminal(canvas, p, sw); break;
            case CHECK: check(canvas, p, sw); break;
            case SUN: sun(canvas, p, sw); break;
            case SNOW: snow(canvas, p, sw); break;
            case SEAT: seat(canvas, p, sw); break;
            case CAMERA: camera(canvas, p, sw); break;
            case CLOSE: close(canvas, p, sw); break;
            case LOW_BEAM: lowBeam(canvas, p, sw); break;
            case POSITION: position(canvas, p, sw); break;
            case FOG: fog(canvas, p, sw); break;
            case PLAY_OUTLINE: playOutline(canvas, p, sw); break;
            case BATTERY_HEAT: batteryHeat(canvas, p, sw); break;
            case DOTS: dots(canvas, p); break;
            default: break;
        }
        canvas.restore();
    }

    private static void camera(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        Path body = new Path();
        body.addRoundRect(new RectF(3f, 7f, 21f, 19.5f), 3.2f, 3.2f, Path.Direction.CW);
        c.drawPath(body, p);
        Path hump = new Path();
        hump.moveTo(8.5f, 7f);
        hump.lineTo(10f, 4.6f);
        hump.lineTo(14f, 4.6f);
        hump.lineTo(15.5f, 7f);
        c.drawPath(hump, p);
        c.drawCircle(12f, 13.2f, 3.1f, p);
    }

    private static void batteryHeat(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawRoundRect(new RectF(2f, 6f, 20f, 18f), 2.5f, 2.5f, p);
        c.drawLine(23f, 10f, 23f, 14f, p);
        Path w = new Path();
        w.moveTo(7f, 15f); w.quadTo(5f, 13f, 7f, 11f); w.quadTo(9f, 9f, 7f, 8f);
        c.drawPath(w, p);
        w = new Path(); w.moveTo(11f, 15f); w.quadTo(9f, 13f, 11f, 11f); w.quadTo(13f, 9f, 11f, 8f); c.drawPath(w, p);
        w = new Path(); w.moveTo(15f, 15f); w.quadTo(13f, 13f, 15f, 11f); w.quadTo(17f, 9f, 15f, 8f); c.drawPath(w, p);
    }

    private static void dots(Canvas c, Paint p) {
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(5f, 12f, 1.5f, p);
        c.drawCircle(12f, 12f, 1.5f, p);
        c.drawCircle(19f, 12f, 1.5f, p);
    }

    private static void playOutline(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawCircle(12f, 12f, 9f, p);
        Path path = new Path();
        path.moveTo(10f, 8f);
        path.lineTo(16f, 12f);
        path.lineTo(10f, 16f);
        path.close();
        c.drawPath(path, p);
    }

    private static void close(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawLine(6f, 6f, 18f, 18f, p);
        c.drawLine(18f, 6f, 6f, 18f, p);
    }

    private static void lowBeam(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        Path path = new Path();
        path.moveTo(12f, 5f);
        path.cubicTo(17f, 5f, 21f, 7.5f, 21f, 12f);
        path.cubicTo(21f, 16.5f, 17f, 19f, 12f, 19f);
        path.close();
        c.drawPath(path, p);
        c.drawLine(3f, 9f, 9f, 6f, p);
        c.drawLine(3f, 13f, 9f, 10f, p);
        c.drawLine(3f, 17f, 9f, 14f, p);
    }

    private static void position(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawArc(new RectF(5f, 6f, 15f, 18f), 90f, 180f, false, p);
        c.drawArc(new RectF(9f, 6f, 19f, 18f), 270f, 180f, false, p);
        c.drawLine(1f, 7f, 3f, 9f, p);
        c.drawLine(1f, 12f, 3f, 12f, p);
        c.drawLine(1f, 17f, 3f, 15f, p);
        c.drawLine(23f, 7f, 21f, 9f, p);
        c.drawLine(23f, 12f, 21f, 12f, p);
        c.drawLine(23f, 17f, 21f, 15f, p);
    }

    private static void fog(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        Path path = new Path();
        path.moveTo(12f, 5f);
        path.cubicTo(7f, 5f, 3f, 7.5f, 3f, 12f);
        path.cubicTo(3f, 16.5f, 7f, 19f, 12f, 19f);
        path.close();
        c.drawPath(path, p);
        c.drawLine(14f, 8f, 21f, 8f, p);
        c.drawLine(14f, 12f, 21f, 12f, p);
        c.drawLine(14f, 16f, 21f, 16f, p);
        c.drawLine(17f, 5f, 19f, 9f, p);
        c.drawLine(19f, 9f, 17f, 14f, p);
        c.drawLine(17f, 14f, 19f, 19f, p);
    }

    private static void shield(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        Path path = new Path();
        path.moveTo(12f, 2.8f);
        path.lineTo(19f, 5.4f);
        path.lineTo(19f, 11.2f);
        path.cubicTo(19f, 16.1f, 15.9f, 19.6f, 12f, 21.2f);
        path.cubicTo(8.1f, 19.6f, 5f, 16.1f, 5f, 11.2f);
        path.lineTo(5f, 5.4f);
        path.close();
        c.drawPath(path, p);

        p.setStyle(Paint.Style.FILL);
        c.drawCircle(12f, 9.9f, 1.35f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawLine(12f, 11.2f, 12f, 14.3f, p);
    }

    private static void battery(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        RectF body = new RectF(2.5f, 7f, 18.6f, 17f);
        c.drawRoundRect(body, 2.2f, 2.2f, p);
        RectF cap = new RectF(19.2f, 9.9f, 21.4f, 14.1f);
        c.drawRoundRect(cap, 1.2f, 1.2f, p);

        p.setStyle(Paint.Style.FILL);
        RectF level = new RectF(5.1f, 9.5f, 12.8f, 14.5f);
        c.drawRoundRect(level, 1.1f, 1.1f, p);
    }

    private static void fan(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        for (int i = 0; i < 4; i++) {
            c.save();
            c.rotate(i * 90f, 12f, 12f);
            RectF blade = new RectF(9.9f, 3.1f, 14.1f, 11.1f);
            c.drawOval(blade, p);
            c.restore();
        }
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(12f, 12f, 1.45f, p);
    }

    private static void steering(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawCircle(12f, 12f, 8.6f, p);
        c.drawCircle(12f, 12f, 3.0f, p);
        c.drawLine(9.2f, 12f, 3.6f, 12f, p);
        c.drawLine(14.8f, 12f, 20.4f, 12f, p);
        c.drawLine(12f, 15.0f, 12f, 20.5f, p);
    }

    private static void sliders(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        line(c, p, sw, 3.5f, 7f, 20.5f, 7f);
        line(c, p, sw, 3.5f, 12f, 20.5f, 12f);
        line(c, p, sw, 3.5f, 17f, 20.5f, 17f);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(8.4f, 7f, 2.15f, p);
        c.drawCircle(16.0f, 12f, 2.15f, p);
        c.drawCircle(11.0f, 17f, 2.15f, p);
    }

    private static void speaker(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        Path path = new Path();
        path.moveTo(3.8f, 9.4f);
        path.lineTo(7.6f, 9.4f);
        path.lineTo(12.2f, 5.2f);
        path.lineTo(12.2f, 18.8f);
        path.lineTo(7.6f, 14.6f);
        path.lineTo(3.8f, 14.6f);
        path.close();
        c.drawPath(path, p);
        RectF a1 = new RectF(10.6f, 5.2f, 21.0f, 18.8f);
        c.drawArc(a1, -55f, 110f, false, p);
        RectF a2 = new RectF(10.6f, 8.2f, 17.4f, 15.8f);
        c.drawArc(a2, -55f, 110f, false, p);
    }

    private static void journal(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        RectF page = new RectF(4.5f, 2.8f, 19.5f, 21.2f);
        c.drawRoundRect(page, 2.4f, 2.4f, p);
        line(c, p, sw, 8f, 8f, 16f, 8f);
        line(c, p, sw, 8f, 12f, 16f, 12f);
        line(c, p, sw, 8f, 16f, 13.5f, 16f);
    }

    private static void refresh(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        RectF r = new RectF(4.4f, 4.4f, 19.6f, 19.6f);
        c.drawArc(r, 55f, 285f, false, p);
        Path head = new Path();
        head.moveTo(17.2f, 3.0f);
        head.lineTo(17.2f, 8.1f);
        head.lineTo(12.3f, 5.8f);
        p.setStyle(Paint.Style.FILL);
        c.drawPath(head, p);
    }

    private static void play(Canvas c, Paint p) {
        p.setStyle(Paint.Style.FILL);
        Path path = new Path();
        path.moveTo(8.2f, 4.9f);
        path.lineTo(19.4f, 12f);
        path.lineTo(8.2f, 19.1f);
        path.close();
        p.setStrokeWidth(1.6f);
        p.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(path, p);
    }

    private static void clock(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawCircle(12f, 12f, 8.4f, p);
        c.drawLine(12f, 6.7f, 12f, 12f, p);
        c.drawLine(12f, 12f, 15.9f, 14.2f, p);
    }

    private static void chevron(Canvas c, Paint p, float sw, boolean up) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        Path path = new Path();
        if (up) {
            path.moveTo(7f, 14f);
            path.lineTo(12f, 9f);
            path.lineTo(17f, 14f);
        } else {
            path.moveTo(7f, 10f);
            path.lineTo(12f, 15f);
            path.lineTo(17f, 10f);
        }
        c.drawPath(path, p);
    }

    private static void wifi(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        float[] radii = {4.4f, 8.2f, 12.0f};
        for (float r : radii) {
            RectF arc = new RectF(12f - r, 19f - r, 12f + r, 19f + r);
            c.drawArc(arc, 225f, 90f, false, p);
        }
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(12f, 18.6f, 1.35f, p);
    }

    private static void bluetooth(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        Path path = new Path();
        path.moveTo(7.4f, 7.4f);
        path.lineTo(16.6f, 16.6f);
        path.lineTo(12f, 20.6f);
        path.lineTo(12f, 3.4f);
        path.lineTo(16.6f, 7.4f);
        path.lineTo(7.4f, 16.6f);
        c.drawPath(path, p);
    }

    private static void info(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawCircle(12f, 12f, 8.6f, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(12f, 7.7f, 1.25f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawLine(12f, 10.7f, 12f, 16.8f, p);
    }

    private static void terminal(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        RectF r = new RectF(3f, 5f, 21f, 19f);
        c.drawRoundRect(r, 2.2f, 2.2f, p);
        Path path = new Path();
        path.moveTo(6.8f, 9.5f);
        path.lineTo(9.8f, 12f);
        path.lineTo(6.8f, 14.5f);
        c.drawPath(path, p);
        c.drawLine(11.8f, 15f, 17f, 15f, p);
    }

    private static void check(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        Path path = new Path();
        path.moveTo(4.8f, 12.4f);
        path.lineTo(9.6f, 17.2f);
        path.lineTo(19.4f, 7.0f);
        c.drawPath(path, p);
    }

    private static void sun(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawCircle(12f, 12f, 4.4f, p);
        for (int i = 0; i < 8; i++) {
            c.save();
            c.rotate(i * 45f, 12f, 12f);
            c.drawLine(12f, 2.6f, 12f, 5.2f, p);
            c.restore();
        }
    }

    private static void snow(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawLine(12f, 3f, 12f, 21f, p);
        c.drawLine(4.2f, 7.5f, 19.8f, 16.5f, p);
        c.drawLine(19.8f, 7.5f, 4.2f, 16.5f, p);
        // короткие лучи
        c.drawLine(12f, 3f, 9.8f, 5.2f, p);
        c.drawLine(12f, 3f, 14.2f, 5.2f, p);
        c.drawLine(12f, 21f, 9.8f, 18.8f, p);
        c.drawLine(12f, 21f, 14.2f, 18.8f, p);
    }

    private static void seat(Canvas c, Paint p, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);

        // отдельный подголовник
        android.graphics.RectF head = new android.graphics.RectF(8.0f, 2.8f, 12.0f, 7.0f);
        c.drawRoundRect(head, 2.0f, 2.0f, p);

        // спинка
        Path back = new Path();
        back.moveTo(8.4f, 7.4f);
        back.cubicTo(7.0f, 10.5f, 6.6f, 13.2f, 7.0f, 15.7f);
        back.cubicTo(7.2f, 16.6f, 7.9f, 17.2f, 8.8f, 17.2f);
        back.lineTo(10.2f, 17.2f);
        back.cubicTo(11.2f, 13.8f, 11.2f, 10.5f, 10.4f, 7.5f);
        c.drawPath(back, p);

        // подушка
        Path cushion = new Path();
        cushion.moveTo(9.0f, 17.0f);
        cushion.cubicTo(12.0f, 16.3f, 15.0f, 16.2f, 18.2f, 16.7f);
        cushion.cubicTo(19.6f, 16.9f, 20.2f, 17.8f, 20.2f, 19.2f);
        cushion.lineTo(20.2f, 19.8f);
        cushion.lineTo(8.8f, 19.8f);
        cushion.cubicTo(8.0f, 19.8f, 7.5f, 19.2f, 7.5f, 18.4f);
        c.drawPath(cushion, p);

    }

    private static void line(Canvas c, Paint p, float sw, float x1, float y1, float x2, float y2) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw);
        c.drawLine(x1, y1, x2, y2, p);
    }
}
