package ru.q05cloud.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Q05 Cloud HMI V4: нативный экран по утверждённому HTML-прототипу.
 * Старая MainActivity сохранена как fallback; сервисы и настройки не переписаны.
 */
public class HmiV4Activity extends Activity {
    private static final int BG = Q05Theme.BG;
    private static final int SURFACE = Q05Theme.SURFACE;
    private static final int SURFACE2 = Q05Theme.SURFACE2;
    private static final int STROKE = Q05Theme.STROKE;
    private static final int TEXT = Q05Theme.TEXT;
    private static final int MUTED = Q05Theme.MUTED;
    private static final int ACTIVE = Q05Theme.ACTIVE_ICON;
    private static final int ACTIVE_BG = Q05Theme.ACTIVE_ICON_BG;
    private static final int BUTTON = Q05Theme.BUTTON;
    private static final int BUTTON_BORDER = Q05Theme.BUTTON_BORDER;
    private static final int WARN = Q05Theme.WARN;
    private static final int LIGHT_MODE = 0;
    private static final String PREF = "q05cam";

    private static final String[] MODES = {"Стандарт", "Комфорт", "Спорт", "Своё", "iEM"};
    private static final int[] MODE_VALUES = {1, 2, 3, 4, 6};
    private static final String[] LIGHTS = {"Выключены", "Автоматический режим", "Ближний свет", "Габаритные огни"};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private int page = 0; // 0 home, 1 journal, 2 bind
    private LinearLayout content;
    private TextView navHome, navJournal, navBind, clock, journalText;
    private LinearLayout journalList;
    private TextView journalEmpty;
    private IconView shieldIcon, cameraIcon;
    private boolean loading = true;
    private boolean preview;

    private boolean autoOn, driveOn, adbOn, guardOn, avasOn, cameraOn, voiceOn, voiceOutside;
    private boolean evPlug, evStart, evEnd, evCut, warnDoors, warnTrunk, warnTires, voicePackReady;
    private int driveMode, seatHeatD, seatVentD, seatMinD, seatHeatP, seatVentP, seatMinP;
    private int voiceCabin, voiceOutsideVol, lightMode;
    private boolean chargeScheduleOn;
    private int chargeScheduleStart, chargeScheduleEnd;
    private boolean lightFog;
    private String departure = "09:30";
    private SegmentedControl seatHeatDControl, seatHeatPControl, seatVentDControl, seatVentPControl;
    private Toggle seatAutoToggle;
    private final List<View> voiceDependentRows = new ArrayList<View>();
    private LightOption[] lightOptions;

