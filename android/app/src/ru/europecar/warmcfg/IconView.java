package ru.q05cloud.app;

import android.content.Context;
import android.graphics.Canvas;
import android.util.TypedValue;
import android.view.View;

/** Небольшой View, который рисует одну иконку из {@link Icons}. */
public class IconView extends View {

    private int type;
    private int color;
    private final float strokePx;

    public IconView(Context c, int type, int color) {
        super(c);
        this.type = type;
        this.color = color;
        this.strokePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.7f,
                getResources().getDisplayMetrics());
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setIcon(int type) {
        if (this.type == type) return;
        this.type = type;
        invalidate();
    }

    public void setColor(int color) {
        if (this.color == color) return;
        this.color = color;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int def = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24,
                getResources().getDisplayMetrics());
        int w = resolveSize(def, widthMeasureSpec);
        int h = resolveSize(def, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float size = Math.min(getWidth(), getHeight());
        if (size <= 0) return;
        float dx = (getWidth() - size) / 2f;
        float dy = (getHeight() - size) / 2f;
        canvas.save();
        canvas.translate(dx, dy);
        Icons.draw(canvas, type, color, size, strokePx);
        canvas.restore();
    }
}
