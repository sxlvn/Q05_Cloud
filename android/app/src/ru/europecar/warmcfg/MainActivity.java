package ru.q05cloud.app;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.Typeface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Главный экран настроек головного устройства.
 *
 * Редизайн 3.44: тёмный автомобильный дашборд, две колонки, компактные карточки,
 * единая сетка отступов и типографики. Вся логика (бронь, климат, режимы, ADB,
 * караул, AVAS, озвучка, журнал) осталась в прежних обработчиках и классах.
 */
public class MainActivity extends Activity {

    private static final String[] MODE_NAMES = {"Стандарт", "Комфорт", "Спорт", "Своё", "iEM"};
    private static final int[] MODE_VALUES = {1, 2, 3, 4, 6};
    private static final String[] SEAT_NAMES = {"Выкл", "Слабо", "Средне", "Сильно"};

    // --- элементы состояния
    private Toggle autoState, climateState, driveState, adbState, guardState, avasState, voiceState;
    private Toggle evPlugState, evStartState, evEndState, evCutState;
    private Toggle doorState;
    private TextView bookedView, departureView, tempView, tempUnit, seatView, logView, clockView;
    private TextView voiceVolCabinView, voiceVolOutsideView;
    private TextView voiceCabinBtn, voiceOutBtn;
    private TempSlider tempSlider;
    private final TextView[] modeBtns = new TextView[MODE_NAMES.length];

    private IconView wifiIcon, btIcon, guardIcon, expandIcon, camIcon;
    private Toggle camState;
    private LinearLayout camCell;
    private LinearLayout wifiCell, btCell, guardCell;
    private ScrollView logScroll;
    private ScrollView contentScroll;
    private View screenHeader;
    private LinearLayout journalCard;
    private View voiceStripView;
    private View seatCardView;

    private boolean journalExpanded;
    private boolean narrow;
    private int journalCompactPx;
    private int journalExpandedPx;

    // --- данные
    private boolean autoOn = true;
    private boolean climateOn = false;
    private boolean driveOn = false;
    private boolean adbOn = true;
    private boolean guardOn = false;
    private boolean avasOn = true;
    private boolean voiceOn = true;
    private boolean voiceOutside = false;
    private int voiceVolCabin = 5;
    private int voiceVolOutside = 5;
    private boolean evPlugOn = true, evStartOn = true, evEndOn = true, evCutOn = true;
    private boolean doorsOn = true;
    private boolean trunkOn = true;
    private boolean tiresOn = true;
    private final LinearLayout[] evChips = new LinearLayout[4];
    private final IconView[] evChipIcons = new IconView[4];
    private final TextView[] evChipLabels = new TextView[4];
    private LinearLayout doorChip;
    private IconView doorIcon;
    private TextView doorLabel;
    private LinearLayout trunkChip;
    private IconView trunkIcon;
    private TextView trunkLabel;
    private LinearLayout tireChip;
    private IconView tireIcon;
    private TextView tireLabel;
    private float tempVal = 23.0f;
    private int seatVal = 0;
    private int modeVal = 1;

    private long bookedMsCache;
    private boolean valuesLoaded;
    private String logCache;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable clockTick = new Runnable() {
        public void run() {
            updateClock();
            ui.postDelayed(this, 20000);
        }
    };

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        hideSystemBars();

        float widthDp = getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
        narrow = widthDp < 980f;
        int heightPx = getResources().getDisplayMetrics().heightPixels;
        boolean tall = !narrow && heightPx >= 900;
        journalCompactPx = dp(narrow ? 300 : (tall ? 260 : 220));
        journalExpandedPx = dp(narrow ? 430 : (tall ? 340 : 264));

        // Сначала читаем сохранённые значения, потом строим экран: иначе
        // первый кадр показывает дефолты и они «прыгают» на реальные.
        final CountDownLatch preload = new CountDownLatch(1);
        new Thread(new Runnable() {
            public void run() {
                try {
                    readValues(false);
                } catch (Throwable t) {
                    Booker.appendLog("[ui] предзагрузка: " + t);
                } finally {
                    preload.countDown();
                }
            }
        }).start();
        try {
            if (!preload.await(800L, TimeUnit.MILLISECONDS)) {
                Booker.appendLog("[ui] предзагрузка не успела за 0.8 с");
            }
        } catch (InterruptedException ignored) { }

        if (narrow) {
            setContentView(buildNarrow());
        } else {
            setContentView(buildWide());
        }

        // Первый кадр уже с готовыми значениями (включая журнал) — без «прыжка».
        if (valuesLoaded && logCache != null) showLog(logCache);

        render();
        startClock();
        load();

        new Thread(new Runnable() {
            public void run() {
                runCarCommand();
            }
        }).start();

