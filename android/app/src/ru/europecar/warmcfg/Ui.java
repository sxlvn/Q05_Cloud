package ru.q05cloud.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Единая дизайн-система экрана: палитра, типографика, отступы,
 * карточки, кнопки и состояния наведения/нажатия.
 */
final class Ui {

    // ---- палитра
    static final int BG = 0xFF101418;
    static final int CARD = 0xFF191F25;
    static final int CARD_SOFT = 0xFF20272F;
    static final int STROKE = 0xFF262F38;
    static final int STROKE_SOFT = 0xFF222A32;

    static final int TEXT = 0xFFE8EDF2;
    static final int MUTED = 0xFF89939E;
    static final int DIM = 0xFF8A96A3;              // было #6C7782 — 3.64:1, стало 5.52:1

    static final int ACCENT = 0xFF3987DB;           // иконки, рамки, индикаторы
    static final int ACCENT_BTN = 0xFF2C6FC4;       // заливка кнопок: белый текст 5.03:1
    static final int ACCENT_BTN_PRESSED = 0xFF245CA6;
    static final int ACCENT_TEXT = 0xFF79B4EE;      // синий текст: 7.58:1 на карточке
    static final int ACCENT_PRESSED = 0xFF2E72BE;
    static final int ACCENT_FOCUS = 0xFF79B4EE;
    static final int GREEN = 0xFF35B879;
    static final int TRACK_OFF = 0xFF39434D;

    static final int SEG_BG = 0xFF141A20;
    static final int SEG_PRESSED = 0xFF2B343D;
    static final int SECONDARY = 0xFF242D36;
    static final int SECONDARY_PRESSED = 0xFF2F3943;

    static final int JOURNAL_BG = 0xFF0C1014;
    static final int JOURNAL_TEXT = 0xFFC7D1DB;
    static final int JOURNAL_TIME = 0xFF70808D;

    static final int WHITE = 0xFFFFFFFF;

    static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface BOLD = Typeface.create("sans-serif", Typeface.BOLD);
    static final Typeface MONO = Typeface.MONOSPACE;

    private Ui() { }

    /** Базовая ширина макета: всё меряется в единицах макета, а не в пикселях. */
    static final float BASE_WIDTH = 1920f;

    /** Во сколько раз экран шире или уже базового 1920x1080. */
    static float scale(Context c) {
        return c.getResources().getDisplayMetrics().widthPixels / BASE_WIDTH;
    }

    /** Шкала типографики: шесть размеров вместо семнадцати. */
    static final float T_DISPLAY = 34f;
    static final float T_H1 = 30f;
    static final float T_H2 = 22f;
    static final float T_BODY = 16f;
    static final float T_LABEL = 13f;
    static final float T_MICRO = 11f;

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                v * scale(c), c.getResources().getDisplayMetrics()));
    }

    static TextView text(Context c, CharSequence s, float sp, int color) {
        return text(c, s, sp, color, REGULAR);
    }

    static TextView text(Context c, CharSequence s, float sp, int color, Typeface face) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * scale(c));
        t.setTextColor(color);
        t.setTypeface(face);
        t.setIncludeFontPadding(false);
        return t;
    }

    static GradientDrawable round(Context c, int fill, int stroke, int radiusDp) {
        return round(c, fill, stroke, radiusDp, 1f);
    }

    static GradientDrawable round(Context c, int fill, int stroke, int radiusDp, float strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokeDp > 0) g.setStroke(Math.max(1, dp(c, strokeDp)), stroke);
        return g;
    }

    /** Фон с состояниями: нажатие, фокус (для D-pad), обычное. */
    static StateListDrawable states(Context c, int fill, int pressed, int stroke,
                                    int radiusDp, int focusStroke) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed},
                round(c, pressed, stroke, radiusDp));
        if (focusStroke != 0) {
            s.addState(new int[]{android.R.attr.state_focused},
                    round(c, fill, focusStroke, radiusDp, 2f));
        }
        s.addState(new int[]{}, round(c, fill, stroke, radiusDp));
        return s;
    }

    static StateListDrawable buttonBg(Context c, boolean primary) {
        if (primary) {
            return states(c, ACCENT_BTN, ACCENT_BTN_PRESSED, 0, 12, ACCENT_FOCUS);
        }
        return states(c, SECONDARY, SECONDARY_PRESSED, 0, 12, ACCENT);
    }

    static StateListDrawable iconButtonBg(Context c) {
        return states(c, Color.TRANSPARENT, SEG_PRESSED, 0, 10, ACCENT);
    }

    static StateListDrawable segOn(Context c) {
        return states(c, ACCENT_BTN, ACCENT_BTN_PRESSED, 0, 9, 0);
    }

    static StateListDrawable modeOn(Context c) {
        return states(c, ACCENT_BTN, ACCENT_BTN_PRESSED, ACCENT_BTN, 10, 0);
    }

    static StateListDrawable modeOff(Context c) {
        return states(c, SEG_BG, SEG_PRESSED, STROKE, 10, ACCENT);
    }

    static StateListDrawable segOff(Context c) {
        return states(c, Color.TRANSPARENT, SEG_PRESSED, 0, 9, 0);
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static View gap(Context c, int hDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, hDp)));
        return v;
    }

    static View spacer(Context c) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, 0, 1f));
        return v;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = new CardLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(c, CARD, STROKE, 16));
        l.setPadding(dp(c, 20), dp(c, 14), dp(c, 20), dp(c, 14));
        l.setClipToOutline(true);
        return l;
    }

    /** Карточка: по умолчанию дети растягиваются по ширине, а не сжимаются в wrap. */
    private static final class CardLayout extends LinearLayout {
        CardLayout(Context c) {
            super(c);
        }

        @Override
        protected LayoutParams generateDefaultLayoutParams() {
            return new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        }
    }

    static TextView plainButton(Context c, String label, boolean primary) {
        TextView b = text(c, label, T_BODY, primary ? WHITE : TEXT, MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setBackground(buttonBg(c, primary));
        b.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        b.setMinHeight(dp(c, 44));
        b.setMinimumHeight(dp(c, 44));
        b.setClickable(true);
        b.setFocusable(true);
        b.setSingleLine(true);
        return b;
    }

    static LinearLayout iconTextButton(Context c, int icon, String label, boolean primary) {
        LinearLayout b = row(c);
        b.setGravity(Gravity.CENTER);
        b.setBackground(buttonBg(c, primary));
        b.setPadding(dp(c, 16), 0, dp(c, 18), 0);
        b.setMinimumHeight(dp(c, 44));
        b.setClickable(true);
        b.setFocusable(true);

        IconView iv = new IconView(c, icon, primary ? WHITE : TEXT);
        b.addView(iv, new LinearLayout.LayoutParams(dp(c, 17), dp(c, 17)));

        TextView t = text(c, label, T_BODY, primary ? WHITE : TEXT, MEDIUM);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(c, 9);
        b.addView(t, tlp);
        return b;
    }

    static LinearLayout iconOnlyButton(Context c, int icon, int sizeDp) {
        LinearLayout b = new LinearLayout(c);
        b.setGravity(Gravity.CENTER);
        b.setBackground(iconButtonBg(c));
        b.setClickable(true);
        b.setFocusable(true);
        IconView iv = new IconView(c, icon, TEXT);
        b.addView(iv, new LinearLayout.LayoutParams(dp(c, 19), dp(c, 19)));
        b.setMinimumWidth(dp(c, sizeDp));
        b.setMinimumHeight(dp(c, sizeDp));
        return b;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(STROKE_SOFT);
        return v;
    }
}
