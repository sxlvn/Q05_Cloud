package ru.q05cloud.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Плоский тумблер в стиле остального интерфейса: скруглённый трек + круглый бегунок.
 * Штатный android.widget.Switch на этом ГУ (160 dpi) получается слишком мелким,
 * поэтому размер задаётся LayoutParams, а рисуем сами.
 */
public class Toggle extends View {

    private static final int TRACK_OFF = Q05Theme.TRACK_OFF;
    private static final int TRACK_ON = Q05Theme.TRACK_ON;
    private static final int THUMB_OFF = 0xFFFFFFFF;
    private static final int THUMB_ON = 0xFFFFFFFF;
    private static final int FOCUS = 0xFF79B4EE;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private boolean checked;
    private float pos;              // 0 = выкл, 1 = вкл
    private ValueAnimator anim;

    public Toggle(Context c) {
        super(c);
        setClickable(true);
        setFocusable(true);
        focusPaint.setStyle(Paint.Style.STROKE);
        focusPaint.setStrokeWidth(Ui.dp(c, 1.5f));
        focusPaint.setColor(FOCUS);
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean v) {
        if (checked == v) return;
        checked = v;
        final float target = v ? 1f : 0f;
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(pos, target);
        anim.setDuration(170);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator a) {
                pos = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.start();
    }

    /** Клик сначала переключает состояние, потом вызывает OnClickListener. */
    @Override
    public boolean performClick() {
        setChecked(!checked);
        return super.performClick();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float trackW = Q05Theme.dp(getContext(), 94);
        float trackH = Q05Theme.dp(getContext(), 52);
        float left = (w - trackW) / 2f;
        float top = (h - trackH) / 2f;
        float radius = trackH / 2f;

        int alpha = isPressed() ? 215 : 255;
        paint.setAlpha(alpha);

        rect.set(left, top, left + trackW, top + trackH);
        paint.setColor(blend(TRACK_OFF, TRACK_ON, pos));
        canvas.drawRoundRect(rect, radius, radius, paint);

        float pad = Q05Theme.dp(getContext(), 6);
        float d = Q05Theme.dp(getContext(), 40);
        float thumbLeft = left + pad + (trackW - 2 * pad - d) * pos;
        paint.setColor(blend(THUMB_OFF, THUMB_ON, pos));
        canvas.drawCircle(thumbLeft + d / 2f, top + trackH / 2f, d / 2f, paint);

        if (isFocused()) {
            rect.set(left - Ui.dp(getContext(), 1), top - Ui.dp(getContext(), 1),
                    left + trackW + Ui.dp(getContext(), 1), top + trackH + Ui.dp(getContext(), 1));
            canvas.drawRoundRect(rect, radius + Ui.dp(getContext(), 1),
                    radius + Ui.dp(getContext(), 1), focusPaint);
        }
    }

    private static int blend(int a, int b, float t) {
        int aa = Color.alpha(a), ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
        int ba = Color.alpha(b), br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);
        return Color.argb(
                (int) (aa + (ba - aa) * t),
                (int) (ar + (br - ar) * t),
                (int) (ag + (bg - ag) * t),
                (int) (ab + (bb - ab) * t));
    }
}