        if (VoiceConf.eventsOn()) VoiceService.start(this);
        Watch.schedule(this);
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

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus();
        updateClock();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(clockTick);
        super.onDestroy();
    }

    // =====================================================================
    //  КОМПОНОВКА
    // =====================================================================

    private View buildWide() {
        // Экран ГУ: обычная сетка на контейнерах вместо абсолютных координат.
        // Раньше здесь был FrameLayout с addAt(24, 108, 926, 243) и т. д.: высоты
        // карточек были зашиты, поэтому текст не мог расти, а развёрнутый журнал
        // (884 + 240) уезжал за нижнюю границу экрана.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(dp(24), dp(20), dp(24), dp(20));

        View header = buildHeader();
        screenHeader = header;
        screen.addView(header, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
        screen.addView(Ui.gap(this, 20));

        // Высота карточек считается один раз — для свёрнутого журнала, с нижним
        // пределом 233 (столько нужно «Климату», чтобы шкала температуры не
        // срезалась). Когда журнал разворачивается, область карточек
        // прокручивается, а не сжимается: вес в LinearLayout не уважает
        // minimumHeight, поэтому высота задаётся явно.
        journalCompactPx = dp(190);
        // Развёрнутый журнал занимает весь экран под шапкой: карточки при этом
        // скрываются, а не обрезаются наполовину.
        journalExpandedPx = getResources().getDisplayMetrics().heightPixels
                - dp(40) - dp(64) - dp(40) - dp(20);
        int available = getResources().getDisplayMetrics().heightPixels
                - dp(40)                 // вертикальные поля экрана
                - dp(64)                 // шапка
                - dp(40)                 // два промежутка по 20
                - journalCompactPx;
        int cardHeight = Math.max(dp(233), (available - dp(40)) / 3);
        int rowHeight = cardHeight * 3 + dp(40);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setHorizontalScrollBarEnabled(false);

        // Две колонки равной ширины, карточки одинаковой высоты.
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(buildBatteryCard(true), lp(ViewGroup.LayoutParams.MATCH_PARENT, cardHeight));
        left.addView(Ui.gap(this, 20));
        left.addView(buildDriveCard(true), lp(ViewGroup.LayoutParams.MATCH_PARENT, cardHeight));
        left.addView(Ui.gap(this, 20));
        seatCardView = buildSeatCard();
        left.addView(seatCardView, lp(ViewGroup.LayoutParams.MATCH_PARENT, cardHeight));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.addView(buildClimateCard(true), lp(ViewGroup.LayoutParams.MATCH_PARENT, cardHeight));
        right.addView(Ui.gap(this, 20));
        right.addView(buildStartupCard(true), lp(ViewGroup.LayoutParams.MATCH_PARENT, cardHeight));
        right.addView(Ui.gap(this, 20));
        voiceStripView = buildVoiceStrip();
        right.addView(voiceStripView, lp(ViewGroup.LayoutParams.MATCH_PARENT, cardHeight));

        row.addView(left, lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        View colGap = new View(this);
        row.addView(colGap, lp(dp(20), 1));
        row.addView(right, lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        scroll.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rowHeight));
        contentScroll = scroll;
        screen.addView(scroll, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Журнал в потоке: разворот забирает высоту у области карточек,
        // а не уводит журнал за нижнюю границу экрана.
        screen.addView(Ui.gap(this, 20));
        journalCard = buildJournalCard();
        screen.addView(journalCard, lp(ViewGroup.LayoutParams.MATCH_PARENT, journalCompactPx));

        root.addView(screen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }

    private View buildNarrow() {
        ScrollView sc = new ScrollView(this);
        sc.setBackgroundColor(Ui.BG);
        sc.setFillViewport(false);
        sc.setHorizontalScrollBarEnabled(false);
        sc.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(20));
        sc.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(buildHeader(), lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(Ui.gap(this, 16));
        root.addView(buildBatteryCard(false), lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(Ui.gap(this, 12));
        root.addView(buildClimateCard(false), lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(Ui.gap(this, 12));
        root.addView(buildDriveCard(false), lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(Ui.gap(this, 12));
        root.addView(buildStartupCard(false), lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(Ui.gap(this, 12));
        root.addView(buildVoiceCardNarrow(), lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(Ui.gap(this, 12));

        journalCard = buildJournalCard();
        root.addView(journalCard, lp(ViewGroup.LayoutParams.MATCH_PARENT, journalCompactPx));
        return sc;
    }

    // =====================================================================
    //  ВЕРХНЯЯ ПАНЕЛЬ
    // =====================================================================

    private TextView buildVehicleTitle(float size) {
        String brand = "Changan";
        SpannableStringBuilder text = new SpannableStringBuilder(brand + " Qiyuan Q05");
        text.setSpan(new StyleSpan(Typeface.BOLD), 0, brand.length(), SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new ForegroundColorSpan(Ui.MUTED), brand.length() + 1, text.length(),
                SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
        return Ui.text(this, text, size, Ui.TEXT, Ui.REGULAR);
    }

    private View buildHeader() {
        if (narrow) return buildHeaderNarrow();

        LinearLayout h = Ui.row(this);
        h.addView(buildLogo(82), lp(dp(82), dp(45)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = buildVehicleTitle(Ui.T_H1);
        title.setLetterSpacing(0.01f);
        titles.addView(title);
        LinearLayout.LayoutParams tlp = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(14);
        tlp.gravity = Gravity.CENTER_VERTICAL;
        h.addView(titles, tlp);

        h.addView(Ui.spacer(this), lp(0, 1, 1f));

        wifiIcon = new IconView(this, Icons.WIFI, Ui.ACCENT);
        btIcon = new IconView(this, Icons.BLUETOOTH, Ui.DIM);
        guardIcon = new IconView(this, Icons.SHIELD, Ui.DIM);
        wifiCell = statusCell(wifiIcon, "Wi-Fi");
        btCell = statusCell(btIcon, "Bluetooth");
        guardCell = statusCell(guardIcon, "Караул");
        camIcon = new IconView(this, Icons.CAMERA, Ui.DIM);
        camCell = statusCell(camIcon, "Камеры");
        camCell.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showCameraDialog(); }
        });
        h.addView(wifiCell, statusLp(0));
        h.addView(btCell, statusLp(8));
        h.addView(guardCell, statusLp(8));
        h.addView(camCell, statusLp(8));

        View div = new View(this);
        div.setBackgroundColor(Ui.STROKE);
        LinearLayout.LayoutParams dlp = lp(dp(1), dp(26));
        dlp.leftMargin = dp(14);
        dlp.rightMargin = dp(14);
        h.addView(div, dlp);

        clockView = Ui.text(this, "--:--", Ui.T_H2, Ui.TEXT, Ui.MEDIUM);
        clockView.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        clockView.setLetterSpacing(0.02f);
        h.addView(clockView, lp(dp(74), dp(40)));
        return h;
    }

    private View buildHeaderNarrow() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = Ui.row(this);
        top.addView(buildLogo(64), lp(dp(64), dp(35)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = buildVehicleTitle(Ui.T_H2);
        titles.addView(title);
        LinearLayout.LayoutParams tlp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(12);
        tlp.gravity = Gravity.CENTER_VERTICAL;
        top.addView(titles, tlp);

        clockView = Ui.text(this, "--:--", Ui.T_H2, Ui.TEXT, Ui.MEDIUM);
        clockView.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        top.addView(clockView, lp(dp(62), dp(36)));
        col.addView(top, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        LinearLayout status = Ui.row(this);
        wifiIcon = new IconView(this, Icons.WIFI, Ui.ACCENT);
        btIcon = new IconView(this, Icons.BLUETOOTH, Ui.DIM);
        guardIcon = new IconView(this, Icons.SHIELD, Ui.DIM);
        wifiCell = statusCell(wifiIcon, "Wi-Fi");
        btCell = statusCell(btIcon, "Bluetooth");
        guardCell = statusCell(guardIcon, "Караул");
        camIcon = new IconView(this, Icons.CAMERA, Ui.DIM);
        camCell = statusCell(camIcon, "Камеры");
        camCell.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showCameraDialog(); }
        });
        LinearLayout.LayoutParams slp = lp(dp(34), dp(34));
        slp.rightMargin = dp(6);
        status.addView(wifiCell, slp);
        status.addView(btCell, lp(dp(34), dp(34)));
        LinearLayout.LayoutParams glp = lp(dp(34), dp(34));
        glp.leftMargin = dp(6);
        status.addView(guardCell, glp);
        LinearLayout.LayoutParams clp = lp(dp(34), dp(34));
        clp.leftMargin = dp(6);
        status.addView(camCell, clp);
        LinearLayout.LayoutParams stlp = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.topMargin = dp(10);
        col.addView(status, stlp);
        return col;
    }

    private LinearLayout.LayoutParams statusLp(int leftMargin) {
        LinearLayout.LayoutParams p = lp(dp(48), dp(48));
        p.leftMargin = dp(leftMargin);
        return p;
    }

    private View buildLogo(int widthDp) {
        android.widget.ImageView emblem = new android.widget.ImageView(this);
        int source = getResources().getIdentifier("q05_titanium", "drawable", getPackageName());
        Bitmap bitmap = BitmapFactory.decodeResource(getResources(), source);
        int width = dp(widthDp);
        // Halve in stages to preserve the outlines when reducing the original artwork.
        while (bitmap.getWidth() >= width * 2) {
            Bitmap smaller = Bitmap.createScaledBitmap(bitmap,
                    bitmap.getWidth() / 2, bitmap.getHeight() / 2, true);
            bitmap.recycle();
            bitmap = smaller;
        }
        int height = Math.round((float) bitmap.getHeight() * width / bitmap.getWidth());
        Bitmap fitted = Bitmap.createScaledBitmap(bitmap, width, height, true);
        if (fitted != bitmap) bitmap.recycle();
        fitted.setDensity(getResources().getDisplayMetrics().densityDpi);
        emblem.setImageBitmap(fitted);
        emblem.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        return emblem;
    }

    /** Привязка камер: подтверждение — само нажатие на экране автомобиля. */
    private void showCameraDialog() {
        final boolean on = Cam.allowed(this);
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(24), dp(20), dp(24), dp(20));

        LinearLayout card = Ui.card(this);
        card.setPadding(dp(24), dp(18), dp(24), dp(18));
        card.setLayoutParams(lp(dp(620), ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(Ui.text(this, "Камеры", Ui.T_H2, Ui.TEXT, Ui.MEDIUM));
        card.addView(Ui.gap(this, 8));
        card.addView(Ui.text(this,
                "Приложение на телефоне сможет запросить один снимок с видеорегистратора. "
                + "Съёмка идёт только по запросу и только выбранный ракурс; сам регистратор не "
                + "останавливается и не переключается.",
                Ui.T_LABEL, Ui.DIM, Ui.REGULAR));
        card.addView(Ui.gap(this, 14));
        card.addView(Ui.text(this, on ? "Сейчас: включены" : "Сейчас: выключены",
                Ui.T_LABEL, on ? Ui.ACCENT : Ui.DIM, Ui.MEDIUM));
        card.addView(Ui.gap(this, 10));
        card.addView(Ui.text(this, "Код для телефона: " + CameraHttpServer.pairingCode(this),
                Ui.T_BODY, Ui.TEXT, Ui.MEDIUM));
        card.addView(Ui.gap(this, 3));
        card.addView(Ui.text(this, "Локально: http://<IP-ГУ>:" + CameraHttpServer.port() + "/",
                Ui.T_LABEL, Ui.MUTED, Ui.REGULAR));
        card.addView(Ui.gap(this, 16));

        View toggle = compactToggleRow(on ? "Доступ разрешён" : "Разрешить доступ к камерам",
                null,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        Toggle sw = (Toggle) v;
                        if (sw.isChecked() == on) return;
                        sw.setEnabled(false);
                        new Thread(new Runnable() {
                            public void run() {
                                final String res = Cam.allowed(MainActivity.this)
                                        ? Cam.forget(MainActivity.this)
                                        : Cam.pair(MainActivity.this);
                                ui.post(new Runnable() {
                                    public void run() {
                                        render();
                                        refreshLog();
                                        d.dismiss();
                                        showCameraDialog();
                                        android.widget.Toast.makeText(MainActivity.this, res,
                                                android.widget.Toast.LENGTH_SHORT).show();
                                    }
                                });
                            }
                        }).start();
                    }
                }, 21);
        if (toggle instanceof LinearLayout) {
            LinearLayout row = (LinearLayout) toggle;
            for (int i = 0; i < row.getChildCount(); i++) {
                View child = row.getChildAt(i);
                if (child instanceof Toggle) ((Toggle) child).setChecked(on);
            }
        }
        card.addView(toggle);

        root.addView(card);
        d.setContentView(root);
        d.show();
    }

    private LinearLayout statusCell(IconView icon, String desc) {
        LinearLayout cell = new LinearLayout(this);
        cell.setGravity(Gravity.CENTER);
        cell.setBackground(Ui.round(this, Ui.CARD, Ui.STROKE, 12));
        cell.addView(icon, lp(dp(18), dp(18)));
        cell.setContentDescription(desc);
        return cell;
    }

    // =====================================================================
    //  КАРТОЧКИ
    // =====================================================================

    private LinearLayout buildBatteryCard(boolean fill) {
        LinearLayout c = Ui.card(this);
        c.setPadding(dp(24), dp(14), dp(24), dp(14));

        Toggle sw = new Toggle(this);
        sw.setContentDescription("Ставить бронь автоматически");
        sw.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                autoOn = ((Toggle) v).isChecked();
                Booker.setAutoEnabled(autoOn);
                render();
            }
        });
        autoState = sw;

        c.addView(cardHeader(Icons.BATTERY, "Подогрев батареи",
                "Автоматическая бронь", sw));
        if (fill) {
            c.addView(Ui.gap(this, 22));
            c.addView(buildBookingInfo(true), lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            c.addView(Ui.gap(this, 10));
            c.addView(buildBookingInfo(false));
        }
        return c;
    }

    private View buildBookingInfo(boolean fill) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout hero = Ui.row(this);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(Ui.text(this, "Выезд", Ui.T_LABEL, Ui.MUTED));
        departureView = Ui.text(this, Booker.departureHHmm(), Ui.T_DISPLAY, Ui.TEXT, Ui.MEDIUM);
        departureView.setSingleLine(true);
        left.addView(departureView);
        hero.addView(left, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView edit = Ui.text(this, "Изменить", Ui.T_LABEL, Ui.TEXT, Ui.MEDIUM);
        edit.setGravity(Gravity.CENTER);
        edit.setBackground(Ui.round(this, Ui.SEG_BG, Ui.STROKE, 10));
        edit.setClickable(true);
        edit.setFocusable(true);
        edit.setContentDescription("Изменить время выезда");
        edit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showDeparturePicker(); }
        });
        hero.addView(edit, lp(dp(130), dp(50)));
        box.addView(hero);

        box.addView(Ui.gap(this, 10));
        box.addView(Ui.divider(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        box.addView(Ui.gap(this, 10));

        LinearLayout info = Ui.row(this);
        info.setGravity(Gravity.CENTER_VERTICAL);
        IconView clock = new IconView(this, Icons.CLOCK, Ui.ACCENT);
        info.addView(clock, lp(dp(28), dp(28)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        bookedView = Ui.text(this, valuesLoaded ? bookingText(bookedMsCache) : "…", Ui.T_BODY, Ui.TEXT, Ui.MEDIUM);
        bookedView.setSingleLine(true);
        bookedView.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(bookedView);
        TextView sub = Ui.text(this, "Прогрев с 08:30 · за 60 минут до выезда", Ui.T_LABEL, Ui.MUTED);
        sub.setPadding(0, dp(3), 0, 0);
        sub.setSingleLine(true);
        texts.addView(sub);
        LinearLayout.LayoutParams tlp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(12);
        info.addView(texts, tlp);
        if (fill) {
            box.addView(info, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            box.addView(info);
        }
        return box;
    }

    private LinearLayout buildClimateCard(boolean fill) {
        LinearLayout c = Ui.card(this);
        c.setPadding(dp(24), dp(16), dp(24), dp(16));

        Toggle sw = new Toggle(this);
        sw.setContentDescription("Включать климат автоматически");
        sw.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                climateOn = ((Toggle) v).isChecked();
                Climate.saveAsync(climateOn, tempVal, seatVal);
                render();
            }
        });
        climateState = sw;

        c.addView(cardHeader(Icons.FAN, "Климат",
                "Автоматическое включение", sw));
        if (fill) c.addView(Ui.spacer(this)); else c.addView(Ui.gap(this, 6));
        c.addView(buildClimateBody());
        if (fill) c.addView(Ui.spacer(this));
        return c;
    }

    private View buildClimateBody() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = Ui.row(this);
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(Ui.text(this, "Температура", Ui.T_BODY, Ui.TEXT, Ui.MEDIUM));
        top.addView(labels, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        col.addView(top);

        FrameLayout plate = new FrameLayout(this);
        plate.setBackground(Ui.round(this, Ui.SEG_BG, Ui.STROKE, 12));

        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER_VERTICAL);
        ctl.setPadding(dp(4), dp(4), dp(4), dp(8));

        LinearLayout minus = Ui.iconOnlyButton(this, Icons.MINUS, 56);
        minus.setContentDescription("Уменьшить температуру");
        minus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                tempVal = Math.max(17.5f, (float) Math.ceil(tempVal) - 1);
                Climate.saveAsync(climateOn, tempVal, seatVal);
                Climate.applyTempAsync(MainActivity.this, tempVal);
                render();
            }
        });
        ctl.addView(minus, lp(dp(72), dp(56)));

        LinearLayout valueBox = new LinearLayout(this);
        valueBox.setOrientation(LinearLayout.HORIZONTAL);
        valueBox.setGravity(Gravity.CENTER);
        tempView = Ui.text(this, tempText(23.0f), Ui.T_H2, Ui.TEXT, Ui.MEDIUM);
        tempView.setGravity(Gravity.CENTER);
        tempView.setSingleLine(true);
        valueBox.addView(tempView, lp(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT));
        tempUnit = Ui.text(this, "°C", Ui.T_BODY, Ui.MUTED, Ui.MEDIUM);
        TextView unit = tempUnit;
        unit.setPadding(dp(2), dp(5), 0, 0);
        valueBox.addView(unit, lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        ctl.addView(valueBox, lp(0, dp(56), 1f));

        LinearLayout plus = Ui.iconOnlyButton(this, Icons.PLUS, 56);
        plus.setContentDescription("Увеличить температуру");
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                tempVal = Math.min(32.5f, (float) Math.floor(tempVal) + 1);
                Climate.saveAsync(climateOn, tempVal, seatVal);
                Climate.applyTempAsync(MainActivity.this, tempVal);
                render();
            }
        });
        ctl.addView(plus, lp(dp(72), dp(56)));

        plate.addView(ctl, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams clp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(64));
        clp.topMargin = dp(8);
        col.addView(plate, clp);

        tempSlider = new TempSlider(this);
        tempSlider.setValue(tempVal);
        tempSlider.setListener(new TempSlider.Listener() {
            public void onTempChanged(float value, boolean committed) {
                tempVal = value;
                if (tempView != null) {
                    tempView.setText(tempText(tempVal));
                }
                if (committed) {
                    Climate.saveAsync(climateOn, tempVal, seatVal);
                    Climate.applyTempAsync(MainActivity.this, tempVal);
                }
            }
        });
        LinearLayout.LayoutParams slp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        col.addView(tempSlider, slp);

        return col;
    }

    private void showDeparturePicker() {
        String[] hm = Booker.departureHHmm().split(":");
        final int[] h = {Integer.parseInt(hm[0])};
        final int[] m = {Integer.parseInt(hm[1])};

        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(24), dp(20), dp(24), dp(20));

        LinearLayout card = Ui.card(this);
        card.setPadding(dp(24), dp(18), dp(24), dp(18));
        card.setLayoutParams(lp(dp(620), ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, "Время выезда", Ui.T_H2, Ui.TEXT, Ui.MEDIUM),
                lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = Ui.text(this, "Закрыть", Ui.T_LABEL, Ui.MUTED);
        close.setPadding(dp(12), dp(8), dp(12), dp(8));
        close.setBackground(Ui.round(this, Ui.SEG_BG, Ui.STROKE, 10));
        close.setClickable(true);
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); }
        });
        head.addView(close);
        card.addView(head);
        card.addView(Ui.gap(this, 12));

        LinearLayout cols = Ui.row(this);
        cols.addView(timeColumn("Часы", h, 24, 1), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams c2 = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        c2.leftMargin = dp(20);
        cols.addView(timeColumn("Минуты", m, 60, 5), c2);
        card.addView(cols);
        card.addView(Ui.gap(this, 14));

        LinearLayout save = Ui.iconTextButton(this, Icons.CHECK, "Сохранить", true);
        save.setMinimumHeight(dp(48));
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final String time = String.format(Locale.US, "%02d:%02d", h[0], m[0]);
                if (Booker.nextDepartureMs(time) - System.currentTimeMillis() < Booker.MIN_LEAD_MS) {
                    Toast.makeText(MainActivity.this,
                            "До выезда меньше 60 минут — бронь не ставится", Toast.LENGTH_LONG).show();
                    return;
                }
                Booker.saveDepartureHHmm(time);
                Booker.appendLog("[бронь] новое время выезда: " + time);
                d.dismiss();
                bookedView.setText("Перебронирую на " + time + "…");
                if (departureView != null) departureView.setText(time);
                new Thread(new Runnable() {
                    public void run() {
                        final String r = Booker.bookDirect();
                        Booker.appendLog("[бронь] " + r);
                        ui.post(new Runnable() {
                            public void run() {
                                bookedView.setText(r != null && r.startsWith("бронь:")
                                        ? "Бронь: " + Booker.fmtTime(Booker.nextDepartureMs())
                                        : "Бронь не встала — см. журнал");
                                Toast.makeText(MainActivity.this, r, Toast.LENGTH_LONG).show();
                                refreshLog();
                            }
                        });
                    }
                }).start();
            }
        });
        card.addView(save);

        root.addView(card);
        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0xCC000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.55f);
        }
        d.show();
    }

    private View timeColumn(String label, final int[] value, final int max, final int step) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setGravity(Gravity.CENTER);
        TextView cap = Ui.text(this, label, Ui.T_LABEL, Ui.MUTED);
        g.addView(cap);
        g.addView(Ui.gap(this, 6));

        final TextView val = Ui.text(this, String.format(Locale.US, "%02d", value[0]), Ui.T_H1, Ui.TEXT, Ui.MEDIUM);
        val.setGravity(Gravity.CENTER);
        LinearLayout minus = Ui.iconOnlyButton(this, Icons.MINUS, 56);
        LinearLayout plus = Ui.iconOnlyButton(this, Icons.PLUS, 56);
        minus.setContentDescription("Меньше: " + label);
        plus.setContentDescription("Больше: " + label);
        minus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                value[0] = (value[0] - step + max) % max;
                val.setText(String.format(Locale.US, "%02d", value[0]));
            }
        });
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                value[0] = (value[0] + step) % max;
                val.setText(String.format(Locale.US, "%02d", value[0]));
            }
        });
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER);
        row.addView(minus, lp(dp(56), dp(56)));
        LinearLayout.LayoutParams vlp = lp(dp(74), dp(56));
        vlp.leftMargin = dp(4);
        row.addView(val, vlp);
        LinearLayout.LayoutParams plp = lp(dp(56), dp(56));
        plp.leftMargin = dp(4);
        row.addView(plus, plp);
        g.addView(row);
        return g;
    }

    private interface SeatValue { void set(int v); }

    private View buildSeatCard() {
        final SeatComfort.Cfg cfg = SeatComfort.load();
        LinearLayout c = Ui.card(this);
        c.setPadding(dp(20), dp(12), dp(20), dp(12));

        Toggle auto = new Toggle(this);
        auto.setChecked(cfg.enabled);
        auto.setContentDescription("Автозапуск сидений");
        auto.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                cfg.enabled = ((Toggle) v).isChecked();
                SeatComfort.saveAsync(cfg);
            }
        });

        c.addView(cardHeader(Icons.SEAT, "Сиденья", "Автоматическое включение", auto));
        c.addView(Ui.gap(this, 8));

        LinearLayout cols = Ui.row(this);
        cols.setGravity(Gravity.TOP);
        LinearLayout left = seatColumnCompact("Водитель", cfg, true);
        LinearLayout right = seatColumnCompact("Пассажир", cfg, false);
        LinearLayout.LayoutParams llp = lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        llp.rightMargin = dp(7);
        cols.addView(left, llp);
        LinearLayout.LayoutParams rlp = lp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rlp.leftMargin = dp(7);
        cols.addView(right, rlp);
        c.addView(cols, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return c;
    }

    private LinearLayout seatColumnCompact(String name, final SeatComfort.Cfg cfg, final boolean driver) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(Ui.round(this, Ui.CARD_SOFT, 0xFF2A333C, 14));
        col.setPadding(dp(16), dp(6), dp(16), dp(6));

        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, name, Ui.T_LABEL, Ui.ACCENT_TEXT, Ui.MEDIUM),
                lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView status = Ui.text(this, seatStatus(cfg, driver), Ui.T_MICRO, Ui.MUTED);
        status.setSingleLine(true);
        head.addView(status);
        col.addView(head);
        col.addView(Ui.divider(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        final int[] heat = {driver ? cfg.driverHeat : cfg.passengerHeat};
        final int[] vent = {driver ? cfg.driverVent : cfg.passengerVent};
        final int[] min = {driver ? cfg.driverMin : cfg.passengerMin};
        final TextView[] heatTv = new TextView[1];
        final TextView[] ventTv = new TextView[1];

        col.addView(seatRowStepper("Подогрев", heat, 3, heatTv,
                new SeatValue() {
                    public void set(int v) {
                        heat[0] = v;
                        if (driver) cfg.driverHeat = v; else cfg.passengerHeat = v;
                        if (v > 0) {
                            vent[0] = 0;
                            if (driver) cfg.driverVent = 0; else cfg.passengerVent = 0;
                            if (ventTv[0] != null) ventTv[0].setText("0");
                        }
                        SeatComfort.saveAsync(cfg);
                        status.setText(seatStatus(cfg, driver));
                    }
                }));
        col.addView(Ui.divider(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        col.addView(seatRowStepper("Вентиляция", vent, 3, ventTv,
                new SeatValue() {
                    public void set(int v) {
                        vent[0] = v;
                        if (driver) cfg.driverVent = v; else cfg.passengerVent = v;
                        if (v > 0) {
                            heat[0] = 0;
                            if (driver) cfg.driverHeat = 0; else cfg.passengerHeat = 0;
                            if (heatTv[0] != null) heatTv[0].setText("0");
                        }
                        SeatComfort.saveAsync(cfg);
                        status.setText(seatStatus(cfg, driver));
                    }
                }));
        col.addView(Ui.divider(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        col.addView(seatRowStepper("Таймер", min, 60, null,
                new SeatValue() {
                    public void set(int v) {
                        min[0] = v;
                        if (driver) cfg.driverMin = v; else cfg.passengerMin = v;
                        SeatComfort.saveAsync(cfg);
                        status.setText(seatStatus(cfg, driver));
                    }
                }));
        col.setLayoutParams(lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return col;
    }

    private String seatStatus(SeatComfort.Cfg cfg, boolean driver) {
        int heat = driver ? cfg.driverHeat : cfg.passengerHeat;
        int vent = driver ? cfg.driverVent : cfg.passengerVent;
        int min = driver ? cfg.driverMin : cfg.passengerMin;
        if (heat > 0) return "Подогрев мощность " + heat + " · " + min + " мин";
        if (vent > 0) return "Вентиляция мощность " + vent + " · " + min + " мин";
        return "Выкл";
    }

    private View seatRowStepper(String label, final int[] value, final int max, final TextView[] out, final SeatValue onChange) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(dp(40));
        row.addView(Ui.text(this, label, Ui.T_LABEL, Ui.MUTED),
                lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView tv = Ui.text(this, String.valueOf(value[0]), Ui.T_BODY, Ui.TEXT, Ui.MEDIUM);
        if (out != null) out[0] = tv;
        tv.setGravity(Gravity.CENTER);
        tv.setIncludeFontPadding(false);
        tv.setSingleLine(true);
        tv.setMinWidth(0);
        tv.setMinimumWidth(0);
        tv.setMinHeight(0);
        tv.setMinimumHeight(0);
        tv.setPadding(0, 0, 0, 0);
        tv.setContentDescription(label);
        FrameLayout valueBox = new FrameLayout(this);
        valueBox.setBackground(Ui.round(this, Ui.SEG_BG, Ui.STROKE, 9));
        valueBox.addView(tv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout minus = Ui.iconOnlyButton(this, Icons.MINUS, 40);
        LinearLayout plus = Ui.iconOnlyButton(this, Icons.PLUS, 40);
        minus.setContentDescription("Меньше: " + label);
        plus.setContentDescription("Больше: " + label);
        minus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                value[0] = Math.max(0, value[0] - 1);
                tv.setText(String.valueOf(value[0]));
                onChange.set(value[0]);
            }
        });
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                value[0] = Math.min(max, value[0] + 1);
                tv.setText(String.valueOf(value[0]));
                onChange.set(value[0]);
            }
        });

        LinearLayout ctl = Ui.row(this);
        ctl.setGravity(Gravity.CENTER);
        ctl.addView(minus, lp(dp(40), dp(40)));
        LinearLayout.LayoutParams tvlp = lp(dp(48), dp(40));
        tvlp.leftMargin = dp(4);
        ctl.addView(valueBox, tvlp);
        LinearLayout.LayoutParams plp = lp(dp(40), dp(40));
        plp.leftMargin = dp(4);
        ctl.addView(plus, plp);
        row.addView(ctl);
        return row;
    }

    private LinearLayout buildDriveCard(boolean fill) {
        LinearLayout c = Ui.card(this);
        c.setPadding(dp(24), dp(14), dp(24), dp(14));

        Toggle sw = new Toggle(this);
        sw.setContentDescription("Выставлять режим автоматически");
        sw.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                driveOn = ((Toggle) v).isChecked();
                DriveMode.saveAsync(driveOn, modeVal);
                render();
            }
        });
        driveState = sw;

        c.addView(cardHeader(Icons.STEERING, "Режим вождения",
                "Устанавливать при старте", sw));
        if (fill) {
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setGravity(Gravity.CENTER);
            body.addView(buildModeSegment(), lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            c.addView(body, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            c.addView(Ui.gap(this, 10));
            c.addView(buildModeSegment());
        }
        return c;
    }

    private View buildModeSegment() {
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.VERTICAL);

        LinearLayout r1 = Ui.row(this);
        for (int i = 0; i < 3; i++) addModeButton(r1, i);
        seg.addView(r1, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        LinearLayout r2 = Ui.row(this);
        LinearLayout.LayoutParams r2lp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        r2lp.topMargin = dp(10);
        for (int i = 3; i < 5; i++) addModeButton(r2, i);
        seg.addView(r2, r2lp);
        return seg;
    }

    private void addModeButton(LinearLayout row, final int idx) {
        TextView b = Ui.text(this, MODE_NAMES[idx], Ui.T_BODY, Ui.MUTED, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setClickable(true);
        b.setFocusable(true);
        b.setBackground(Ui.modeOff(this));
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                modeVal = MODE_VALUES[idx];
                DriveMode.saveAsync(driveOn, modeVal);
                render();
            }
        });
        modeBtns[idx] = b;
        LinearLayout.LayoutParams p = lp(0, dp(48), 1f);
        if (idx % 3 != 0) p.leftMargin = dp(10);
        row.addView(b, p);
    }

    private LinearLayout buildStartupCard(boolean fill) {
        LinearLayout c = Ui.card(this);
        c.setPadding(dp(24), dp(14), dp(24), dp(14));
        c.addView(cardHeader(Icons.SLIDERS, "При старте машины", null, null));
        c.addView(Ui.gap(this, 3));

        View adbRow = compactToggleRow("Включать ADB автоматически",
                null,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        adbOn = ((Toggle) v).isChecked();
                        McuAdb.setEnabledAsync(adbOn);
                        render();
                    }
                }, 4);
        View guardRow = compactToggleRow("Включать режим охраны автоматически",
                null,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        guardOn = ((Toggle) v).isChecked();
                        Sentinel.saveAsync(guardOn);
                        render();
                    }
                }, 5);
        View avasRow = compactToggleRow("Выключать звук на малой скорости (AVAS)",
                null,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        avasOn = ((Toggle) v).isChecked();
                        AvasAuto.setEnabledAsync(avasOn);
                        new Thread(new Runnable() {
                            public void run() {
                                final String res = Avas.set(!avasOn);
                                Booker.appendLog("[тумблер] AVAS " + (avasOn ? "авто-off" : "не трогать")
                                        + ": " + res);
                                ui.post(new Runnable() {
                                    public void run() {
                                        render();
                                        refreshLog();
                                    }
                                });
                            }
                        }).start();
                    }
                }, 6);

        View camRow = compactToggleRow("Разрешить доступ к камерам",
                null,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        final Toggle sw = (Toggle) v;
                        final boolean want = sw.isChecked();
                        sw.setEnabled(false);
                        new Thread(new Runnable() {
                            public void run() {
                                final String res = want ? Cam.pair(MainActivity.this)
                                        : Cam.forget(MainActivity.this);
                                ui.post(new Runnable() {
                                    public void run() {
                                        sw.setEnabled(true);
                                        render();
                                        refreshLog();
                                        android.widget.Toast.makeText(MainActivity.this, res,
                                                android.widget.Toast.LENGTH_SHORT).show();
                                    }
                                });
                            }
                        }).start();
                    }
                }, 22);

        if (fill) {
            LinearLayout rows = new LinearLayout(this);
            rows.setOrientation(LinearLayout.VERTICAL);
            rows.addView(adbRow, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            rows.addView(Ui.divider(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            rows.addView(guardRow, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            rows.addView(Ui.divider(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            rows.addView(avasRow, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            rows.addView(Ui.divider(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            rows.addView(camRow, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            c.addView(rows, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            c.addView(adbRow);
            c.addView(Ui.divider(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            c.addView(guardRow);
            c.addView(Ui.divider(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            c.addView(avasRow);
            c.addView(Ui.divider(this), lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            c.addView(camRow);
            c.addView(Ui.gap(this, 6));
        }
        return c;
    }

    // =====================================================================
    //  ОЗВУЧКА
    // =====================================================================

    private View buildVoiceStrip() {
        LinearLayout card = Ui.card(this);
        card.setPadding(dp(20), dp(11), dp(20), dp(11));
        LinearLayout head = (LinearLayout) cardHeader(Icons.SPEAKER, "Озвучка событий", null, null);
        LinearLayout test = Ui.iconTextButton(this, Icons.SPEAKER, "Проверить голос", false);
        test.setMinimumHeight(dp(34));
        test.setPadding(dp(9), 0, dp(11), 0);
        test.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { testVoice(); }
        });
        // Кнопка и тумблер — в правой колонке: «Проверить голос» начинается
        // ровно по линии колонки, тумблер прижат к правому краю.
        LinearLayout headRight = new LinearLayout(this);
        headRight.setOrientation(LinearLayout.HORIZONTAL);
        headRight.setGravity(Gravity.CENTER_VERTICAL);
        headRight.addView(test, lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        headRight.addView(Ui.spacer(this), lp(0, 1, 1f));
        headRight.addView(buildVoiceToggle(), lp(dp(64), dp(34)));
        LinearLayout.LayoutParams hrlp = lp(dp(350), dp(34));
        hrlp.leftMargin = dp(16);
        head.addView(headRight, hrlp);
        card.addView(head);
        card.addView(Ui.gap(this, 8));

        // Две колонки: слева события, справа настройки — ряды выровнены по низу.
        LinearLayout body = Ui.row(this);
        body.setGravity(Gravity.TOP);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(buildPhraseToggles(4));
        left.addView(Ui.gap(this, 10));
        left.addView(buildDoorRow());

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.addView(buildVoiceDest());
        right.addView(Ui.gap(this, 10));
        LinearLayout volRow = Ui.row(this);
        volRow.addView(buildVoiceVolume(false));
        LinearLayout.LayoutParams volLp = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        volLp.leftMargin = dp(14);
        volRow.addView(buildVoiceVolume(true), volLp);
        right.addView(volRow);

        body.addView(left, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams rlp = lp(dp(350), ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = dp(16);
        body.addView(right, rlp);
        card.addView(body);
        return card;
    }

    /** «Куда озвучивать» — сегменты выбора шины. */
    private View buildVoiceDest() {
        LinearLayout dest = new LinearLayout(this);
        dest.setOrientation(LinearLayout.VERTICAL);
        TextView cap = Ui.text(this, "Куда озвучивать события зарядки", Ui.T_MICRO, Ui.MUTED);
        cap.setPadding(0, 0, 0, dp(7));
        dest.addView(cap);
        LinearLayout dseg = new LinearLayout(this);
        dseg.setOrientation(LinearLayout.HORIZONTAL);
        dseg.setGravity(Gravity.CENTER_VERTICAL);
        voiceCabinBtn = voiceSegment("В салон");
        voiceOutBtn = voiceSegment("На улицу");
        wireVoiceSegments();
        LinearLayout.LayoutParams cabinLp = lp(0, dp(44), 1f);
        cabinLp.rightMargin = dp(8);
        dseg.addView(voiceCabinBtn, cabinLp);
        dseg.addView(voiceOutBtn, lp(0, dp(44), 1f));
        dest.addView(dseg, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        return dest;
    }

    /** Предупреждения (не зарядка): открытая дверь на ходу. */
    private View buildDoorRow() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView cap = Ui.text(this, "Предупреждения в салон", Ui.T_MICRO, Ui.MUTED);
        cap.setPadding(0, 0, 0, dp(7));
        box.addView(cap);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(warnChip("door", "Двери"), lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        LinearLayout.LayoutParams l2 = lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        l2.leftMargin = dp(6);
        row.addView(warnChip("trunk", "Багажник"), l2);
        LinearLayout.LayoutParams l3 = lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        l3.leftMargin = dp(6);
        row.addView(warnChip("tire", "Шины"), l3);
        box.addView(row);
        return box;
    }

    private View warnChip(final String kind, String label) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(10), 0, dp(10), 0);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setContentDescription(label);

        IconView check = new IconView(this, Icons.CHECK, Ui.GREEN);
        chip.addView(check, lp(dp(14), dp(14)));
        TextView t = Ui.text(this, label, Ui.T_LABEL, Ui.TEXT, Ui.MEDIUM);
        LinearLayout.LayoutParams tlp = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(6);
        chip.addView(t, tlp);
        chip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if ("door".equals(kind)) {
                    doorsOn = !doorsOn;
                    VoiceConf.setDoorsOnAsync(doorsOn);
                } else if ("trunk".equals(kind)) {
                    trunkOn = !trunkOn;
                    VoiceConf.setTrunkOnAsync(trunkOn);
                } else {
                    tiresOn = !tiresOn;
                    VoiceConf.setTiresOnAsync(tiresOn);
                }
                render();
            }
        });

        if ("door".equals(kind)) {
            doorChip = chip;
            doorIcon = check;
            doorLabel = t;
        } else if ("trunk".equals(kind)) {
            trunkChip = chip;
            trunkIcon = check;
            trunkLabel = t;
        } else {
            tireChip = chip;
            tireIcon = check;
            tireLabel = t;
        }
        return chip;
    }

    private void renderDoorChip() {
        styleWarnChip(doorChip, doorIcon, doorLabel, doorsOn);
        styleWarnChip(trunkChip, trunkIcon, trunkLabel, trunkOn);
        styleWarnChip(tireChip, tireIcon, tireLabel, tiresOn);
    }

    private void styleWarnChip(LinearLayout chip, IconView icon, TextView label, boolean b) {
        if (chip == null) return;
        chip.setBackground(Ui.round(this,
                b ? 0x1A35B879 : Ui.SEG_BG,
                b ? 0x6635B879 : Ui.STROKE, 10));
        if (icon != null) icon.setColor(b ? Ui.GREEN : Ui.DIM);
        if (label != null) label.setTextColor(b ? Ui.TEXT : Ui.MUTED);
    }

    /** Четыре события зарядки — чипы с галочкой. cols=4 в ширину, 2 в узком. */
    private View buildPhraseToggles(int cols) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView cap = Ui.text(this, "События зарядки", Ui.T_MICRO, Ui.MUTED);
        cap.setPadding(0, 0, 0, dp(7));
        box.addView(cap);

        String[] labels = {"Подключено", "Заряжается", "Завершена", "Остановлена"};
        String[] evs = {ChargeWatch.EV_PLUG, ChargeWatch.EV_START,
                ChargeWatch.EV_END, ChargeWatch.EV_CUT};
        LinearLayout row = null;
        for (int i = 0; i < 4; i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                if (i > 0) row.setPadding(0, dp(6), 0, 0);
                box.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            View chip = phraseCell(i, labels[i], evs[i]);
            LinearLayout.LayoutParams clp;
            if (cols == 4) {
                clp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
                if (i > 0) clp.leftMargin = dp(6);
            } else {
                clp = lp(0, dp(44), 1f);
                if (i % cols != 0) clp.leftMargin = dp(6);
            }
            row.addView(chip, clp);
        }
        return box;
    }

    private View phraseCell(final int idx, String label, final String ev) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(10), 0, dp(10), 0);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setContentDescription(label);

        IconView check = new IconView(this, Icons.CHECK, Ui.GREEN);
        chip.addView(check, lp(dp(14), dp(14)));
        TextView text = Ui.text(this, label, Ui.T_LABEL, Ui.TEXT, Ui.MEDIUM);
        LinearLayout.LayoutParams tlp = lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(6);
        chip.addView(text, tlp);

        chip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean on;
                if (ChargeWatch.EV_PLUG.equals(ev)) { evPlugOn = !evPlugOn; on = evPlugOn; }
                else if (ChargeWatch.EV_START.equals(ev)) { evStartOn = !evStartOn; on = evStartOn; }
                else if (ChargeWatch.EV_END.equals(ev)) { evEndOn = !evEndOn; on = evEndOn; }
                else { evCutOn = !evCutOn; on = evCutOn; }
                VoiceConf.setEventOnAsync(ev, on);
                render();
            }
        });

        evChips[idx] = chip;
        evChipIcons[idx] = check;
        evChipLabels[idx] = text;
        return chip;
    }

    /** Отдельный регулятор громкости: салон или улица. */
    private LinearLayout buildVoiceVolume(final boolean outside) {
        LinearLayout vol = new LinearLayout(this);
        vol.setOrientation(LinearLayout.VERTICAL);
        TextView cap = Ui.text(this, outside ? "На улицу" : "Громкость в салон", Ui.T_MICRO, Ui.MUTED);
        cap.setPadding(0, 0, 0, dp(7));
        vol.addView(cap);
        LinearLayout volCtl = new LinearLayout(this);
        volCtl.setOrientation(LinearLayout.HORIZONTAL);
        volCtl.setGravity(Gravity.CENTER_VERTICAL);
        volCtl.setBackground(Ui.round(this, Ui.SEG_BG, Ui.STROKE, 10));
        volCtl.setPadding(dp(3), dp(3), dp(3), dp(3));
        volCtl.addView(volButton(Icons.MINUS, new View.OnClickListener() {
            public void onClick(View v) {
                if (outside) {
                    voiceVolOutside = Math.max(5, voiceVolOutside - 5);
                    VoiceConf.setVolumeOutsideAsync(voiceVolOutside);
                } else {
                    voiceVolCabin = Math.max(5, voiceVolCabin - 5);
                    VoiceConf.setVolumeCabinAsync(voiceVolCabin);
                }
                render();
            }
        }), lp(dp(38), dp(38)));

        TextView value = Ui.text(this, (outside ? voiceVolOutside : voiceVolCabin) + " %", Ui.T_LABEL, Ui.TEXT, Ui.MEDIUM);
        value.setGravity(Gravity.CENTER);
        value.setSingleLine(true);
        if (outside) voiceVolOutsideView = value; else voiceVolCabinView = value;
        volCtl.addView(value, lp(dp(46), dp(38)));
        volCtl.addView(volButton(Icons.PLUS, new View.OnClickListener() {
            public void onClick(View v) {
                if (outside) {
                    voiceVolOutside = Math.min(100, voiceVolOutside + 5);
                    VoiceConf.setVolumeOutsideAsync(voiceVolOutside);
                } else {
                    voiceVolCabin = Math.min(100, voiceVolCabin + 5);
                    VoiceConf.setVolumeCabinAsync(voiceVolCabin);
                }
                render();
            }
        }), lp(dp(38), dp(38)));
        vol.addView(volCtl, lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        return vol;
    }

    private Toggle buildVoiceToggle() {
        voiceState = new Toggle(this);
        voiceState.setContentDescription("Озвучивать события зарядки");
        voiceState.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                voiceOn = ((Toggle) v).isChecked();
                VoiceConf.setEventsOnAsync(voiceOn);
                if (voiceOn) VoiceService.start(MainActivity.this);
                render();
            }
        });
        return voiceState;
    }

    /** Проверка голоса: локальный клип, сеть — только если файла нет. */
    private void testVoice() {
        new Thread(new Runnable() {
            public void run() {
                boolean outside = VoiceConf.outside();
                String bus = VoiceConf.bus();
                float vol = VoiceConf.volumeF(outside);
                String r = Clips.play(MainActivity.this, new String[]{"test.wav"},
                        bus, vol);
                if (r.startsWith("нет") || r.startsWith("ERR")) {
                    r = "сеть: " + Speech.sayBus(MainActivity.this, "Проверка озвучки.",
                            bus, vol);
                }
                Booker.appendLog("[озвучка] проверка: " + r);
                ui.post(new Runnable() {
                    public void run() { refreshLog(); }
                });
            }
        }).start();
    }

    private TextView voiceSegment(String label) {
        TextView b = Ui.text(this, label, Ui.T_LABEL, Ui.MUTED, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setClickable(true);
        b.setFocusable(true);
        b.setBackground(Ui.segOff(this));
        return b;
    }

    private void wireVoiceSegments() {
        voiceCabinBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                voiceOutside = false;
                VoiceConf.setOutsideAsync(false);
                render();
            }
        });
        voiceOutBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                voiceOutside = true;
                VoiceConf.setOutsideAsync(true);
                render();
            }
        });
    }

    private View volButton(int icon, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.iconButtonBg(this));
        b.setClickable(true);
        b.setFocusable(true);
        b.addView(new IconView(this, icon, Ui.TEXT), lp(dp(16), dp(16)));
        b.setOnClickListener(l);
        return b;
    }

    private View buildVoiceCardNarrow() {
        LinearLayout c = Ui.card(this);
        c.addView(cardHeader(Icons.SPEAKER, "Озвучка событий", null, null));
        c.addView(Ui.gap(this, 8));

        LinearLayout row = Ui.row(this);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.text(this, "Озвучивать события зарядки", Ui.T_BODY, Ui.TEXT, Ui.MEDIUM));
        row.addView(titles, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams swlp = lp(dp(64), dp(34));
        swlp.leftMargin = dp(12);
        row.addView(buildVoiceToggle(), swlp);
        c.addView(row);

        c.addView(Ui.gap(this, 10));
        c.addView(buildPhraseToggles(2));
        c.addView(buildDoorRow());

        c.addView(Ui.gap(this, 12));
        c.addView(Ui.text(this, "Куда озвучивать события зарядки", Ui.T_MICRO, Ui.MUTED));
        LinearLayout dseg = new LinearLayout(this);
        dseg.setOrientation(LinearLayout.HORIZONTAL);
        dseg.setBackground(null);
        dseg.setPadding(0, 0, 0, 0);
        dseg.setGravity(Gravity.CENTER_VERTICAL);
        voiceCabinBtn = voiceSegment("В салон");
        voiceOutBtn = voiceSegment("На улицу");
        wireVoiceSegments();
        dseg.addView(voiceCabinBtn, lp(0, dp(38), 1f));
        dseg.addView(voiceOutBtn, lp(0, dp(38), 1f));
        LinearLayout.LayoutParams dslp = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        dslp.topMargin = dp(5);
        c.addView(dseg, dslp);

        c.addView(Ui.gap(this, 12));
        LinearLayout vols = Ui.row(this);
        vols.addView(buildVoiceVolume(false), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams outLp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        outLp.leftMargin = dp(12);
        vols.addView(buildVoiceVolume(true), outLp);
        c.addView(vols);

        c.addView(Ui.gap(this, 12));
        LinearLayout test = Ui.iconTextButton(this, Icons.SPEAKER, "Проверить голос", false);
        test.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                testVoice();
            }
        });
        c.addView(test, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        return c;
    }

    // =====================================================================
    //  ЖУРНАЛ
    // =====================================================================

    private LinearLayout buildJournalCard() {
        LinearLayout c = Ui.card(this);
        c.setPadding(dp(20), dp(8), dp(20), dp(10));

        LinearLayout head = Ui.row(this);
        IconView journalIcon = new IconView(this, Icons.JOURNAL, Ui.ACCENT);
        head.addView(journalIcon, lp(dp(32), dp(32)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_VERTICAL);
        titles.addView(Ui.text(this, "Журнал", Ui.T_H2, Ui.TEXT, Ui.MEDIUM));
        LinearLayout.LayoutParams tlp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(14);
        head.addView(titles, tlp);

        expandIcon = new IconView(this, Icons.CHEVRON_UP, Ui.TEXT);
        LinearLayout expand = Ui.iconOnlyButton(this, Icons.CHEVRON_UP, 32);
        expand.setContentDescription("Развернуть журнал");
        expand.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                toggleJournal();
            }
        });
        // переиспользуем нарисованную иконку, чтобы менять её направление
        expand.removeAllViews();
        expand.addView(expandIcon, lp(dp(17), dp(17)));
        head.addView(expand, lp(dp(32), dp(32)));

        LinearLayout refresh = Ui.iconTextButton(this, Icons.REFRESH, "Обновить", false);
        refresh.setMinimumHeight(dp(32));
        refresh.setPadding(dp(12), 0, dp(14), 0);
        LinearLayout.LayoutParams rlp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        rlp.leftMargin = dp(8);
        refresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                refreshLog();
            }
        });
        head.addView(refresh, rlp);
        c.addView(head, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));

        FrameLayout body = new FrameLayout(this);
        body.setBackground(Ui.round(this, Ui.JOURNAL_BG, Ui.STROKE_SOFT, 12));
        body.setClipToOutline(true);
        LinearLayout.LayoutParams blp = lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        blp.topMargin = dp(10);
        c.addView(body, blp);

        logScroll = new ScrollView(this);
        logScroll.setFillViewport(false);
        logScroll.setVerticalScrollBarEnabled(true);
        logScroll.setScrollbarFadingEnabled(true);
        logScroll.setHorizontalScrollBarEnabled(false);
        logView = Ui.text(this, "…", Ui.T_LABEL, Ui.JOURNAL_TEXT, Ui.MONO);
        logView.setLineSpacing(dp(4), 1f);
        logView.setPadding(dp(14), dp(10), dp(14), dp(10));
        logScroll.addView(logView, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(logScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return c;
    }

    private void toggleJournal() {
        if (journalCard == null) return;
        int from = journalCard.getHeight() > 0 ? journalCard.getHeight() : journalCompactPx;
        journalExpanded = !journalExpanded;

        // Развёрнутый журнал занимает экран целиком — карточки убираем,
        // чтобы не оставлять обрезанную строку.
        if (contentScroll != null) {
            contentScroll.setVisibility(journalExpanded ? View.GONE : View.VISIBLE);
        }

        // Высоту берём от фактического родителя, а не от heightPixels: окно
        // приложения на этом ГУ — 1920×960, а не 1920×1080.
        int to = journalCompactPx;
        if (journalExpanded) {
            if (narrow) {
                // Узкая вёрстка — журнал в прокручиваемой колонке, высота прежняя.
                to = journalExpandedPx;
            } else if (journalCard.getParent() instanceof View) {
                View parent = (View) journalCard.getParent();
                int parentH = parent.getHeight() > 0
                        ? parent.getHeight() : getResources().getDisplayMetrics().heightPixels;
                int headerH = screenHeader != null ? screenHeader.getHeight() : dp(64);
                // Свёрнутая карточка стоит внизу, поэтому её getTop() для расчёта не
                // годится: считаем всё, что остаётся под шапкой.
                to = Math.max(journalCompactPx, parentH - dp(40) - headerH - dp(40));
            }
        }
        if (to == from) return;

        ValueAnimator a = ValueAnimator.ofInt(from, to);
        a.setDuration(200);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator anim) {
                ViewGroup.LayoutParams p = journalCard.getLayoutParams();
                p.height = (Integer) anim.getAnimatedValue();
                journalCard.setLayoutParams(p);
            }
        });
        a.start();

        if (expandIcon != null) expandIcon.setIcon(journalExpanded ? Icons.CHEVRON_DOWN : Icons.CHEVRON_UP);
        if (journalCard != null) {
            journalCard.setContentDescription(journalExpanded ? "Свернуть журнал" : "Развернуть журнал");
        }
    }

    // =====================================================================
    //  БАЗОВЫЕ ЭЛЕМЕНТЫ
    // =====================================================================

    private View cardHeader(int icon, String title, String subtitle, Toggle sw) {
        LinearLayout h = Ui.row(this);
        h.setMinimumHeight(dp(44));
        IconView iv = new IconView(this, icon, Ui.ACCENT);
        h.addView(iv, lp(dp(40), dp(40)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = Ui.text(this, title, Ui.T_H2, Ui.TEXT, Ui.MEDIUM);
        t.setLetterSpacing(0.005f);
        titles.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = Ui.text(this, subtitle, Ui.T_LABEL, Ui.MUTED);
            s.setPadding(0, dp(3), 0, 0);
            titles.addView(s);
        }
        LinearLayout.LayoutParams tlp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(14);
        h.addView(titles, tlp);

        if (sw != null) {
            LinearLayout.LayoutParams slp = lp(dp(64), dp(34));
            slp.leftMargin = dp(14);
            h.addView(sw, slp);
        }
        return h;
    }

    private View compactToggleRow(String name, String hint, View.OnClickListener l, int id) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(dp(42));
        row.setClickable(true);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView n = Ui.text(this, name, Ui.T_BODY, Ui.TEXT, Ui.MEDIUM);
        col.addView(n);
        if (hint != null && !hint.isEmpty()) {
            TextView h = Ui.text(this, hint, Ui.T_MICRO, Ui.MUTED);
            h.setPadding(0, dp(2), 0, 0);
            h.setSingleLine(false);
            h.setMaxLines(1);
            h.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(h);
        }
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Toggle sw = new Toggle(this);
        sw.setContentDescription(name);
        sw.setOnClickListener(l);
        LinearLayout.LayoutParams blp = lp(dp(64), dp(34));
        blp.leftMargin = dp(14);
        row.addView(sw, blp);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sw.performClick();
            }
        });
        bindToggle(id, sw);
        return row;
    }

    private void bindToggle(int id, Toggle sw) {
        if (id == 1) autoState = sw;
        else if (id == 2) climateState = sw;
        else if (id == 3) driveState = sw;
        else if (id == 5) guardState = sw;
        else if (id == 6) avasState = sw;
        else if (id == 22) camState = sw;
        else if (id == 7) voiceState = sw;
        else adbState = sw;
    }

    // =====================================================================
    //  ДАННЫЕ И СОСТОЯНИЕ
    // =====================================================================

    private void startClock() {
        updateClock();
        ui.removeCallbacks(clockTick);
        ui.postDelayed(clockTick, 20000);
    }

    private void updateClock() {
        if (clockView == null) return;
        clockView.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
    }

    private void updateStatus() {
        boolean wifi = isWifiConnected();
        boolean bt = isBluetoothEnabled();
        if (wifiIcon != null) wifiIcon.setColor(wifi ? Ui.ACCENT : Ui.DIM);
        if (btIcon != null) btIcon.setColor(bt ? Ui.ACCENT : Ui.DIM);
        if (guardIcon != null) guardIcon.setColor(guardOn ? Ui.GREEN : Ui.DIM);
        if (camIcon != null) camIcon.setColor(Cam.allowed(this) ? Ui.GREEN : Ui.DIM);
        if (camState != null) camState.setChecked(Cam.allowed(this));

        if (wifiCell != null) {
            wifiCell.setContentDescription(wifi ? "Wi-Fi подключён" : "Wi-Fi не подключён");
        }
        if (btCell != null) {
            btCell.setContentDescription(bt ? "Bluetooth включён" : "Bluetooth выключен");
        }
        if (guardCell != null) {
            guardCell.setContentDescription(guardOn ? "Караул включён" : "Караул выключен");
        }
    }

    private boolean isWifiConnected() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            return nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean isBluetoothEnabled() {
        try {
            BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
            if (bm == null) return false;
            BluetoothAdapter a = bm.getAdapter();
            return a != null && a.isEnabled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void setToggle(Toggle sw, boolean on) {
        if (sw == null) return;
        if (sw.isChecked() != on) sw.setChecked(on);
    }

    private void load() {
        new Thread(new Runnable() {
            public void run() {
                readValues(false);
                ui.post(new Runnable() {
                    public void run() {
                        if (departureView != null) departureView.setText(Booker.departureHHmm());
                        render();
                        refreshLog();
                    }
                });
                // Опрос tbox долгий (~3.5 с) — не держим на нём журнал и настройки.
                final long fresh = Booker.bookedFromTbox();
                if (fresh != bookedMsCache) {
                    bookedMsCache = fresh;
                    ui.post(new Runnable() {
                        public void run() {
                            if (bookedView != null) bookedView.setText(bookingText(fresh));
                        }
                    });
                }
            }
        }).start();
    }

    /** Чтение всех сохранённых настроек. Без обращения к UI — можно из любого потока. */
    private void readValues(boolean freshBooking) {
        autoOn = Booker.isAutoEnabled();
        bookedMsCache = freshBooking ? Booker.bookedFromTbox() : Booker.bookedCached();
        climateOn = Climate.isEnabled();
        tempVal = Climate.temp();
        seatVal = Climate.seat();
        driveOn = DriveMode.isEnabled();
        modeVal = DriveMode.mode();
        adbOn = McuAdb.isEnabled();
        guardOn = Sentinel.isEnabled();
        avasOn = AvasAuto.isEnabled();
        voiceOn = VoiceConf.eventsOn();
        voiceOutside = VoiceConf.outside();
        voiceVolCabin = VoiceConf.volume(false);
        voiceVolOutside = VoiceConf.volume(true);
        evPlugOn = VoiceConf.eventOn(ChargeWatch.EV_PLUG);
        evStartOn = VoiceConf.eventOn(ChargeWatch.EV_START);
        evEndOn = VoiceConf.eventOn(ChargeWatch.EV_END);
        evCutOn = VoiceConf.eventOn(ChargeWatch.EV_CUT);
        doorsOn = VoiceConf.doorsOn();
        trunkOn = VoiceConf.trunkOn();
        tiresOn = VoiceConf.tiresOn();
        String rawLog = Booker.reverseLines(Booker.tail(120));
        logCache = rawLog.isEmpty() ? "" : Journal.humanLog(rawLog);
        valuesLoaded = true;
    }

    private String tempText(float t) {
        boolean edge = t <= 17.5f || t >= 32.5f;
        if (tempUnit != null) tempUnit.setVisibility(edge ? View.GONE : View.VISIBLE);
        if (t <= 17.5f) return "MIN";
        if (t >= 32.5f) return "MAX";
        return String.format(Locale.US, "%.1f", t).replace('.', ',');
    }

    private String dateOnly(long ms) {
        String s = Booker.fmtTime(ms);
        int i = s.indexOf(" в ");
        return i > 0 ? s.substring(0, i) : s;
    }

    private String bookingText(long bookedMs) {
        if (bookedMs > System.currentTimeMillis()) {
            return "Бронь в машине: " + dateOnly(bookedMs);
        }
        // запасной источник — отметка, которую пишет bookDirect() при успехе
        String last = Booker.sh("cat " + Booker.LAST_BOOK + " 2>/dev/null").trim();
        try {
            long t = Long.parseLong(last);
            if (t > System.currentTimeMillis()) {
                return "Бронь (поставлена приложением): " + dateOnly(t);
            }
        } catch (Throwable ignored) { }
        return "Броней нет · выезд " + Booker.departureHHmm();
    }

    private void refreshLog() {
        new Thread(new Runnable() {
            public void run() {
                // tac — новые записи сверху; берём с запасом, потому что часть
                // строк — техническая и после Journal.humanLog() не показывается.
                final String log = Booker.reverseLines(Booker.tail(120));
                final String human = log.isEmpty() ? "" : Journal.humanLog(log);
                ui.post(new Runnable() {
                    public void run() {
                        showLog(human);
                    }
                });
            }
        }).start();
    }

    private void showLog(String human) {
        if (logView == null) return;
        if (human == null || human.isEmpty()) {
            logView.setTextColor(Ui.DIM);
            logView.setText("Журнала пока нет");
            return;
        }

        SpannableStringBuilder sb = new SpannableStringBuilder();
        String[] lines = human.split("\n");
        for (String line : lines) {
            if (line.isEmpty()) continue;
            int timeEnd = 0;
            if (line.length() >= 19 && line.charAt(4) == '-' && line.charAt(10) == ' ') {
                timeEnd = 19;
            }
            if (timeEnd > 0) {
                int start = sb.length();
                sb.append(line, 0, timeEnd);
                sb.setSpan(new ForegroundColorSpan(Ui.JOURNAL_TIME), start, sb.length(),
                        SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.append("  ");
                int msgStart = sb.length();
                sb.append(line, timeEnd, line.length());
                sb.setSpan(new ForegroundColorSpan(Ui.JOURNAL_TEXT), msgStart, sb.length(),
                        SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                int start = sb.length();
                sb.append(line);
                sb.setSpan(new ForegroundColorSpan(Ui.JOURNAL_TEXT), start, sb.length(),
                        SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            sb.append('\n');
        }
        logView.setTextColor(Ui.JOURNAL_TEXT);
        logView.setText(sb);
        if (logScroll != null) logScroll.scrollTo(0, 0);
    }

    private void styleSegment(TextView v, boolean on) {
        if (v == null) return;
        v.setBackground(on ? Ui.modeOn(this) : Ui.modeOff(this));
        v.setTextColor(on ? Ui.WHITE : Ui.MUTED);
    }

    private void renderEventChips() {
        boolean[] on = {evPlugOn, evStartOn, evEndOn, evCutOn};
        for (int i = 0; i < 4; i++) {
            LinearLayout chip = evChips[i];
            if (chip == null) continue;
            boolean b = on[i];
            chip.setBackground(Ui.round(this,
                    b ? 0x1A35B879 : Ui.SEG_BG,
                    b ? 0x6635B879 : Ui.STROKE, 10));
            if (evChipIcons[i] != null) {
                evChipIcons[i].setColor(b ? Ui.GREEN : Ui.DIM);
            }
            if (evChipLabels[i] != null) {
                evChipLabels[i].setTextColor(b ? Ui.TEXT : Ui.MUTED);
            }
        }
    }

    private void render() {
        setToggle(autoState, autoOn);
        setToggle(climateState, climateOn);
        setToggle(driveState, driveOn);
        setToggle(adbState, adbOn);
        setToggle(guardState, guardOn);
        setToggle(avasState, avasOn);
        setToggle(voiceState, voiceOn);
        setToggle(evPlugState, evPlugOn);
        setToggle(evStartState, evStartOn);
        setToggle(evEndState, evEndOn);
        setToggle(evCutState, evCutOn);

        if (tempView != null) {
            tempView.setText(tempText(tempVal));
        }
        if (tempSlider != null) {
            tempSlider.setValue(tempVal);
        }
        if (seatView != null) {
            seatView.setText(SEAT_NAMES[Math.max(0, Math.min(3, seatVal))]);
        }
        if (voiceVolCabinView != null) voiceVolCabinView.setText(voiceVolCabin + " %");
        if (voiceVolOutsideView != null) voiceVolOutsideView.setText(voiceVolOutside + " %");

        for (int i = 0; i < MODE_NAMES.length; i++) {
            if (modeBtns[i] == null) continue;
            boolean sel = MODE_VALUES[i] == modeVal;
            styleSegment(modeBtns[i], sel);
        }
        styleSegment(voiceCabinBtn, !voiceOutside);
        styleSegment(voiceOutBtn, voiceOutside);
        renderEventChips();
        renderDoorChip();
        updateStatus();
    }

    /** Выполняет команду из /data/local/tmp/car_cmd: "w 0x15400510 15 3", "f 0x15600503 1 24.0", "c". */
    private void runCarCommand() {
        try {
            String cmd = Booker.sh("cat /data/local/tmp/car_cmd 2>/dev/null").trim();
            if (cmd.isEmpty()) return;
            Booker.sh("rm -f /data/local/tmp/car_cmd");
            for (String line : cmd.split("\n")) {
                String[] p = line.trim().split("\\s+");
                if (p.length == 0 || p[0].isEmpty()) continue;
                if ("c".equals(p[0])) {          // включить климат штатным путём (температурой)
                    Booker.appendLog("[cmd] " + Climate.start(this));
                    continue;
                }
                if ("reserve".equals(p[0]) && p.length >= 2) {   // бронь подогрева батареи на <ms>
                    Booker.appendLog("[reserve] set -> " + Reserve.setPreheat(Long.parseLong(p[1])));
                    continue;
                }
                if ("reservecancel".equals(p[0])) {
                    Booker.appendLog("[reserve] cancel -> " + Reserve.cancelPreheat());
                    continue;
                }
                if ("reserveget".equals(p[0])) {
                    Booker.appendLog("[reserve] get -> " + Reserve.get());
                    continue;
                }
                if ("clip".equals(p[0]) && p.length >= 2) {
                    String r = Clips.play(this, new String[]{p[1]}, Speech.BUS_CABIN,
                            VoiceConf.volumeF(false));
                    Booker.appendLog("клип " + p[1] + ": " + r);
                    continue;
                }
                if (p.length < 3) continue;
                int prop = (int) Long.parseLong(p[1].replace("0x", ""), 16);
                int area = Integer.parseInt(p[2]);
                if ("w".equals(p[0]) && p.length >= 4) {
                    Booker.appendLog(CarProbe.writeInt(this, prop, area, Integer.parseInt(p[3])));
                } else if ("f".equals(p[0]) && p.length >= 4) {
                    Booker.appendLog(CarProbe.writeFloat(this, prop, area, Float.parseFloat(p[3])));
                } else if ("r".equals(p[0])) {
                    Booker.appendLog("read: " + CarProbe.readOne(this, prop, area));
                } else if ("rf".equals(p[0])) {
                    Booker.appendLog("readf: " + CarProbe.readFloat(this, prop, area));
                } else if ("vc".equals(p[0])) {
                    Object val = VCar.get(prop, area);
                    String vs;
                    if (val instanceof Object[]) {
                        vs = java.util.Arrays.deepToString((Object[]) val);
                    } else if (val instanceof int[]) {
                        vs = java.util.Arrays.toString((int[]) val);
                    } else {
                        vs = String.valueOf(val);
                    }
                    Booker.appendLog(String.format("vc 0x%08x area=%d = %s support=%s",
                            prop, area, vs, VCar.support(prop) ? "да" : "нет"));
                }
            }
        } catch (Throwable t) {
            Booker.appendLog("car_cmd ERR " + t);
        }
    }
}
