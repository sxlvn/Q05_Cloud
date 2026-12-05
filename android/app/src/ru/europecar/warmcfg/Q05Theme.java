package ru.q05cloud.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;

/** Единые токены Q05 Cloud V4. Все экраны используют только эти значения. */
final class Q05Theme {
    static final int BG = 0xFF08090C;
    static final int SURFACE = 0xFF141519;
    static final int SURFACE2 = 0xFF1C1D22;
    static final int TILE_SURFACE = 0xFF242529;
    static final int TEXT = 0xFFFFFFFF;
    static final int MUTED = 0xFF9A9BA3;
    static final int NAV_INACTIVE = 0xFF90919A;
    static final int BUTTON = 0xFF24252C;
    static final int SAVE_BUTTON = 0xFF30333A;
    static final int SAVE_TEXT = 0xFFF3F4F6;
    static final int ACTIVE_TAB = 0xFF6A94FF;
    static final int ACTIVE_TAB_BG = 0x212F6BFF;
    static final int ICON_INACTIVE = 0xFFC6C8D1;
    static final int ICON_BG = 0x0FFFFFFF;
    static final int ACTIVE_ICON = 0xFF8BBB9A;
    static final int ACTIVE_ICON_BG = 0x248BBB9A;
    static final int WARN = 0xFFD3AA70;
    static final int WARN_BG = 0x21D3AA70;
    static final int STROKE = 0x13FFFFFF;
    static final int BUTTON_BORDER = 0x24FFFFFF;
    static final int SEG_BG = 0x333F8F66;
    static final int SEG_BORDER = 0x803F8F66;
    static final int SEG_TEXT = 0xFFB6E0C8;
    static final int TRACK_ON = 0xFF46775C;
    static final int TRACK_OFF = 0x1FFFFFFF;

    static final float SCREEN = 32;
    static final float HEADER = 88;
    static final float GAP_HEADER = 20;
    static final float CARD_PAD = 24;
    static final float TILE_GAP = 16;
    static final float TILE_H = 28;
    static final float ICON_GAP = 24;
    static final float GROUP_GAP = 20;
    static final float CARD_GAP = 16;
    static final float INNER_PAD = 20;

    private Q05Theme() { }

    static Typeface typeface(int weight) {
        if (weight >= 600) return Typeface.create("sans-serif", Typeface.BOLD);
        if (weight >= 500) return Typeface.create("sans-serif-medium", Typeface.NORMAL);
        return Typeface.create("sans-serif", Typeface.NORMAL);
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    static Drawable background(Context c) { return new BackgroundDrawable(c.getResources().getDisplayMetrics().density); }

    static Drawable outerCard(Context c) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{SURFACE2, SURFACE2, SURFACE});
        d.setCornerRadius(dp(c, 28));
        d.setStroke(dp(c, 1), STROKE);
        return d;
    }

    static Drawable tile(Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(TILE_SURFACE);
        d.setCornerRadius(dp(c, 26));
        d.setStroke(dp(c, 1), STROKE);
        return d;
    }

    static Drawable innerCard(Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(SURFACE2);
        d.setCornerRadius(dp(c, 20));
        d.setStroke(dp(c, 1), STROKE);
        return d;
    }

    static Drawable modal(Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(SURFACE);
        d.setCornerRadius(dp(c, 28));
        d.setStroke(dp(c, 1), BUTTON_BORDER);
        return d;
    }

    static Drawable button(Context c, boolean save) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(save ? SAVE_BUTTON : BUTTON);
        d.setCornerRadius(dp(c, 16));
        d.setStroke(dp(c, 1), BUTTON_BORDER);
        return d;
    }

    static Drawable stepButton(Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(BUTTON);
        d.setCornerRadius(dp(c, 14));
        d.setStroke(dp(c, 1), BUTTON_BORDER);
        return d;
    }

    static Drawable segment(Context c, boolean on) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(on ? SEG_BG : BUTTON);
        d.setCornerRadius(dp(c, 16));
        d.setStroke(dp(c, 1), on ? SEG_BORDER : BUTTON_BORDER);
        return d;
    }

    /** Два эллиптических радиальных градиента на базовом #08090C. */
    static final class BackgroundDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Shader purple, blue;
        private int w, h;
        private final float density;

        BackgroundDrawable(float density) { this.density = density; }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }

        @Override protected void onBoundsChange(Rect b) {
            w = Math.max(1, b.width()); h = Math.max(1, b.height());
            // Холст: эллипс через масштаб единичного радиального градиента.
            purple = radial(Color.argb(26, 96, 64, 255), w * 0.92f, h * 0.04f,
                    dp(800), dp(380), 0.62f);
            blue = radial(Color.argb(43, 47, 107, 255), w * 0.14f, h * -0.22f,
                    dp(1100), dp(480), 0.64f);
        }

        private int dp(float v) {
            // density 160 => 1dp = 1px; фон рисуется в px экрана.
            return Math.round(v * density);
        }

        private Shader radial(int color, float cx, float cy, float rx, float ry, float end) {
            Shader s = new RadialGradient(0, 0, 1f, new int[]{color, Color.TRANSPARENT},
                    new float[]{0f, end}, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setScale(rx, ry);
            m.postTranslate(cx, cy);
            s.setLocalMatrix(m);
            return s;
        }

        @Override public void draw(Canvas canvas) {
            canvas.drawColor(BG);
            paint.setShader(purple); canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(blue); canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
        }
    }
}