    private final Runnable clockTick = new Runnable() {
        public void run() {
            if (clock != null) clock.setText(new java.text.SimpleDateFormat("HH:mm", Locale.ROOT).format(new java.util.Date()));
            ui.postDelayed(this, 20000);
        }
    };

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private TextView tv(String text, float sp, int color, boolean medium) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Q05Theme.typeface(medium ? 500 : 400));
        t.setIncludeFontPadding(false);
        return t;
    }

    private TextView tvWeight(String text, float sp, int color, int weight) {
        TextView v = tv(text, sp, color, weight >= 500);
        v.setTypeface(Q05Theme.typeface(weight));
        return v;
    }

    private GradientDrawable bg(int fill, int stroke, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private Drawable gradientBody() { return Q05Theme.outerCard(this); }

    private Drawable tileBg() { return Q05Theme.tile(this); }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private LinearLayout col() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        return c;
    }

    private View gap(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h)));
        return v;
    }

    private View hgap(int w) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(w), 1));
        return v;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences(PREF, MODE_PRIVATE);
        preview = Build.FINGERPRINT == null ? false
                : (Build.FINGERPRINT.contains("generic") || Build.FINGERPRINT.contains("emulator")
                || Build.HARDWARE.contains("goldfish") || Build.HARDWARE.contains("ranchu"));
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        if (preview) loadPreviewValues(); else loadValues();
        setContentView(buildRoot());
        render();
        getWindow().getDecorView().post(new Runnable() { public void run() {
            View decor = getWindow().getDecorView();
            WindowInsets wi = decor.getRootWindowInsets();
            String insets = wi == null ? "null" : ("content=" + wi.getSystemWindowInsetLeft() + ","
                    + wi.getSystemWindowInsetTop() + "," + wi.getSystemWindowInsetRight() + ","
                    + wi.getSystemWindowInsetBottom());
            Booker.appendLog("[ui] root=" + decor.getWidth() + "x" + decor.getHeight()
                    + " display=" + getResources().getDisplayMetrics().widthPixels + "x"
                    + getResources().getDisplayMetrics().heightPixels + " " + insets);
        }});
        ui.post(clockTick);
        if (!preview) {
            RemoteService.start(this);
            if (VoiceConf.eventsOn()) VoiceService.start(this);
            Watch.schedule(this);
        }
    }

    private void hideSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override protected void onDestroy() { ui.removeCallbacks(clockTick); super.onDestroy(); }

    private void loadPreviewValues() {
        autoOn = true; driveOn = true; driveMode = 3;
        seatHeatD = 2; seatMinD = 15; seatHeatP = 0; seatVentP = 0;
        voiceOn = true; voiceOutside = false; voiceCabin = 30; voiceOutsideVol = 30;
        chargeScheduleOn = false; chargeScheduleStart = 8 * 60; chargeScheduleEnd = 23 * 60;
        evPlug = evStart = evEnd = evCut = true;
        warnDoors = warnTrunk = warnTires = true;
        adbOn = true; guardOn = false; avasOn = true; cameraOn = true;
        lightMode = 1; lightFog = false;
        departure = "09:30";
    }

    private void loadValues() {
        try {
            autoOn = Booker.isAutoEnabled();
            departure = Booker.departureHHmm();
            driveOn = DriveMode.isEnabled();
            driveMode = DriveMode.mode();
            SeatComfort.Cfg sc = SeatComfort.load();
            seatHeatD = sc.driverHeat; seatVentD = sc.driverVent; seatMinD = sc.driverMin;
            seatHeatP = sc.passengerHeat; seatVentP = sc.passengerVent; seatMinP = sc.passengerMin;
            adbOn = McuAdb.isEnabled();
            guardOn = Sentinel.isEnabled();
            avasOn = AvasAuto.isEnabled();
            cameraOn = Cam.allowed(this);
            voiceOn = VoiceConf.eventsOn();
            voiceOutside = VoiceConf.outside();
            evPlug = VoiceConf.eventOn(ChargeWatch.EV_PLUG);
            evStart = VoiceConf.eventOn(ChargeWatch.EV_START);
            evEnd = VoiceConf.eventOn(ChargeWatch.EV_END);
            evCut = VoiceConf.eventOn(ChargeWatch.EV_CUT);
            warnDoors = VoiceConf.doorsOn();
            warnTrunk = VoiceConf.trunkOn();
            warnTires = VoiceConf.tiresOn();
            voicePackReady = !Booker.sh("test -d /data/local/tmp/tts && echo ready 2>/dev/null").trim().isEmpty();
            voiceCabin = VoiceConf.volume(false);
            voiceOutsideVol = VoiceConf.volume(true);
            chargeScheduleOn = VoiceConf.chargeScheduleOn();
            chargeScheduleStart = VoiceConf.chargeScheduleStart();
            chargeScheduleEnd = VoiceConf.chargeScheduleEnd();
            lightMode = LightMode.preferenceIndex(this);
            lightFog = LightMode.fog(this);
        } catch (Throwable t) {
            Booker.appendLog("[ui-v4] load: " + t);
        }
    }

    private View buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setId(Q05Ids.ROOT);
        root.setBackground(Q05Theme.background(this));
        LinearLayout screen = col();
        screen.setPadding(dp(32), dp(32), dp(32), dp(24));
        screen.addView(header(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88)));
        screen.addView(gap(20));
        content = new LinearLayout(this);
        content.setId(Q05Ids.CONTENT);
        content.setOrientation(LinearLayout.VERTICAL);
        screen.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(screen, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }

    private View header() {
        LinearLayout h = row();
        h.setId(Q05Ids.HEADER);
        LinearLayout brand = row();
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        try { logo.setImageResource(getResources().getIdentifier("q05_header_logo", "drawable", getPackageName())); } catch (Throwable ignored) { }
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int logoH = dp(42);
        try {
            android.graphics.drawable.Drawable d = logo.getDrawable();
            if (d != null && d.getIntrinsicWidth() > 0) {
                logoH = Math.max(1, Math.round(dp(76) * (float) d.getIntrinsicHeight() / d.getIntrinsicWidth()));
            }
            if (d instanceof android.graphics.drawable.BitmapDrawable) {
                ((android.graphics.drawable.BitmapDrawable) d).setFilterBitmap(true);
            }
        } catch (Throwable ignored) { }
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(76), logoH);
        logoLp.rightMargin = dp(14);
        brand.addView(logo, logoLp);
        LinearLayout names = row();
        names.setGravity(Gravity.CENTER_VERTICAL);
        names.setPadding(0, 0, 0, 0);
        TextView q05 = tvWeight("Q05 ", 38, TEXT, 600);
        q05.setLetterSpacing(-0.03f);
        TextView cloud = tvWeight("Cloud", 38, MUTED, 400);
        cloud.setLetterSpacing(-0.03f);
        names.addView(q05);
        names.addView(cloud);
        brand.addView(names);
        h.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout nav = row();
        nav.setId(Q05Ids.NAV);
        nav.setGravity(Gravity.CENTER);
        nav.setBackground(bg(0xE0141519, STROKE, 48));
        nav.setPadding(dp(8), 0, dp(8), 0);
        navHome = navButton("Главная"); navHome.setId(Q05Ids.NAV_HOME);
        navJournal = navButton("Журнал"); navJournal.setId(Q05Ids.NAV_JOURNAL);
        navBind = navButton("Привязка"); navBind.setId(Q05Ids.NAV_BIND);
        LinearLayout.LayoutParams n1 = new LinearLayout.LayoutParams(dp(200), dp(72));
        LinearLayout.LayoutParams n2 = new LinearLayout.LayoutParams(dp(200), dp(72)); n2.leftMargin = dp(4);
        LinearLayout.LayoutParams n3 = new LinearLayout.LayoutParams(dp(200), dp(72)); n3.leftMargin = dp(4);
        nav.addView(navHome, n1);
        nav.addView(navJournal, n2);
        nav.addView(navBind, n3);
        h.addView(nav, new LinearLayout.LayoutParams(dp(624), dp(88)));

        LinearLayout status = row();
        status.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        shieldIcon = new IconView(this, Icons.SHIELD, MUTED);
        cameraIcon = new IconView(this, Icons.CAMERA, MUTED);
        clock = tv("--:--", 24, MUTED, false);
        status.addView(shieldIcon, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout.LayoutParams cmlp = new LinearLayout.LayoutParams(dp(34), dp(34)); cmlp.leftMargin = dp(22);
        status.addView(cameraIcon, cmlp);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(70), dp(40)); clp.leftMargin = dp(22);
        status.addView(clock, clp);
        h.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        return h;
    }

    private TextView navButton(String s) {
        TextView v = tv(s, 24, MUTED, true);
        v.setGravity(Gravity.CENTER);
        v.setBackground(bg(Color.TRANSPARENT, Color.TRANSPARENT, 40));
        v.setClickable(true);
        v.setFocusable(true);
        pressFeedback(v);
        v.setOnClickListener(new View.OnClickListener() {
            public void onClick(View x) {
                if (x == navHome) page = 0; else if (x == navJournal) page = 1; else page = 2;
                render();
            }
        });
        return v;
    }

    private void render() {
        if (content == null) return;
        content.removeAllViews();
        tintNav(navHome, page == 0); tintNav(navJournal, page == 1); tintNav(navBind, page == 2);
        if (cameraIcon != null) cameraIcon.setColor(cameraOn ? ACTIVE : MUTED);
        if (shieldIcon != null) shieldIcon.setColor(MUTED);
        if (page == 0) buildHome(); else if (page == 1) buildJournal(); else buildBind();
    }

    private void tintNav(TextView v, boolean on) {
        if (v == null) return;
        v.setTextColor(on ? 0xFF6A94FF : MUTED);
        v.setBackground(bg(on ? 0x222F6BFF : Color.TRANSPARENT, Color.TRANSPARENT, 40));
    }

    private void buildHome() {
        LinearLayout body = col();
        body.setPadding(dp(24), dp(24), dp(24), dp(24));
        body.setBackground(gradientBody());
        body.setElevation(dp(22));
        body.setTranslationZ(dp(22));
        LinearLayout tiles = new LinearLayout(this);
        tiles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r1 = row(), r2 = row(), r3 = row();
        addTile(r1, "Подогрев АКБ", Icons.BATTERY_HEAT, autoOn, "Выезд в " + departure, autoOn ? "Автобронирование включено" : "Автобронирование выключено", new View.OnClickListener() { public void onClick(View v) { showBattery(); } });
        addTile(r1, "Режим движения", Icons.STEERING, driveOn, driveOn ? MODES[Math.max(0, Math.min(MODES.length - 1, modeIndex(driveMode)))] : "Автовыбор выключен", driveOn ? "При включении зажигания" : "", new View.OnClickListener() { public void onClick(View v) { showDrive(); } });
        addTile(r2, "Автозапуск сидений", Icons.SEAT, seatHeatD > 0 || seatVentD > 0 || seatHeatP > 0 || seatVentP > 0, "Водитель: " + seatText(seatHeatD, seatVentD, seatMinD), "Пассажир: " + seatText(seatHeatP, seatVentP, seatMinP), new View.OnClickListener() { public void onClick(View v) { showSeats(); } });
        addTile(r2, "Озвучка событий", Icons.SPEAKER, voiceOn, voiceOn ? "Зарядка: " + (voiceOutside ? "на улицу" : "в салон") : "Озвучка выключена", "Предупреждения: " + ((warnDoors?1:0)+(warnTrunk?1:0)+(warnTires?1:0)) + " из 3", new View.OnClickListener() { public void onClick(View v) { showVoice(); } });
        addTile(r3, "Режим фар при запуске", Icons.SUN, lightMode > 0, lightMode < 0 ? "Не задано" : LIGHTS[Math.max(0, Math.min(3, lightMode))], "Текущее состояние: " + lightActual().replace(" (preview)", ""), new View.OnClickListener() { public void onClick(View v) { showLights(); } });
        addTile(r3, "Прочее", Icons.DOTS, adbOn || guardOn || avasOn || cameraOn, "ADB: " + onOff(adbOn) + " · Автоохрана: " + onOff(guardOn), "Отключение AVAS: " + onOff(avasOn) + " · Камеры: " + onOff(cameraOn), new View.OnClickListener() { public void onClick(View v) { showOther(); } });
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        tiles.addView(r1, rowLp);
        tiles.addView(gap(16));
        tiles.addView(r2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        tiles.addView(gap(16));
        tiles.addView(r3, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        body.addView(tiles, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        content.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private int modeIndex(int value) {
        for (int i = 0; i < MODE_VALUES.length; i++) if (MODE_VALUES[i] == value) return i;
        return 0;
    }

    private String seatText(int heat, int vent, int min) {
        if (heat > 0) return "подогрев " + heat + (min > 0 ? " · " + min + " мин" : "");
        if (vent > 0) return "вентиляция " + vent + (min > 0 ? " · " + min + " мин" : "");
        return "выкл.";
    }

    private String onOff(boolean b) { return b ? "вкл." : "выкл."; }

    private void addTile(LinearLayout row, String title, int icon, boolean active, String value, String sub, View.OnClickListener click) {
        LinearLayout tile = row();
        tile.setOrientation(LinearLayout.HORIZONTAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setPadding(dp(28), dp(20), dp(28), dp(20));
        tile.setBackground(tileBg());
        tile.setClickable(true); tile.setFocusable(true);
        tile.setContentDescription(title + ": " + value);
        if ("Подогрев АКБ".equals(title)) tile.setId(Q05Ids.TILE_BATTERY);
        else if ("Режим движения".equals(title)) tile.setId(Q05Ids.TILE_DRIVE);
        else if ("Автозапуск сидений".equals(title)) tile.setId(Q05Ids.TILE_SEATS);
        else if ("Озвучка событий".equals(title)) tile.setId(Q05Ids.TILE_VOICE);
        else if ("Режим фар при запуске".equals(title)) tile.setId(Q05Ids.TILE_LIGHTS);
        else if ("Прочее".equals(title)) tile.setId(Q05Ids.TILE_OTHER);
        tile.setOnClickListener(click);
        pressFeedback(tile);
        FrameLayout orb = new FrameLayout(this);
        orb.setBackground(bg(active ? ACTIVE_BG : 0x12FFFFFF, active ? 0x448BBB9A : Color.TRANSPARENT, 48));
        IconView iv = new IconView(this, icon, active ? ACTIVE : Q05Theme.ICON_INACTIVE);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER);
        orb.addView(iv, ilp);
        tile.addView(orb, new LinearLayout.LayoutParams(dp(96), dp(96)));
        LinearLayout texts = col();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(24);
        TextView titleView = tv(title, 32, TEXT, true);
        titleView.setLineSpacing(0, 1.18f);
        titleView.setPadding(0, 0, 0, dp(12));
        texts.addView(titleView);
        TextView val = tv(value, 24, 0xFFB9BAC2, false);
        val.setPadding(0, 0, 0, dp(4));
        texts.addView(val);
        if (sub != null && !sub.isEmpty()) {
            TextView s = tv(sub, 22, MUTED, false);
            s.setPadding(0, dp(2), 0, 0);
            texts.addView(s);
        }
        tile.addView(texts, tlp);
        row.addView(tile, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        if (row.getChildCount() == 1) {
            View g = new View(this); row.addView(g, new LinearLayout.LayoutParams(dp(16), 1));
        }
    }

    private String lightActual() {
        return preview ? "нет данных" : LightMode.actual(this);
    }

    private void buildJournal() {
        LinearLayout body = col();
        body.setPadding(dp(24), dp(24), dp(24), dp(24));
        body.setBackground(bg(Q05Theme.TILE_SURFACE, STROKE, 28));
        body.setElevation(dp(22));
        body.setTranslationZ(dp(22));
        LinearLayout head = row();
        head.setMinimumHeight(dp(80));
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(tv("Журнал событий", 34, TEXT, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView refresh = button("Обновить");
        refresh.setId(Q05Ids.JOURNAL_REFRESH);
        refresh.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { loadJournal(); } });
        head.addView(refresh, new LinearLayout.LayoutParams(dp(170), dp(80)));
        body.addView(head);
        body.addView(gap(8));
        FrameLayout journalArea = new FrameLayout(this);
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        journalList = col();
        journalList.setPadding(0, dp(4), 0, dp(4));
        sc.addView(journalList);
        journalArea.addView(sc, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        journalEmpty = tv("Пока нет событий", 24, MUTED, false);
        journalEmpty.setGravity(Gravity.CENTER);
        journalEmpty.setVisibility(View.GONE);
        journalArea.addView(journalEmpty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        body.addView(journalArea, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        content.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        loadJournal();
    }

    private void loadJournal() {
        if (preview) {
            renderJournal("2026-12-02 19:49:00 Бронь подогрева АКБ — команда отправлена\n"
                    + "2026-12-02 19:47:00 Режим движения — предпочтение сохранено, Своё\n"
                    + "2026-12-02 19:44:00 Зарядка началась — событие зарядки");
            return;
        }
        new Thread(new Runnable() { public void run() {
            final String raw = Booker.reverseLines(Booker.tailJournal(1200));
            final String human = raw == null || raw.isEmpty() ? "" : Journal.humanLog(raw);
            ui.post(new Runnable() { public void run() { renderJournal(human); } });
        }}).start();
    }

    private void renderJournal(String human) {
        if (journalList == null || journalEmpty == null) return;
        journalList.removeAllViews();
        java.util.regex.Pattern linePat = java.util.regex.Pattern.compile(
                "^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})\\s+(.*)$");
        boolean any = false;
        if (human != null) {
            for (String line : human.split("\\n")) {
                if (line.trim().isEmpty()) continue;
                String when = "";
                String msg = line.trim();
                java.util.regex.Matcher m = linePat.matcher(msg);
                if (m.matches()) { when = m.group(1); msg = m.group(2); }
                String title = msg;
                String note = "";
                int sep = msg.indexOf(" — ");
                if (sep > 0) { title = msg.substring(0, sep).trim(); note = msg.substring(sep + 3).trim(); }
                LinearLayout card = panel();
                card.setPadding(dp(20), dp(20), dp(20), dp(20));
                LinearLayout row = row();
                LinearLayout left = col();
                left.addView(tv(title, 26, TEXT, false));
                if (!note.isEmpty()) { left.addView(gap(6)); left.addView(tv(note, 22, MUTED, false)); }
                row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                String date = when.length() >= 16 ? when.substring(8, 10) + "." + when.substring(5, 7) : "";
                String time = when.length() >= 16 ? when.substring(11, 16) : "";
                LinearLayout right = col();
                right.setGravity(Gravity.END);
                right.addView(tv(date, 22, MUTED, false));
                if (!time.isEmpty()) right.addView(tv(time, 22, MUTED, false));
                row.addView(right);
                card.addView(row);
                journalList.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                journalList.addView(gap(12));
                any = true;
            }
        }
        journalEmpty.setVisibility(any ? View.GONE : View.VISIBLE);
        journalList.setVisibility(any ? View.VISIBLE : View.GONE);
    }

    private void buildBind() {
        LinearLayout body = col();
        body.setPadding(dp(24), dp(20), dp(28), dp(20));
        body.setBackground(bg(Q05Theme.TILE_SURFACE, STROKE, 28));
        body.setElevation(dp(22));
        body.setTranslationZ(dp(22));
        LinearLayout head = row();
        head.setMinimumHeight(dp(80));
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(tv("Привязка автомобиля", 34, TEXT, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        
        body.addView(head);
        body.addView(gap(16));
        LinearLayout cols = row();
        LinearLayout left = panel();
        left.setId(Q05Ids.BIND_LEFT);
        left.addView(tv("Привязать телефон", 28, TEXT, true));
        left.addView(tv("Привязка телефона станет доступна после подключения сервиса.", 24, MUTED, false));
        left.addView(gap(12));
        left.addView(tv("Активация автомобиля", 24, WARN, false));
        left.addView(tv("Ожидает подключения сервиса", 22, MUTED, false));
        cols.setGravity(Gravity.TOP);
        cols.addView(left, new LinearLayout.LayoutParams(0, dp(240), 1f));
        View g = new View(this); cols.addView(g, new LinearLayout.LayoutParams(dp(20), 1));
        LinearLayout right = panel();
        right.setId(Q05Ids.BIND_RIGHT);
        right.addView(tv("Привязанные устройства", 28, TEXT, true));
        right.addView(tv("Нет данных", 22, MUTED, false));
        right.addView(gap(10));
        
        cols.addView(right, new LinearLayout.LayoutParams(0, dp(240), 1f));
        body.addView(cols, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }


    private void pressFeedback(final View target) {
        target.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) v.setAlpha(0.72f);
                else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) v.setAlpha(1f);
                return false;
            }
        });
    }

    private TextView button(String s) {
        TextView v = tv(s, 24, TEXT, false);
        v.setGravity(Gravity.CENTER);
        v.setBackground(Q05Theme.button(this, false));
        v.setMinHeight(dp(80));
        v.setClickable(true); v.setFocusable(true);
        pressFeedback(v);
        return v;
    }

    private void showModal(String title, View body, int widthDp) {
        showModal(title, body, widthDp, 700);
    }

    private void showModal(String title, View body, int widthDp, int heightDp) {
        int innerW = Math.max(1, dp(widthDp) - dp(48));
        body.measure(View.MeasureSpec.makeMeasureSpec(innerW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int contentH = body.getMeasuredHeight();
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xAB000000);
        root.setPadding(dp(28), dp(4), dp(28), dp(4));
        LinearLayout card = col();
        card.setId(Q05Ids.MODAL);
        card.setBackground(Q05Theme.modal(this));
        card.setPadding(dp(24), dp(24), dp(24), dp(24));
        LinearLayout head = row();
        TextView modalTitle = tv(title, 34, TEXT, true);
        modalTitle.setId(Q05Ids.MODAL_TITLE);
        head.addView(modalTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        FrameLayout close = new FrameLayout(this);
        close.setId(Q05Ids.MODAL_CLOSE);
        close.setContentDescription("Закрыть");
        close.setBackground(bg(BUTTON, BUTTON_BORDER, 16));
        close.setClickable(true);
        close.setFocusable(true);
        IconView closeIcon = new IconView(this, Icons.CLOSE, TEXT);
        close.addView(closeIcon, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        close.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { d.dismiss(); } });
        head.addView(close, new LinearLayout.LayoutParams(dp(80), dp(80)));
        card.addView(head);
        card.addView(gap(20));
        ScrollView sc = new ScrollView(this);
        sc.setId(Q05Ids.MODAL_BODY);
        sc.setVerticalScrollBarEnabled(false);
        sc.setHorizontalScrollBarEnabled(false);
        sc.addView(body);
        card.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        int rootH = getWindow().getDecorView().getHeight();
        if (rootH <= 0) rootH = getResources().getDisplayMetrics().heightPixels;
        int maxH = Math.max(dp(280), rootH - dp(8));
        int cardH = Math.min(dp(792), Math.min(maxH, dp(24 + 80 + 20 + 24) + contentH));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(widthDp), cardH, Gravity.CENTER);
        root.addView(card, clp);
        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0f);
        }
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface dialog) {
                // Синхронизируем плитки главного экрана один раз после закрытия,
                // не пересоздавая открытое модальное окно на каждом нажатии.
                ui.postDelayed(new Runnable() { public void run() { render(); } }, 150L);
            }
        });
        d.show();
        if (w != null) {
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0f);
        }
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            w.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private LinearLayout panel() {
        LinearLayout p = col();
        p.setPadding(dp(20), dp(20), dp(20), dp(20));
        p.setBackground(Q05Theme.innerCard(this));
        return p;
    }

    private LinearLayout switchRow(final String label, String note, boolean on, final Runnable toggle) {
        LinearLayout r = row();
        LinearLayout t = col();
        t.addView(tv(label, 26, TEXT, false));
        if (note != null && !note.isEmpty()) { t.addView(gap(6)); t.addView(tv(note, 22, MUTED, false)); }
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Toggle sw = new Toggle(this);
        sw.setContentDescription(label + (on ? ": включено" : ": выключено"));
        sw.setChecked(on);
        sw.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                toggle.run();
                sw.setContentDescription(label + (sw.isChecked() ? ": включено" : ": выключено"));
            }
        });
        LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(dp(112), dp(80)); swlp.leftMargin = dp(12);
        r.addView(sw, swlp);
        r.setMinimumHeight(dp(80));
        r.setTag(sw);
        return r;
    }

    private void setSwitchRowEnabled(View row, boolean enabled) {
        if (row == null) return;
        row.setAlpha(enabled ? 1f : 0.45f);
        Object tag = row.getTag();
        if (tag instanceof Toggle) ((Toggle) tag).setEnabled(enabled);
    }

    private final class SegmentedControl extends LinearLayout {
        private final TextView[] buttons;
        private final SegmentListener listener;
        private int selected;

        SegmentedControl(String[] labels, int selected, SegmentListener listener) {
            super(HmiV4Activity.this);
            this.listener = listener;
            setOrientation(HORIZONTAL);
            this.selected = selected;
            buttons = new TextView[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                TextView b = button(labels[i]);
                b.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        setSelected(idx);
                        if (SegmentedControl.this.listener != null) SegmentedControl.this.listener.onSelect(idx);
                    }
                });
                buttons[i] = b;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(80), 1f);
                if (i > 0) lp.leftMargin = dp(8);
                addView(b, lp);
            }
            updateVisuals();
        }

        void setSelected(int index) {
            selected = index;
            updateVisuals();
        }

        int getSelected() { return selected; }

        private void updateVisuals() {
            for (int i = 0; i < buttons.length; i++) {
                boolean on = i == selected;
                buttons[i].setTextColor(on ? Q05Theme.SEG_TEXT : TEXT);
                buttons[i].setBackground(Q05Theme.segment(HmiV4Activity.this, on));
            }
        }
    }

    private SegmentedControl segments(String[] labels, int selected, final SegmentListener listener) {
        return new SegmentedControl(labels, selected, listener);
    }

    private interface SegmentListener { void onSelect(int index); }

    private FrameLayout stepperButton(boolean plus, final Runnable action) {
        FrameLayout touch = new FrameLayout(this);
        touch.setContentDescription(plus ? "Увеличить" : "Уменьшить");
        touch.setClickable(true);
        touch.setFocusable(true);
        touch.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { action.run(); } });
        pressFeedback(touch);
        TextView visible = tv(plus ? "+" : "−", 28, Q05Theme.ICON_INACTIVE, false);
        visible.setGravity(Gravity.CENTER);
        visible.setBackground(Q05Theme.stepButton(this));
        visible.setClickable(false);
        visible.setFocusable(false);
        touch.addView(visible, new FrameLayout.LayoutParams(dp(68), dp(68), Gravity.CENTER));
        return touch;
    }

    private interface IntValue { int get(); void set(int value); }

    private LinearLayout stepper(final IntValue value, final int step, final int min, final int max,
                                 final String suffix, final Runnable after) {
        LinearLayout g = row();
        g.setMinimumWidth(dp(324));
        g.setGravity(Gravity.CENTER);
        final TextView val = tv(value.get() + suffix, 32, TEXT, false);
        val.setGravity(Gravity.CENTER);
        g.addView(stepperButton(false, new Runnable() {
            public void run() {
                value.set(Math.max(min, value.get() - step));
                val.setText(value.get() + suffix);
                if (after != null) after.run();
            }
        }), new LinearLayout.LayoutParams(dp(88), dp(88)));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(dp(124), dp(88)); vlp.leftMargin = dp(12); vlp.rightMargin = dp(12);
        g.addView(val, vlp);
        g.addView(stepperButton(true, new Runnable() {
            public void run() {
                value.set(Math.min(max, value.get() + step));
                val.setText(value.get() + suffix);
                if (after != null) after.run();
            }
        }), new LinearLayout.LayoutParams(dp(88), dp(88)));
        return g;
    }

    private void runPulsePreheatAction(TextView start, TextView stop, TextView status, boolean enabled) {
        start.setEnabled(false);
        stop.setEnabled(false);
        status.setText("Ожидаем подтверждение ГУ…");
        new Thread(new Runnable() {
            @Override public void run() {
                final String result = PulsePreheat.request(HmiV4Activity.this, enabled);
                showPulsePreheatResult(start, stop, status, result);
            }
        }, "pulse-preheat-action").start();
    }

    private void showPulsePreheatResult(TextView start, TextView stop, TextView status, String result) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                status.setText(result);
                start.setEnabled(true);
                stop.setEnabled(true);
            }
        });
    }

    private void showBattery() {
        LinearLayout body = col();
        if (PulsePreheat.supported()) {
            LinearLayout pulse = panel();
            pulse.addView(tv("Импульсный подогрев", 28, TEXT, true));
            LinearLayout actions = row();
            TextView start = button("Запустить сейчас");
            TextView stop = button("Остановить");
            TextView status = tv("Проверяю состояние…", 22, MUTED, false);
            actions.addView(start, new LinearLayout.LayoutParams(0, -2, 1f));
            actions.addView(stop, new LinearLayout.LayoutParams(0, -2, 1f));
            pulse.addView(actions);
            pulse.addView(status);
            body.addView(pulse);
            body.addView(gap(16));
            start.setEnabled(false);
            stop.setEnabled(false);
            start.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { runPulsePreheatAction(start, stop, status, true); }
            });
            stop.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { runPulsePreheatAction(start, stop, status, false); }
            });
            new Thread(new Runnable() {
                @Override public void run() {
                    Boolean active = PulsePreheat.active(HmiV4Activity.this);
                    showPulsePreheatResult(start, stop, status, PulsePreheat.describe(active));
                }
            }, "pulse-preheat-read").start();
        }

        LinearLayout auto = panel();
        auto.addView(switchRow("Автоматическое бронирование",
                "При включении зажигания бронируется подогрев АКБ к заданному времени выезда",
                autoOn, new Runnable() { public void run() { autoOn = !autoOn; Booker.setAutoEnabled(autoOn); } }));
        body.addView(auto);
        body.addView(gap(16));

        String[] hm = departure.split(":");
        final int[] h = {Integer.parseInt(hm[0])};
        final int[] m = {Integer.parseInt(hm[1])};

        LinearLayout timeCard = panel();
        timeCard.setMinimumHeight(dp(300));
        timeCard.addView(tv("Время выезда", 28, TEXT, true));
        timeCard.addView(gap(12));
        LinearLayout time = row();
        time.setMinimumWidth(dp(264));
        time.setGravity(Gravity.CENTER);
        time.addView(timeColumn(h[0], 1, h, m), new LinearLayout.LayoutParams(dp(108), dp(248)));
        time.addView(hgap(12));
        TextView colon = tv(":", 56, TEXT, false);
        colon.setGravity(Gravity.CENTER);
        time.addView(colon, new LinearLayout.LayoutParams(dp(24), dp(240)));
        time.addView(hgap(12));
        time.addView(timeColumn(m[0], 5, h, m), new LinearLayout.LayoutParams(dp(108), dp(248)));
        timeCard.addView(time);

        LinearLayout bookCard = panel();
        bookCard.setMinimumHeight(dp(300));
        bookCard.addView(tv("Текущая бронь", 28, TEXT, true));
        bookCard.addView(gap(12));
        long booked = Booker.bookedCached();
        bookCard.addView(tv(booked > 0 ? Booker.fmtTime(booked) : "Нет данных", 26, booked > 0 ? TEXT : MUTED, false));
        bookCard.addView(gap(12));
        bookCard.addView(tv("Для установки брони до выезда должно оставаться не менее 60 минут.", 22, MUTED, false));
        bookCard.addView(gap(12));
        bookCard.addView(tv("Отключение автобронирования не отменяет установленную бронь.", 22, MUTED, false));

        LinearLayout cards = row();
        cards.setGravity(Gravity.TOP);
        cards.addView(timeCard, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        View cg = new View(this); cards.addView(cg, new LinearLayout.LayoutParams(dp(16), 1));
        cards.addView(bookCard, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        body.addView(cards, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(340)));
        body.addView(gap(20));

        TextView save = button("Сохранить время");
        save.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            departure = String.format(Locale.ROOT, "%02d:%02d", h[0], m[0]);
            Booker.saveDepartureHHmm(departure);
           
            Toast.makeText(HmiV4Activity.this, "Время сохранено, бронирую…", Toast.LENGTH_SHORT).show();
            new Thread(new Runnable() { public void run() {
                final String r = Booker.bookDirect();
                ui.post(new Runnable() { public void run() { Toast.makeText(HmiV4Activity.this, r, Toast.LENGTH_LONG).show(); } });
            }}).start();
        } });
        body.addView(save, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(80)));
        body.addView(gap(2));
        showModal("Подогрев АКБ", body, 1240, 0);
    }

    private LinearLayout timeColumn(final int initial, final int step, final int[] h, final int[] m) {
        LinearLayout c = col();
        c.setGravity(Gravity.CENTER);
        final TextView val = tv(String.format(Locale.ROOT, "%02d", initial), 56, TEXT, false);
        val.setGravity(Gravity.CENTER);
        FrameLayout plus = stepperButton(true, new Runnable() { public void run() {
            if (step == 1) h[0] = (h[0] + 1) % 24; else m[0] = (m[0] + 5) % 60;
            val.setText(String.format(Locale.ROOT, "%02d", step == 1 ? h[0] : m[0]));
        } });
        FrameLayout minus = stepperButton(false, new Runnable() { public void run() {
            if (step == 1) h[0] = (h[0] + 23) % 24; else m[0] = (m[0] + 55) % 60;
            val.setText(String.format(Locale.ROOT, "%02d", step == 1 ? h[0] : m[0]));
        } });
        c.addView(plus, new LinearLayout.LayoutParams(dp(88), dp(88)));
        c.addView(gap(8));
        c.addView(val, new LinearLayout.LayoutParams(dp(108), dp(56)));
        c.addView(gap(8));
        c.addView(minus, new LinearLayout.LayoutParams(dp(88), dp(88)));
        return c;
    }

    private String minText(int min) {
        return min <= 0 ? "Выкл." : min + " мин";
    }

    private void adjustDeparture(int deltaMin) {
        String[] hm = departure.split(":");
        int h = Integer.parseInt(hm[0]);
        int m = Integer.parseInt(hm[1]);
        int total = ((h * 60 + m + deltaMin) % 1440 + 1440) % 1440;
        departure = String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60);
    }

    private void showDrive() {
        LinearLayout body = col();
        LinearLayout p = panel();
        p.addView(switchRow("Устанавливать автоматически", "", driveOn, new Runnable() { public void run() { driveOn = !driveOn; DriveMode.saveAsync(driveOn, MODE_VALUES[Math.max(0, modeIndex(driveMode))]); } }));
        p.addView(gap(20));
        p.addView(tv("Предпочитаемый режим при включении зажигания", 22, MUTED, false));
        p.addView(gap(12));
        p.addView(segments(MODES, Math.max(0, modeIndex(driveMode)), new SegmentListener() { public void onSelect(int i) { driveMode = MODE_VALUES[i]; DriveMode.saveAsync(driveOn, driveMode); } }));
        body.addView(p);
        showModal("Режим движения", body, 1120, 430);
    }

    private void showSeats() {
        seatHeatDControl = seatHeatPControl = seatVentDControl = seatVentPControl = null;
        seatAutoToggle = null;
        LinearLayout body = col();
        LinearLayout autoRow = switchRow("Включать автоматически", "При включении зажигания", seatHeatD > 0 || seatVentD > 0, new Runnable() { public void run() { seatHeatD = seatHeatD > 0 ? 0 : 2; saveSeats(); } });
        seatAutoToggle = (Toggle) autoRow.getTag();
        body.addView(autoRow);
        LinearLayout cols = row();
        cols.addView(seatPanel("Водитель", true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View g = new View(this); cols.addView(g, new LinearLayout.LayoutParams(dp(16), 1));
        cols.addView(seatPanel("Пассажир", false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(gap(10)); body.addView(cols);
        body.addView(gap(16));
        body.addView(tv("Без автоотключения приложение не ограничивает время работы.", 22, MUTED, false));
        showModal("Автозапуск сидений", body, 1560, 610);
    }

    private LinearLayout seatPanel(String name, final boolean driver) {
        LinearLayout p = panel();
        p.addView(tv(name, 28, TEXT, true));
        p.addView(gap(16));
        p.addView(tv("Подогрев", 22, MUTED, false));
        p.addView(gap(12));
        SegmentedControl heat = segments(new String[]{"Выкл.", "1", "2", "3"}, driver ? seatHeatD : seatHeatP, new SegmentListener() { public void onSelect(int i) { if (driver) seatHeatD = i; else seatHeatP = i; saveSeats(); } });
        if (driver) seatHeatDControl = heat; else seatHeatPControl = heat;
        p.addView(heat);
        p.addView(gap(20));
        p.addView(tv("Вентиляция", 22, MUTED, false));
        p.addView(gap(12));
        SegmentedControl vent = segments(new String[]{"Выкл.", "1", "2", "3"}, driver ? seatVentD : seatVentP, new SegmentListener() { public void onSelect(int i) { if (driver) seatVentD = i; else seatVentP = i; saveSeats(); } });
        if (driver) seatVentDControl = vent; else seatVentPControl = vent;
        p.addView(vent);
        p.addView(gap(20));
        LinearLayout autoRow = row();
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        autoRow.addView(tv("Автоотключение", 22, MUTED, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        autoRow.addView(seatMinStepper(driver), new LinearLayout.LayoutParams(dp(324), dp(80)));
        p.addView(autoRow);
        return p;
    }

    private LinearLayout seatMinStepper(final boolean driver) {
        int initial = driver ? seatMinD : seatMinP;
        final TextView val = tv(minText(initial), 32, TEXT, false);
        val.setGravity(Gravity.CENTER);
        LinearLayout g = row();
        g.setMinimumWidth(dp(324));
        g.setGravity(Gravity.CENTER);
        g.addView(stepperButton(false, new Runnable() { public void run() {
            if (driver) seatMinD = Math.max(0, seatMinD - 1); else seatMinP = Math.max(0, seatMinP - 1);
            val.setText(minText(driver ? seatMinD : seatMinP)); saveSeats();
        } }), new LinearLayout.LayoutParams(dp(88), dp(88)));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(dp(124), dp(88)); vlp.leftMargin = dp(12); vlp.rightMargin = dp(12);
        g.addView(val, vlp);
        g.addView(stepperButton(true, new Runnable() { public void run() {
            if (driver) seatMinD = Math.min(60, seatMinD + 1); else seatMinP = Math.min(60, seatMinP + 1);
            val.setText(minText(driver ? seatMinD : seatMinP)); saveSeats();
        } }), new LinearLayout.LayoutParams(dp(88), dp(88)));
        return g;
    }

    private void saveSeats() {
        SeatComfort.Cfg c = new SeatComfort.Cfg();
        c.enabled = seatHeatD > 0 || seatVentD > 0 || seatHeatP > 0 || seatVentP > 0;
        c.driverHeat = seatHeatD; c.driverVent = seatVentD; c.driverMin = seatMinD;
        c.passengerHeat = seatHeatP; c.passengerVent = seatVentP; c.passengerMin = seatMinP;
        SeatComfort.saveAsync(c);
        syncSeatControls();
    }

    private void syncSeatControls() {
        if (seatHeatDControl != null) seatHeatDControl.setSelected(seatHeatD);
        if (seatHeatPControl != null) seatHeatPControl.setSelected(seatHeatP);
        if (seatVentDControl != null) seatVentDControl.setSelected(seatVentD);
        if (seatVentPControl != null) seatVentPControl.setSelected(seatVentP);
        if (seatAutoToggle != null) seatAutoToggle.setChecked(seatHeatD > 0 || seatVentD > 0
                || seatHeatP > 0 || seatVentP > 0);
    }

    private LinearLayout iconButton(int icon, String label, View.OnClickListener listener) {
        LinearLayout b = row();
        b.setGravity(Gravity.CENTER);
        b.setBackground(bg(BUTTON, BUTTON_BORDER, 16));
        b.setClickable(true);
        b.setFocusable(true);
        b.setMinimumHeight(dp(80));
        b.setOnClickListener(listener);
        pressFeedback(b);
        b.addView(new IconView(this, icon, TEXT), new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView text = tv(label, 22, TEXT, false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(14);
        b.addView(text, tlp);
        return b;
    }

    private String clockText(int minutes) {
        int v = ((minutes % 1440) + 1440) % 1440;
        return String.format(Locale.ROOT, "%02d:%02d", v / 60, v % 60);
    }

    private LinearLayout clockStepper(final IntValue value, final Runnable after) {
        LinearLayout g = row();
        g.setMinimumWidth(dp(324));
        g.setGravity(Gravity.CENTER);
        final TextView val = tv(clockText(value.get()), 32, TEXT, false);
        val.setGravity(Gravity.CENTER);
        g.addView(stepperButton(false, new Runnable() {
            public void run() {
                value.set((value.get() + 1435) % 1440);
                val.setText(clockText(value.get()));
                if (after != null) after.run();
            }
        }), new LinearLayout.LayoutParams(dp(88), dp(88)));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(dp(124), dp(88));
        vlp.leftMargin = dp(12); vlp.rightMargin = dp(12);
        g.addView(val, vlp);
        g.addView(stepperButton(true, new Runnable() {
            public void run() {
                value.set((value.get() + 5) % 1440);
                val.setText(clockText(value.get()));
                if (after != null) after.run();
            }
        }), new LinearLayout.LayoutParams(dp(88), dp(88)));
        return g;
    }

    private LinearLayout scheduleTimeRow(String label, final IntValue value, final Runnable after) {
        LinearLayout r = row();
        r.addView(tv(label, 24, TEXT, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(324), dp(80)); slp.leftMargin = dp(12);
        r.addView(clockStepper(value, after), slp);
        return r;
    }

    private LinearLayout volumeRow(String label, final IntValue value, final Runnable after) {
        LinearLayout r = row();
        r.addView(tv(label, 24, TEXT, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(324), dp(80)); slp.leftMargin = dp(12);
        r.addView(stepper(value, 5, 5, 100, "%", after), slp);
        return r;
    }

    private void testVoice() {
        new Thread(new Runnable() { public void run() {
            boolean outside = VoiceConf.outside();
            String bus = VoiceConf.bus();
            float vol = VoiceConf.volumeF(outside);
            String r = Clips.play(HmiV4Activity.this, new String[]{"test.wav"}, bus, vol);
            if (r.startsWith("нет") || r.startsWith("ERR")) {
                r = "сеть: " + Speech.sayBus(HmiV4Activity.this, "Проверка озвучки.", bus, vol);
            }
            final String log = r;
            Booker.appendLog("[озвучка] проверка: " + log);
            ui.post(new Runnable() { public void run() { Toast.makeText(HmiV4Activity.this, log, Toast.LENGTH_SHORT).show(); } });
        }}).start();
    }

    private void showVoice() {
        LinearLayout body = col();
        LinearLayout charge = panel();
        voiceDependentRows.clear();
        LinearLayout vh = switchRow("Озвучка зарядки", "", voiceOn, new Runnable() { public void run() { voiceOn = !voiceOn; VoiceConf.setEventsOnAsync(voiceOn); updateVoiceDependents(); } });
        vh.setMinimumHeight(dp(64));
        charge.addView(vh);
        charge.addView(gap(12));
        LinearLayout ev1 = row(); LinearLayout ev2 = row();
        ev1.addView(voiceEventRow("Пистолет подключён", evPlug, new Runnable() { public void run() { evPlug = !evPlug; VoiceConf.setEventOnAsync(ChargeWatch.EV_PLUG, evPlug); } }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ev1.addView(new View(this), new LinearLayout.LayoutParams(dp(24), 1));
        ev1.addView(voiceEventRow("Зарядка началась", evStart, new Runnable() { public void run() { evStart = !evStart; VoiceConf.setEventOnAsync(ChargeWatch.EV_START, evStart); } }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ev2.addView(voiceEventRow("Зарядка завершена", evEnd, new Runnable() { public void run() { evEnd = !evEnd; VoiceConf.setEventOnAsync(ChargeWatch.EV_END, evEnd); } }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ev2.addView(new View(this), new LinearLayout.LayoutParams(dp(24), 1));
        ev2.addView(voiceEventRow("Зарядка прервана", evCut, new Runnable() { public void run() { evCut = !evCut; VoiceConf.setEventOnAsync(ChargeWatch.EV_CUT, evCut); } }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        charge.addView(ev1);
        charge.addView(gap(12));
        charge.addView(ev2);
        LinearLayout warn = panel();
        warn.addView(tv("Предупреждения при движении", 28, TEXT, true));
        warn.addView(gap(6));
        warn.addView(tv("Воспроизводятся в салоне", 22, MUTED, false));
        warn.addView(gap(12));
        LinearLayout w1 = row();
        w1.addView(voiceEventRow("Открытые двери", warnDoors, new Runnable() { public void run() { warnDoors = !warnDoors; VoiceConf.setDoorsOnAsync(warnDoors); } }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        w1.addView(new View(this), new LinearLayout.LayoutParams(dp(24), 1));
        w1.addView(voiceEventRow("Открытый багажник", warnTrunk, new Runnable() { public void run() { warnTrunk = !warnTrunk; VoiceConf.setTrunkOnAsync(warnTrunk); } }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        warn.addView(w1);
        warn.addView(gap(12));
        warn.addView(voiceEventRow("Низкое давление в шинах", warnTires, new Runnable() { public void run() { warnTires = !warnTires; VoiceConf.setTiresOnAsync(warnTires); } }));
        LinearLayout left = col();
        left.addView(charge);
        left.addView(gap(16));
        left.addView(warn);

        LinearLayout right = panel();
        right.addView(tv("Озвучка и громкость", 28, TEXT, true));
        right.addView(gap(12));
        right.addView(tv("Куда озвучивать зарядку", 22, MUTED, false));
        right.addView(gap(12));
        right.addView(segments(new String[]{"В салон", "На улицу"}, voiceOutside ? 1 : 0, new SegmentListener() { public void onSelect(int i) { voiceOutside = i == 1; VoiceConf.setOutsideAsync(voiceOutside); } }));
        right.addView(gap(20));
        right.addView(volumeRow("В салоне", new IntValue() {
            public int get() { return voiceCabin; }
            public void set(int value) { voiceCabin = value; VoiceConf.setVolumeCabinAsync(voiceCabin); }
        }, null));
        right.addView(gap(12));
        right.addView(volumeRow("На улице", new IntValue() {
            public int get() { return voiceOutsideVol; }
            public void set(int value) { voiceOutsideVol = value; VoiceConf.setVolumeOutsideAsync(voiceOutsideVol); }
        }, null));
        right.addView(gap(20));
        final LinearLayout scheduleTimes = col();
        scheduleTimes.addView(scheduleTimeRow("Начало", new IntValue() {
            public int get() { return chargeScheduleStart; }
            public void set(int value) { chargeScheduleStart = value; VoiceConf.setChargeStartAsync(value); }
        }, null));
        scheduleTimes.addView(gap(10));
        scheduleTimes.addView(scheduleTimeRow("Окончание", new IntValue() {
            public int get() { return chargeScheduleEnd; }
            public void set(int value) { chargeScheduleEnd = value; VoiceConf.setChargeEndAsync(value); }
        }, null));
        scheduleTimes.setVisibility(chargeScheduleOn ? View.VISIBLE : View.GONE);
        LinearLayout scheduleSwitch = switchRow("Озвучка по расписанию", "", chargeScheduleOn, new Runnable() {
            public void run() {
                chargeScheduleOn = !chargeScheduleOn;
                VoiceConf.setChargeScheduleOnAsync(chargeScheduleOn);
                scheduleTimes.setVisibility(chargeScheduleOn ? View.VISIBLE : View.GONE);
            }
        });
        right.addView(scheduleSwitch);
        right.addView(gap(12));
        right.addView(scheduleTimes);
        right.addView(gap(20));
        right.addView(iconButton(Icons.PLAY_OUTLINE, "Проверить озвучку", new View.OnClickListener() { public void onClick(View v) { testVoice(); } }));

        LinearLayout packPanel = panel();
        LinearLayout packRow = row();
        packRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout packText = col();
        packText.addView(tv("Голосовой пакет", 28, TEXT, true));
        packText.addView(gap(6));
        packText.addView(tv(voicePackReady ? "Установлен" : "Не установлен", 22, voicePackReady ? ACTIVE : MUTED, false));
        packRow.addView(packText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView packAction = button(voicePackReady ? "Проверить обновления" : "Загрузить пакет");
        if (voicePackReady) {
            packAction.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                Toast.makeText(HmiV4Activity.this, "Обновления проверяются", Toast.LENGTH_SHORT).show();
            } });
        } else {
            packAction.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { VoicePack.start(HmiV4Activity.this); Toast.makeText(HmiV4Activity.this, "Загрузка запущена; статус — в журнале", Toast.LENGTH_LONG).show(); } });
        }
        LinearLayout.LayoutParams palp = new LinearLayout.LayoutParams(dp(398), dp(80)); palp.leftMargin = dp(12);
        packRow.addView(packAction, palp);
        packPanel.addView(packRow);

        LinearLayout rightStack = col();
        rightStack.setGravity(Gravity.TOP);
        rightStack.addView(right, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rightStack.addView(gap(16));
        rightStack.addView(packPanel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout cols = row();
        cols.setGravity(Gravity.TOP);
        cols.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View g = new View(this); cols.addView(g, new LinearLayout.LayoutParams(dp(16), 1));
        cols.addView(rightStack, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(cols);
        updateVoiceDependents();
        showModal("Озвучка событий", body, 1760, 0);
    }

    private LinearLayout voiceEventRow(String label, boolean on, final Runnable toggle) {
        LinearLayout r = switchRow(label, null, on, toggle);
        r.setMinimumHeight(dp(64));
        voiceDependentRows.add(r);
        return r;
    }

    private void updateVoiceDependents() {
        for (View row : voiceDependentRows) setSwitchRowEnabled(row, voiceOn);
    }

    private void showLights() {
        LinearLayout body = col();
        LinearLayout p = panel();
        p.addView(tv("Предпочитаемый режим при включении зажигания", 28, TEXT, true));
        p.addView(gap(12));
        LinearLayout opts = row();
        lightOptions = new LightOption[]{
                lightOption(0, -1, "OFF", "Выкл.", new View.OnClickListener() { public void onClick(View v) { setLight(0); } }),
                lightOption(1, -1, "AUTO", "Авто", new View.OnClickListener() { public void onClick(View v) { setLight(1); } }),
                lightOption(2, Icons.LOW_BEAM, null, "Ближний свет", new View.OnClickListener() { public void onClick(View v) { setLight(2); } }),
                lightOption(3, Icons.POSITION, null, "Габариты", new View.OnClickListener() { public void onClick(View v) { setLight(3); } })
        };
        for (int i = 0; i < lightOptions.length; i++) {
            if (i > 0) opts.addView(hgap(8));
            opts.addView(lightOptions[i], new LinearLayout.LayoutParams(0, dp(120), 1f));
        }
        p.addView(opts);
        p.addView(gap(20));
        p.addView(tv("Фактическое состояние: " + lightActual(), 22, lightActual().startsWith("нет") ? MUTED : ACTIVE, false));
        body.addView(p);
        body.addView(gap(16));

        LinearLayout fogCard = panel();
        LinearLayout fogRow = row();
        LinearLayout fogText = col();
        fogText.addView(tv("Противотуманные фары", 28, TEXT, true));
        fogText.addView(gap(6));
        fogText.addView(tv("Управление пока недоступно", 22, MUTED, false));
        fogRow.addView(fogText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Toggle fogToggle = new Toggle(this);
        fogToggle.setChecked(false);
        fogToggle.setEnabled(false);
        fogToggle.setAlpha(0.45f);
        fogRow.addView(fogToggle, new LinearLayout.LayoutParams(dp(112), dp(80)));
        fogCard.addView(fogRow);
        body.addView(fogCard);
        showModal("Режим фар при запуске", body, 1560, 0);
    }

    private void setLight(int index) {
        lightMode = index;
        LightMode.saveMode(this, index);
        if (lightOptions != null) {
            for (int i = 0; i < lightOptions.length; i++) {
                if (lightOptions[i] != null) lightOptions[i].applySelected(i == index);
            }
        }
    }

    private final class LightOption extends LinearLayout {
        private final int index;
        private final IconView iconView;
        private final TextView markView;
        private final TextView labelView;

        LightOption(int index, int icon, String mark, String label, View.OnClickListener click) {
            super(HmiV4Activity.this);
            this.index = index;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            setPadding(dp(8), dp(16), dp(8), dp(16));
            if (click != null) { setClickable(true); setFocusable(true); setOnClickListener(click); }
            pressFeedback(this);
            if (icon >= 0) {
                iconView = new IconView(HmiV4Activity.this, icon, TEXT);
                addView(iconView, new LinearLayout.LayoutParams(dp(42), dp(42)));
                markView = null;
            } else {
                iconView = null;
                markView = tv(mark, 30, TEXT, true);
                markView.setGravity(Gravity.CENTER);
                addView(markView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
            }
            labelView = tv(label, 23, TEXT, false);
            labelView.setGravity(Gravity.CENTER);
            addView(labelView);
            applySelected(lightMode == index);
        }

        void applySelected(boolean on) {
            setBackground(bg(on ? Q05Theme.SEG_BG : BUTTON, on ? Q05Theme.SEG_BORDER : BUTTON_BORDER, 16));
            int color = on ? Q05Theme.SEG_TEXT : TEXT;
            if (iconView != null) iconView.setColor(color);
            if (markView != null) markView.setTextColor(color);
            labelView.setTextColor(color);
        }
    }

    private LightOption lightOption(int index, int icon, String mark, String label, View.OnClickListener click) {
        return new LightOption(index, icon, mark, label, click);
    }


    private void showOther() {
        LinearLayout body = col();
        body.addView(otherCard("Автозапуск ADB", "Включать отладочный доступ при включении зажигания", adbOn, new Runnable() { public void run() { adbOn = !adbOn; McuAdb.setEnabledAsync(adbOn); } }));
        body.addView(gap(16));
        body.addView(otherCard("Автоохрана", "Активируется при включении зажигания. Действует 24 часа после выключения.", guardOn, new Runnable() { public void run() { guardOn = !guardOn; Sentinel.saveAsync(guardOn); } }));
        body.addView(gap(16));
        body.addView(otherCard("Автоотключение AVAS", "Отключать звук предупреждения пешеходов при включении зажигания.", avasOn, new Runnable() { public void run() { avasOn = !avasOn; AvasAuto.setEnabledAsync(avasOn); } }));
        body.addView(gap(16));
        body.addView(otherCard("Удалённый доступ к камерам", "Разрешить просмотр камер через Q05 Cloud.", cameraOn, new Runnable() { public void run() {
            final boolean want = !Cam.allowed(HmiV4Activity.this);
            new Thread(new Runnable() { public void run() {
                final String r = want ? Cam.pair(HmiV4Activity.this) : Cam.forget(HmiV4Activity.this);
                ui.post(new Runnable() { public void run() { cameraOn = Cam.allowed(HmiV4Activity.this); Toast.makeText(HmiV4Activity.this, r, Toast.LENGTH_SHORT).show(); } });
            }}).start();
        } }));
        showModal("Прочее", body, 1240, 610);
    }

    private LinearLayout otherCard(String title, String note, boolean on, Runnable toggle) {
        LinearLayout p = panel();
        p.addView(switchRow(title, note, on, toggle));
        return p;
    }

}