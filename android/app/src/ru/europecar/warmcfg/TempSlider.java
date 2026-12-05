package ru.q05cloud.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/**
 * Крупный слайдер температуры: быстрый выбор по всей ширине карточки,
 * шаг 0,5 °C, сохранение — только по отпусканию.
 */
public class TempSlider extends View {

    public interface Listener {
        void onTempChanged(float value, boolean committed);
    }

    private static final float MIN = 17.5f;
    private static final float MAX = 32.5f;
    private static final float STEP = 0.5f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF();
    private float value = 24f;
    private Listener listener;

    public TempSlider(Context c) {
        super(c);
        setFocusable(true);
        setClickable(true);
        tickPaint.setColor(Ui.STROKE);
        tickPaint.setStrokeWidth(Math.max(1, Ui.dp(c, 1)));
        labelPaint.setColor(Ui.DIM);
        labelPaint.setTextSize(Ui.dp(c, 10.5f));
        labelPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setValue(float v) {
        value = clampSnap(v);
        invalidate();
    }

    private float clampSnap(float v) {
        v = Math.max(MIN, Math.min(MAX, v));
        return Math.round(v / STEP) * STEP;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int def = Ui.dp(getContext(), 56);
        int h = resolveSize(def, heightMeasureSpec);
        int w = resolveSize(getSuggestedMinimumWidth(), widthMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float pad = Ui.dp(getContext(), 14);
        float left = pad;
        float right = w - pad;
        float cy = h / 2f;
        float trackH = Ui.dp(getContext(), 8);

        track.set(left, cy - trackH / 2f, right, cy + trackH / 2f);
        paint.setShader(new LinearGradient(left, 0, right, 0,
                new int[]{0xFF3987DB, 0xFF35B879, 0xFFF2A33C, 0xFFE35D5D},
                null, Shader.TileMode.CLAMP));
        c.drawRoundRect(track, trackH / 2f, trackH / 2f, paint);
        paint.setShader(null);

        float p = (value - MIN) / (MAX - MIN);
        float vx = left + (right - left) * p;

        // деления по целым градусам
        tickPaint.setColor(0xFF39434D);
        for (int t = 18; t <= 32; t++) {
            float tx = left + (right - left) * ((t - MIN) / (MAX - MIN));
            float len = (t % 4 == 0) ? Ui.dp(getContext(), 10) : Ui.dp(getContext(), 6);
            c.drawLine(tx, cy + trackH / 2f + Ui.dp(getContext(), 4),
                    tx, cy + trackH / 2f + Ui.dp(getContext(), 4) + len, tickPaint);
        }
        // подписи — точно под значениями шкалы
        String[] marks = {"LO", "20°", "24°", "28°", "HI"};
        for (int i = 0; i < marks.length; i++) {
            float value = i == 0 ? MIN : (i == 4 ? MAX : 20f + (i - 1) * 4f);
            float tx = left + (right - left) * ((value - MIN) / (MAX - MIN));
            c.drawText(marks[i], tx, h - Ui.dp(getContext(), 2), labelPaint);
        }

        float d = Ui.dp(getContext(), 26);
        paint.setColor(0xFFFFFFFF);
        c.drawCircle(vx, cy, d / 2f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(getContext(), 4));
        paint.setColor(Ui.ACCENT);
        c.drawCircle(vx, cy, d / 2f - Ui.dp(getContext(), 2), paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE: {
                float w = getWidth();
                float pad = Ui.dp(getContext(), 14);
                float p = (e.getX() - pad) / Math.max(1f, w - 2f * pad);
                setValue(MIN + p * (MAX - MIN));
                if (listener != null) listener.onTempChanged(value, false);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (listener != null) listener.onTempChanged(value, true);
                performClick();
                return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}
