package com.compassmap;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationProvider;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Compass + GPS + map.
//  - Compass dial (accelerometer + magnetometer) top-right
//  - GPS blue dot on an OpenStreetMap map: drag to pan, pinch / double-tap
//    or +/- buttons to zoom, Recenter button to follow your location again
//  - Share current location, save spots (current place or long-press the
//    map), then show / share / delete them from the Spots list
// Plain Java, no AndroidX, no lambdas. minSdk 21, targetSdk 36
// (Google Play requirement from v1.15; release builds run in
// GitHub Actions, see docs/PLAY_CHECKLIST.md).
public class MainActivity extends Activity implements
        LocationListener, SensorEventListener, MapView.MapListener,
        View.OnClickListener {

    private static final int REQ_LOCATION = 1001;
    private static final int REQ_EXPORT_SPOTS = 1002;
    private static final int REQ_IMPORT_SPOTS = 1003;
    private static final int ID_RECENTER = 1;
    private static final int ID_ZOOM_IN = 2;
    private static final int ID_ZOOM_OUT = 3;
    private static final int ID_SHARE = 4;
    private static final int ID_SAVE = 5;
    private static final int ID_SPOTS = 6;
    private static final int ID_LABELS = 7;
    private static final int ID_HELP = 8;
    private static final int ID_GO = 9;
    // Text zoom steps, up to 1000%. Default is 160% (index 1).
    private static final float[] LABEL_SCALES =
            new float[]{1.0f, 1.6f, 2.5f, 4.0f, 6.5f, 10.0f};
    private static final int LABEL_SCALE_DEFAULT = 1;
    private int labelScaleIndex = LABEL_SCALE_DEFAULT;

    private MapView mapView;
    private CompassView compassView;
    private TextView infoText;
    private TextView compassText;
    private TextView guideText;
    private TextView statusPill;
    private TextView detailText;
    private TextView followChip;
    private Button recenterButton;
    private Button labelsButton;
    private FrameLayout rootView;

    // Compass drag state.
    private float compassDragRawX = 0;
    private float compassDragRawY = 0;
    private float compassStartX = 0;
    private float compassStartY = 0;
    private boolean compassMoved = false;
    private long compassLastTap = 0;

    // UI palette (v1.2 polish).
    private static final int COLOR_INK = Color.rgb(23, 32, 42);
    private static final int COLOR_MUTED = Color.rgb(100, 116, 139);
    private static final int COLOR_ACCENT = Color.rgb(20, 99, 216);
    private static final int COLOR_ACCENT_DARK = Color.rgb(13, 71, 161);
    private static final int COLOR_CARD = Color.argb(244, 255, 255, 255);
    private static final int COLOR_STROKE = Color.rgb(226, 232, 240);
    private static final int COLOR_CHIP_BG = Color.rgb(238, 244, 255);

    private LocationManager locationManager;
    private SensorManager sensorManager;
    private Sensor accelSensor;
    private Sensor magneticSensor;

    private boolean hasLocation = false;
    private double curLat = 0;
    private double curLon = 0;
    private Location lastLocation = null;
    private boolean followMe = true;
    private boolean firstFix = true;
    private boolean askedEnableGps = false;
    private long lastFixTime = 0; // fresh fixes only, for stale detection
    private boolean locationStale = false;
    private final Handler staleHandler =
            new Handler(Looper.getMainLooper());
    private final Runnable staleRunnable = new Runnable() {
        public void run() {
            checkStaleFix();
            staleHandler.postDelayed(this, 15000);
        }
    };

    private final float[] gravity = new float[3];
    private final float[] geomagnetic = new float[3];
    private boolean hasGravity = false;
    private boolean hasGeomagnetic = false;
    private float heading = 0;
    private boolean hasHeading = false;
    // Magnetic declination at the current location, so the compass and
    // guide directions use true north like the map and spot bearings.
    private float declination = 0;
    private String lastHeadingText = null;
    private String lastGuideText = null;
    private boolean headingUnreliable = false;
    private boolean guideArrivedVibrated = false;

    private ArrayList<Spot> spots = new ArrayList<Spot>();
    private int selectedSpot = -1;
    private int guideSpot = -1; // spot being guided to, -1 = none

    // ---------- UI ----------

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 21) {
            Window window = getWindow();
            // On Android 15+ (targetSdk 35+) the app draws edge to edge
            // and these colours are ignored; the insets listener below
            // keeps the floating cards clear of the system bars, and
            // dark bar icons stay readable over the light map.
            try {
                window.setStatusBarColor(Color.rgb(15, 23, 42));
                window.setNavigationBarColor(Color.WHITE);
            } catch (Throwable ignored) {
                // Bar colours are cosmetic; never block startup.
            }
        }

        final FrameLayout root = new FrameLayout(this);
        rootView = root;

        mapView = new MapView(this);
        mapView.setMapListener(this);
        root.addView(mapView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Top info card: floating, rounded, with a GPS status pill.
        LinearLayout topPanel = new LinearLayout(this);
        topPanel.setOrientation(LinearLayout.VERTICAL);
        topPanel.setBackground(roundedBg(COLOR_CARD, 18, COLOR_STROKE));
        topPanel.setElevation(dp(8));
        topPanel.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("Compass Map");
        title.setTextSize(19);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(COLOR_INK);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button goButton = new Button(this);
        goButton.setText("Go");
        goButton.setId(ID_GO);
        goButton.setTextSize(14);
        goButton.setAllCaps(false);
        goButton.setTypeface(Typeface.DEFAULT_BOLD);
        goButton.setTextColor(Color.WHITE);
        goButton.setPadding(0, 0, 0, 0);
        goButton.setStateListAnimator(null);
        goButton.setElevation(0);
        goButton.setBackground(buttonBg(COLOR_ACCENT, COLOR_ACCENT_DARK, 999));
        goButton.setOnClickListener(this);
        LinearLayout.LayoutParams goParams =
                new LinearLayout.LayoutParams(dp(48), dp(34));
        goParams.rightMargin = dp(8);
        titleRow.addView(goButton, goParams);

        Button helpButton = new Button(this);
        helpButton.setText("?");
        helpButton.setId(ID_HELP);
        helpButton.setTextSize(15);
        helpButton.setAllCaps(false);
        helpButton.setTypeface(Typeface.DEFAULT_BOLD);
        helpButton.setTextColor(COLOR_MUTED);
        helpButton.setPadding(0, 0, 0, 0);
        helpButton.setStateListAnimator(null);
        helpButton.setElevation(0);
        helpButton.setBackground(buttonBg(Color.rgb(241, 245, 249),
                Color.rgb(226, 232, 240), 999));
        helpButton.setOnClickListener(this);
        LinearLayout.LayoutParams helpParams =
                new LinearLayout.LayoutParams(dp(34), dp(34));
        helpParams.rightMargin = dp(8);
        titleRow.addView(helpButton, helpParams);

        statusPill = new TextView(this);
        statusPill.setTextSize(12);
        statusPill.setTypeface(Typeface.DEFAULT_BOLD);
        statusPill.setPadding(dp(9), dp(3), dp(9), dp(3));
        titleRow.addView(statusPill);
        topPanel.addView(titleRow);
        setGpsStatus("\u25CF GPS searching",
                Color.rgb(254, 243, 199), Color.rgb(146, 64, 14));

        infoText = new TextView(this);
        infoText.setText("Waiting for GPS fix...");
        infoText.setTextSize(15);
        infoText.setTypeface(Typeface.MONOSPACE);
        infoText.setTextColor(COLOR_INK);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        infoParams.topMargin = dp(6);
        topPanel.addView(infoText, infoParams);

        detailText = new TextView(this);
        detailText.setText("Drag to explore, pinch to zoom. Long-press to save a spot.");
        detailText.setTextSize(12.5f);
        detailText.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        detailParams.topMargin = dp(2);
        topPanel.addView(detailText, detailParams);

        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams chipRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        chipRowParams.topMargin = dp(9);

        compassText = makeChip("Heading --");
        chipRow.addView(compassText);
        followChip = makeChip("\u25CF Following");
        LinearLayout.LayoutParams followParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        followParams.leftMargin = dp(6);
        chipRow.addView(followChip, followParams);
        topPanel.addView(chipRow, chipRowParams);

        guideText = new TextView(this);
        guideText.setTextSize(13.5f);
        guideText.setTypeface(Typeface.DEFAULT_BOLD);
        guideText.setTextColor(Color.rgb(154, 52, 18));
        guideText.setBackground(roundedBg(Color.rgb(255, 247, 237), 12,
                Color.rgb(253, 186, 116)));
        guideText.setPadding(dp(11), dp(8), dp(11), dp(8));
        guideText.setVisibility(View.GONE);
        guideText.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                stopGuide();
            }
        });
        LinearLayout.LayoutParams guideParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        guideParams.topMargin = dp(10);
        topPanel.addView(guideText, guideParams);

        final FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        topParams.gravity = Gravity.TOP;
        topParams.setMargins(dp(12), dp(12), dp(12), 0);
        root.addView(topPanel, topParams);

        // Zoom card on the right; the compass is separate so it can be
        // dragged anywhere on the map (double-tap it to reset position).
        LinearLayout zoomCard = new LinearLayout(this);
        zoomCard.setOrientation(LinearLayout.VERTICAL);
        zoomCard.setBackground(roundedBg(COLOR_CARD, 16, COLOR_STROKE));
        zoomCard.setElevation(dp(6));
        zoomCard.setPadding(0, dp(4), 0, dp(4));
        zoomCard.addView(makeZoomButton("+", ID_ZOOM_IN),
                new LinearLayout.LayoutParams(dp(60), dp(46)));
        View divider = new View(this);
        divider.setBackgroundColor(COLOR_STROKE);
        LinearLayout.LayoutParams dividerParams =
                new LinearLayout.LayoutParams(dp(38), dp(1));
        dividerParams.gravity = Gravity.CENTER_HORIZONTAL;
        zoomCard.addView(divider, dividerParams);
        zoomCard.addView(makeZoomButton("\u2212", ID_ZOOM_OUT),
                new LinearLayout.LayoutParams(dp(60), dp(46)));
        View divider2 = new View(this);
        divider2.setBackgroundColor(COLOR_STROKE);
        LinearLayout.LayoutParams divider2Params =
                new LinearLayout.LayoutParams(dp(38), dp(1));
        divider2Params.gravity = Gravity.CENTER_HORIZONTAL;
        zoomCard.addView(divider2, divider2Params);
        labelsButton = makeZoomButton("Aa", ID_LABELS);
        labelsButton.setTextSize(14);
        labelsButton.setLineSpacing(0, 0.9f);
        labelsButton.setTypeface(
                Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labelsButton.setTextColor(COLOR_ACCENT);
        labelsButton.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                labelScaleIndex = LABEL_SCALE_DEFAULT;
                mapView.setLabelScale(LABEL_SCALES[labelScaleIndex]);
        updateLabelsButton();
                SharedPreferences uiPrefs = getSharedPreferences(
                        "compassmap_ui", Context.MODE_PRIVATE);
                uiPrefs.edit()
                        .putInt("label_scale_index_v2", labelScaleIndex)
                        .apply();
                updateLabelsButton();
                toast("Street / building names: 160%");
                return true;
            }
        });
        zoomCard.addView(labelsButton,
                new LinearLayout.LayoutParams(dp(60), dp(52)));

        final FrameLayout.LayoutParams zoomParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        zoomParams.gravity = Gravity.RIGHT | Gravity.CENTER_VERTICAL;
        zoomParams.rightMargin = dp(12);
        zoomParams.topMargin = dp(56);
        root.addView(zoomCard, zoomParams);

        compassView = new CompassView(this);
        GradientDrawable compassBg = new GradientDrawable();
        compassBg.setShape(GradientDrawable.OVAL);
        compassBg.setColor(COLOR_CARD);
        compassView.setBackground(compassBg);
        compassView.setElevation(dp(6));
        FrameLayout.LayoutParams compassParams =
                new FrameLayout.LayoutParams(dp(108), dp(108));
        compassParams.gravity = Gravity.RIGHT | Gravity.CENTER_VERTICAL;
        compassParams.rightMargin = dp(12);
        compassParams.bottomMargin = dp(214);
        root.addView(compassView, compassParams);
        setupCompassDrag();
        restoreCompassPosition();

        // Bottom action bar: floating card, Center is the primary action.
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setBackground(roundedBg(COLOR_CARD, 20, COLOR_STROKE));
        bottomBar.setElevation(dp(10));
        bottomBar.setPadding(dp(8), dp(8), dp(8), dp(8));

        recenterButton = makeButton("\u25CE  Center", ID_RECENTER, true);
        bottomBar.addView(recenterButton, buttonParams(1.35f));
        bottomBar.addView(makeButton("\u2197  Share", ID_SHARE, false),
                buttonParams(1.0f));
        bottomBar.addView(makeButton("\u2605  Save", ID_SAVE, false),
                buttonParams(1.0f));
        bottomBar.addView(makeButton("\u2691  Spots", ID_SPOTS, false),
                buttonParams(1.0f));

        final FrameLayout.LayoutParams bottomParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        bottomParams.gravity = Gravity.BOTTOM;
        bottomParams.setMargins(dp(12), 0, dp(12), dp(12));
        root.addView(bottomBar, bottomParams);

        setContentView(root);
        // Edge to edge (enforced from targetSdk 35): the map fills the
        // screen, but the top card, zoom card and bottom bar get extra
        // margins equal to the status / navigation bar insets so they
        // are never hidden under the system bars.
        root.setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
                    public WindowInsets onApplyWindowInsets(View v,
                            WindowInsets insets) {
                        int left;
                        int top;
                        int right;
                        int bottom;
                        if (Build.VERSION.SDK_INT >= 30) {
                            Insets bars = insets.getInsets(
                                    WindowInsets.Type.systemBars());
                            left = bars.left;
                            top = bars.top;
                            right = bars.right;
                            bottom = bars.bottom;
                        } else {
                            left = insets.getSystemWindowInsetLeft();
                            top = insets.getSystemWindowInsetTop();
                            right = insets.getSystemWindowInsetRight();
                            bottom = insets.getSystemWindowInsetBottom();
                        }
                        int newTop = dp(12) + top;
                        int newBottom = dp(12) + bottom;
                        int newLeft = dp(12) + left;
                        int newRight = dp(12) + right;
                        if (topParams.topMargin != newTop
                                || topParams.leftMargin != newLeft
                                || topParams.rightMargin != newRight
                                || bottomParams.bottomMargin != newBottom
                                || zoomParams.rightMargin != newRight) {
                            topParams.setMargins(newLeft, newTop,
                                    newRight, 0);
                            zoomParams.rightMargin = newRight;
                            bottomParams.setMargins(newLeft, 0,
                                    newRight, newBottom);
                            root.requestLayout();
                        }
                        return WindowInsets.CONSUMED;
                    }
                });
        updateRecenterButton();
        applySystemBarAppearance();

        spots = SpotStore.load(this);
        refreshMapSpots();

        SharedPreferences uiPrefs =
                getSharedPreferences("compassmap_ui", Context.MODE_PRIVATE);
        labelScaleIndex = uiPrefs.getInt("label_scale_index_v2",
                LABEL_SCALE_DEFAULT);
        if (labelScaleIndex < 0 || labelScaleIndex >= LABEL_SCALES.length) {
            labelScaleIndex = LABEL_SCALE_DEFAULT;
        }
        mapView.setLabelScale(LABEL_SCALES[labelScaleIndex]);

        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            magneticSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        }

        if (hasLocationPermission()) {
            showLastKnown();
        } else if (Build.VERSION.SDK_INT >= 23) {
            try {
                requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION},
                        REQ_LOCATION);
            } catch (Throwable ignored) {
                // Map still works without location permission.
            }
        }
        showSavedCrashIfAny();
    }

    // Dark system-bar icons over the light map. Called after
    // setContentView (the decor view exists by then) and guarded:
    // some OEM builds throw here, and bar icons must never stop
    // the app from opening.
    private void applySystemBarAppearance() {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            WindowInsetsController controller =
                    getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsAppearance(
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController
                                        .APPEARANCE_LIGHT_NAVIGATION_BARS,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController
                                        .APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        } catch (Throwable ignored) {
            // Cosmetic only.
        }
    }

    // If a previous run crashed and the crash screen could not be
    // shown then (background-start restrictions), show the saved
    // trace now so it can be screenshotted instead of lost.
    private void showSavedCrashIfAny() {
        try {
            SharedPreferences prefs = getSharedPreferences(
                    CompassApp.CRASH_PREFS, Context.MODE_PRIVATE);
            final String trace = prefs.getString(CompassApp.CRASH_KEY, "");
            if (trace == null || trace.length() == 0) return;
            prefs.edit().remove(CompassApp.CRASH_KEY).apply();
            final Dialog dialog = createDialog();
            LinearLayout card = dialogCard();
            card.addView(dialogHeader("\u26A0",
                    Color.rgb(254, 226, 226), Color.rgb(153, 27, 27),
                    "Compass Map stopped last time",
                    "Please screenshot this, or tap Copy and send the text."));
            TextView traceView = new TextView(this);
            traceView.setText(trace);
            traceView.setTextSize(11);
            traceView.setTypeface(Typeface.MONOSPACE);
            traceView.setTextColor(Color.rgb(51, 65, 85));
            traceView.setTextIsSelectable(true);
            traceView.setPadding(dp(12), dp(12), dp(12), dp(12));
            traceView.setBackground(roundedBg(
                    Color.rgb(248, 250, 252), 14, COLOR_STROKE));
            ScrollView scroll = new ScrollView(this);
            scroll.addView(traceView);
            LinearLayout.LayoutParams scrollParams =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(320));
            scrollParams.topMargin = dp(14);
            card.addView(scroll, scrollParams);
            Button copy = makeDialogButton("Copy error",
                    Color.rgb(238, 242, 247), Color.rgb(219, 228, 240),
                    COLOR_INK, new View.OnClickListener() {
                        public void onClick(View v) {
                            android.content.ClipboardManager clipboard =
                                    (android.content.ClipboardManager)
                                            getSystemService(
                                                    Context.CLIPBOARD_SERVICE);
                            if (clipboard != null) {
                                clipboard.setPrimaryClip(
                                        android.content.ClipData.newPlainText(
                                                "Compass Map crash", trace));
                                toast("Error copied");
                            }
                        }
                    });
            Button close = makeDialogButton("Close",
                    COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                    new View.OnClickListener() {
                        public void onClick(View v) {
                            dialog.dismiss();
                        }
                    });
            card.addView(dialogButtonRow(copy, close));
            showDialog(dialog, card);
        } catch (Throwable ignored) {
            // The report screen must never crash the app itself.
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable roundedBg(int color, float radiusDp, int strokeColor) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(color);
        bg.setCornerRadius(dp((int) radiusDp));
        if (strokeColor != 0) bg.setStroke(dp(1), strokeColor);
        return bg;
    }

    private StateListDrawable buttonBg(int normal, int pressed, float radiusDp) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed},
                roundedBg(pressed, radiusDp, 0));
        states.addState(new int[]{}, roundedBg(normal, radiusDp, 0));
        return states;
    }

    private TextView makeChip(String text) {
        TextView chip = new TextView(this);
        chip.setText(text);
        chip.setTextSize(12);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setTextColor(COLOR_ACCENT_DARK);
        chip.setBackground(roundedBg(COLOR_CHIP_BG, 999, 0));
        chip.setPadding(dp(10), dp(4), dp(10), dp(4));
        return chip;
    }

    private void setGpsStatus(String text, int bg, int fg) {
        if (statusPill == null) return;
        statusPill.setText(text);
        statusPill.setTextColor(fg);
        statusPill.setBackground(roundedBg(bg, 999, 0));
    }

    private Button makeButton(String text, int id, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setId(id);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setPadding(dp(4), 0, dp(4), 0);
        b.setStateListAnimator(null);
        if (primary) {
            b.setTextColor(Color.WHITE);
            b.setBackground(buttonBg(COLOR_ACCENT, COLOR_ACCENT_DARK, 14));
            b.setElevation(dp(3));
        } else {
            b.setTextColor(COLOR_INK);
            b.setBackground(buttonBg(Color.rgb(238, 242, 247),
                    Color.rgb(219, 228, 240), 14));
            b.setElevation(0);
        }
        b.setOnClickListener(this);
        return b;
    }

    private Button makeZoomButton(String text, int id) {
        Button b = new Button(this);
        b.setText(text);
        b.setId(id);
        b.setTextSize(22);
        b.setAllCaps(false);
        b.setTextColor(COLOR_INK);
        b.setPadding(0, 0, 0, 0);
        b.setStateListAnimator(null);
        b.setElevation(0);
        b.setBackground(buttonBg(Color.TRANSPARENT,
                Color.rgb(238, 242, 247), 12));
        b.setOnClickListener(this);
        return b;
    }

    private LinearLayout.LayoutParams buttonParams(float weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, dp(48), weight);
        params.setMargins(dp(3), 0, dp(3), 0);
        return params;
    }

    public void onClick(View v) {
        int id = v.getId();
        if (id == ID_RECENTER) {
            recenter();
        } else if (id == ID_ZOOM_IN) {
            mapView.zoomBy(1.0);
        } else if (id == ID_ZOOM_OUT) {
            mapView.zoomBy(-1.0);
        } else if (id == ID_SHARE) {
            if (hasLocation) {
                shareLocation("My location", curLat, curLon);
            } else {
                toast("No GPS fix yet, cannot share location.");
            }
        } else if (id == ID_SAVE) {
            if (hasLocation) {
                promptSaveSpot(curLat, curLon, defaultSpotName());
            } else {
                toast("No GPS fix yet. Long-press the map to save a spot there.");
            }
        } else if (id == ID_SPOTS) {
            showSpotsList();
        } else if (id == ID_HELP) {
            showHelpDialog();
        } else if (id == ID_GO) {
            showGoDialog();
        } else if (id == ID_LABELS) {
            labelScaleIndex = (labelScaleIndex + 1) % LABEL_SCALES.length;
            float scale = LABEL_SCALES[labelScaleIndex];
            mapView.setLabelScale(scale);
            SharedPreferences uiPrefs = getSharedPreferences(
                    "compassmap_ui", Context.MODE_PRIVATE);
            uiPrefs.edit().putInt("label_scale_index_v2", labelScaleIndex).apply();
            updateLabelsButton();
            toast("Street / building names: "
                    + Math.round(scale * 100) + "%");
        }
    }

    // One zoom rule everywhere: close-up views are at least zoom 17.
    private void ensureCloseZoom() {
        if (mapView.getZoom() < 17) mapView.setZoom(17);
    }

    private void updateLabelsButton() {
        if (labelsButton != null) {
            labelsButton.setText("Aa\n"
                    + Math.round(LABEL_SCALES[labelScaleIndex] * 100) + "%");
        }
    }

    private void recenter() {
        if (hasLocation) {
            followMe = true;
            mapView.setCenter(curLat, curLon);
            ensureCloseZoom();
            updateRecenterButton();
        } else {
            toast("Waiting for GPS fix...");
            checkGpsEnabled();
        }
    }

    private void updateRecenterButton() {
        if (recenterButton != null) {
            if (followMe) {
                recenterButton.setTextColor(Color.WHITE);
                recenterButton.setBackground(
                        buttonBg(COLOR_ACCENT, COLOR_ACCENT_DARK, 14));
            } else {
                recenterButton.setTextColor(COLOR_ACCENT);
                recenterButton.setBackground(buttonBg(
                        Color.rgb(234, 241, 254), Color.rgb(214, 228, 252), 14));
            }
        }
        if (followChip != null) {
            if (followMe) {
                followChip.setText("\u25CF Following");
                followChip.setTextColor(COLOR_ACCENT_DARK);
                followChip.setBackground(roundedBg(COLOR_CHIP_BG, 999, 0));
            } else {
                followChip.setText("\u25CB Free pan");
                followChip.setTextColor(COLOR_MUTED);
                followChip.setBackground(
                        roundedBg(Color.rgb(241, 245, 249), 999, 0));
            }
        }
    }


    // Drag the compass anywhere; it snaps to the left/right edge when
    // dropped near one, remembers its place, and double-tap resets it.
    private void setupCompassDrag() {
        compassView.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    compassDragRawX = event.getRawX();
                    compassDragRawY = event.getRawY();
                    compassStartX = compassView.getX();
                    compassStartY = compassView.getY();
                    compassMoved = false;
                    compassView.bringToFront();
                    compassView.setElevation(dp(14));
                    compassView.setScaleX(1.05f);
                    compassView.setScaleY(1.05f);
                    return true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    float dx = event.getRawX() - compassDragRawX;
                    float dy = event.getRawY() - compassDragRawY;
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                        compassMoved = true;
                    }
                    if (compassMoved && rootView != null) {
                        float maxX = rootView.getWidth() - compassView.getWidth();
                        float maxY = rootView.getHeight() - compassView.getHeight();
                        float newX = compassStartX + dx;
                        float newY = compassStartY + dy;
                        if (newX < 0) newX = 0;
                        if (newX > maxX) newX = maxX;
                        if (newY < 0) newY = 0;
                        if (newY > maxY) newY = maxY;
                        compassView.setX(newX);
                        compassView.setY(newY);
                    }
                    return true;
                } else if (action == MotionEvent.ACTION_UP
                        || action == MotionEvent.ACTION_CANCEL) {
                    compassView.setElevation(dp(6));
                    compassView.setScaleX(1.0f);
                    compassView.setScaleY(1.0f);
                    if (compassMoved) {
                        float finalX = snapCompassToEdge();
                        saveCompassPosition(finalX, compassView.getY());
                    } else if (action == MotionEvent.ACTION_UP) {
                        long now = System.currentTimeMillis();
                        if (now - compassLastTap < 350) {
                            compassLastTap = 0;
                            resetCompassPosition();
                        } else {
                            compassLastTap = now;
                        }
                    }
                    return true;
                }
                return false;
            }
        });
    }

    // Returns the x the compass will end at (after any edge snap).
    private float snapCompassToEdge() {
        if (rootView == null) return compassView.getX();
        float maxX = rootView.getWidth() - compassView.getWidth();
        float x = compassView.getX();
        float target = -1;
        if (x < dp(40)) {
            target = dp(12);
        } else if (x > maxX - dp(40)) {
            target = maxX - dp(12);
        }
        if (target >= 0) {
            compassView.animate().x(target).setDuration(180).start();
            return target;
        }
        return x;
    }

    private void saveCompassPosition(float x, float y) {
        if (rootView == null) return;
        float maxX = rootView.getWidth() - compassView.getWidth();
        float maxY = rootView.getHeight() - compassView.getHeight();
        if (maxX <= 0 || maxY <= 0) return;
        SharedPreferences prefs =
                getSharedPreferences("compassmap_ui", Context.MODE_PRIVATE);
        prefs.edit()
                .putFloat("compass_x_frac", x / maxX)
                .putFloat("compass_y_frac", y / maxY)
                .apply();
    }

    private void restoreCompassPosition() {
        if (rootView == null) return;
        rootView.post(new Runnable() {
            public void run() {
                SharedPreferences prefs = getSharedPreferences(
                        "compassmap_ui", Context.MODE_PRIVATE);
                float fx = prefs.getFloat("compass_x_frac", -1f);
                float fy = prefs.getFloat("compass_y_frac", -1f);
                if (fx < 0 || fy < 0) return;
                float maxX = rootView.getWidth() - compassView.getWidth();
                float maxY = rootView.getHeight() - compassView.getHeight();
                if (maxX <= 0 || maxY <= 0) return;
                compassView.setX(fx * maxX);
                compassView.setY(fy * maxY);
            }
        });
    }

    private void resetCompassPosition() {
        if (rootView == null) return;
        float targetX = rootView.getWidth() - compassView.getWidth() - dp(12);
        float targetY = rootView.getHeight() / 2f - dp(107)
                - compassView.getHeight() / 2f;
        compassView.animate().x(targetX).y(targetY).setDuration(220).start();
        SharedPreferences prefs =
                getSharedPreferences("compassmap_ui", Context.MODE_PRIVATE);
        prefs.edit().remove("compass_x_frac").remove("compass_y_frac").apply();
        toast("Compass position reset.");
    }


    private void showHelpDialog() {
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();
        card.addView(dialogHeader("?", COLOR_CHIP_BG, COLOR_ACCENT,
                "Gestures & buttons", "Everything that is not obvious"));
        String[] lines = new String[]{
                "Drag the map to pan, pinch or double-tap to zoom.",
                "Long-press the map to save a spot at that point.",
                "Tap a red pin to guide, show, share, edit or delete it.",
                "Drag the compass anywhere; double-tap it to reset.",
                "Aa changes street-name size; long-press Aa resets to 160%.",
                "Drag windows by the handle at the top; "
                        + "double-tap the handle to re-centre.",
                "Tap Go to jump to coordinates or a pasted maps link.",
                "In Spots, Export / Import backs up your saved spots.",
                "Spot options: Cache this area saves map tiles offline.",
                "While guiding, tap the orange bar to stop."};
        for (int i = 0; i < lines.length; i++) {
            TextView line = new TextView(this);
            line.setText("\u2022  " + lines[i]);
            line.setTextSize(14);
            line.setTextColor(COLOR_INK);
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lineParams.topMargin = dp(11);
            card.addView(line, lineParams);
        }
        Button close = makeDialogButton("Close",
                COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        closeParams.topMargin = dp(18);
        card.addView(close, closeParams);
        showDialog(dialog, card);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    // ---------- Map callbacks ----------

    public void onMapDragged() {
        if (followMe) {
            followMe = false;
            updateRecenterButton();
        }
    }

    public void onLongPress(double lat, double lon) {
        promptSaveSpot(lat, lon, "Dropped pin");
    }

    public void onSpotTapped(int index) {
        if (index >= 0 && index < spots.size()) showSpotOptions(index);
    }

    // ---------- Spots: save / list / show / share / delete ----------

    private String defaultSpotName() {
        String stamp = new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date());
        return "Spot " + stamp;
    }

    // ---------- Polished spot dialogs (custom cards, v1.3) ----------

    private Dialog createDialog() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
        }
        return dialog;
    }

    private void showDialog(final Dialog dialog, final View content) {
        makeDialogDraggable(dialog, content);
        dialog.setContentView(content);
        dialog.show();
        if (dialog.getWindow() != null) {
            int width = getResources().getDisplayMetrics().widthPixels - dp(40);
            dialog.getWindow().setLayout(width,
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    // Every custom dialog (save spot, spots list, options, delete) can be
    // dragged around the screen by its handle / header / empty areas.
    // Buttons, the name field and the scrolling list keep their own touches,
    // so dragging never fights typing, tapping or scrolling.
    // Double-tap the handle/header to put the window back in the centre.
    private void makeDialogDraggable(final Dialog dialog, final View content) {
        // state: startRawX, startRawY, startWindowX, startWindowY, movedFlag
        final float[] state = new float[5];
        final long[] lastTap = new long[1];
        content.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent event) {
                Window window = dialog.getWindow();
                if (window == null) return false;
                WindowManager.LayoutParams params = window.getAttributes();
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    state[0] = event.getRawX();
                    state[1] = event.getRawY();
                    state[2] = params.x;
                    state[3] = params.y;
                    state[4] = 0;
                    return true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    float dx = event.getRawX() - state[0];
                    float dy = event.getRawY() - state[1];
                    if (state[4] == 0
                            && (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6))) {
                        state[4] = 1;
                        content.performHapticFeedback(
                                HapticFeedbackConstants.LONG_PRESS);
                    }
                    if (state[4] == 1) {
                        int displayW =
                                getResources().getDisplayMetrics().widthPixels;
                        int displayH =
                                getResources().getDisplayMetrics().heightPixels;
                        int maxX = Math.max(0,
                                (displayW - content.getWidth()) / 2);
                        int maxY = Math.max(0,
                                (displayH - content.getHeight()) / 2);
                        int newX = Math.round(state[2] + dx);
                        int newY = Math.round(state[3] + dy);
                        if (newX < -maxX) newX = -maxX;
                        if (newX > maxX) newX = maxX;
                        if (newY < -maxY) newY = -maxY;
                        if (newY > maxY) newY = maxY;
                        params.x = newX;
                        params.y = newY;
                        window.setAttributes(params);
                    }
                    return true;
                } else if (action == MotionEvent.ACTION_UP) {
                    if (state[4] == 0) {
                        long now = System.currentTimeMillis();
                        if (now - lastTap[0] < 350) {
                            lastTap[0] = 0;
                            params.x = 0;
                            params.y = 0;
                            window.setAttributes(params);
                        } else {
                            lastTap[0] = now;
                        }
                    }
                    return true;
                }
                return false;
            }
        });
    }

    private LinearLayout dialogCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg(Color.WHITE, 22, COLOR_STROKE));
        card.setPadding(dp(20), dp(14), dp(20), dp(20));
        // Drag handle pill at the top: this window can be dragged.
        View handle = new View(this);
        handle.setBackground(roundedBg(Color.rgb(203, 213, 225), 999, 0));
        LinearLayout.LayoutParams handleParams =
                new LinearLayout.LayoutParams(dp(44), dp(5));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(14);
        card.addView(handle, handleParams);
        return card;
    }

    private TextView dialogTitle(String text) {
        TextView title = new TextView(this);
        title.setText(text);
        title.setTextSize(19);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(COLOR_INK);
        return title;
    }

    private TextView dialogSubtitle(String text) {
        TextView sub = new TextView(this);
        sub.setText(text);
        sub.setTextSize(13);
        sub.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(3);
        sub.setLayoutParams(params);
        return sub;
    }

    private TextView makeIconCircle(String glyph, int bg, int fg, int sizeDp) {
        TextView icon = new TextView(this);
        icon.setText(glyph);
        icon.setTextSize(17);
        icon.setTypeface(Typeface.DEFAULT_BOLD);
        icon.setTextColor(fg);
        icon.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(bg);
        icon.setBackground(circle);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return icon;
    }

    // Header row: icon circle + title/subtitle column.
    private LinearLayout dialogHeader(String glyph, int iconBg, int iconFg,
                                      String title, String subtitle) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(makeIconCircle(glyph, iconBg, iconFg, 44));
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams columnParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        columnParams.leftMargin = dp(13);
        column.addView(dialogTitle(title));
        if (subtitle != null) column.addView(dialogSubtitle(subtitle));
        header.addView(column, columnParams);
        return header;
    }

    private Button makeDialogButton(String text, int bg, int pressed, int fg,
                                    View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(14.5f);
        b.setAllCaps(false);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(fg);
        b.setPadding(dp(6), 0, dp(6), 0);
        b.setStateListAnimator(null);
        b.setElevation(0);
        b.setBackground(buttonBg(bg, pressed, 14));
        b.setOnClickListener(listener);
        return b;
    }

    private LinearLayout dialogButtonRow(Button left, Button right) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        rowParams.topMargin = dp(18);
        row.setLayoutParams(rowParams);
        LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        leftParams.rightMargin = dp(5);
        row.addView(left, leftParams);
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1.2f);
        rightParams.leftMargin = dp(5);
        row.addView(right, rightParams);
        return row;
    }

    // Tappable action row with icon circle, title and subtitle.
    private LinearLayout makeActionRow(String glyph, int iconBg, int iconFg,
                                       String title, String subtitle,
                                       int titleColor) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(13), dp(11), dp(13), dp(11));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed},
                roundedBg(Color.rgb(238, 244, 255), 16, COLOR_STROKE));
        bg.addState(new int[]{},
                roundedBg(Color.rgb(248, 250, 252), 16, COLOR_STROKE));
        row.setBackground(bg);
        row.addView(makeIconCircle(glyph, iconBg, iconFg, 40));
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams columnParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        columnParams.leftMargin = dp(12);
        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(15.5f);
        titleView.setTypeface(
                Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setTextColor(titleColor);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        column.addView(titleView);
        if (subtitle != null) {
            TextView subView = new TextView(this);
            subView.setText(subtitle);
            subView.setTextSize(12.5f);
            subView.setTextColor(COLOR_MUTED);
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            column.addView(subView);
        }
        row.addView(column, columnParams);
        TextView chevron = new TextView(this);
        chevron.setText("\u203A");
        chevron.setTextSize(22);
        chevron.setTextColor(Color.rgb(148, 163, 184));
        row.addView(chevron);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(9);
        row.setLayoutParams(rowParams);
        return row;
    }

    private void promptSaveSpot(final double lat, final double lon,
                                String defaultName) {
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();
        card.addView(dialogHeader("\u2691", Color.rgb(254, 226, 226),
                Color.rgb(211, 47, 47), "Save spot",
                String.format(Locale.US, "%.6f, %.6f", lat, lon)));

        TextView label = new TextView(this);
        label.setText("NAME");
        label.setTextSize(11);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(18);
        labelParams.bottomMargin = dp(6);
        card.addView(label, labelParams);

        final EditText input = new EditText(this);
        input.setFilters(new InputFilter[]{
                new InputFilter.LengthFilter(40)});
        input.setText(defaultName);
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        input.setTextSize(16);
        input.setTextColor(COLOR_INK);
        input.setHint("Spot name");
        input.setHintTextColor(Color.rgb(148, 163, 184));
        input.setPadding(dp(14), dp(13), dp(14), dp(13));
        input.setBackground(roundedBg(Color.rgb(248, 250, 252), 14,
                Color.rgb(203, 213, 225)));
        card.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        Button cancel = makeDialogButton("Cancel",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240), COLOR_INK,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        Button save = makeDialogButton("\u2605  Save spot",
                COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        String name = input.getText().toString().trim();
                        if (name.length() == 0) name = defaultSpotName();
                        spots.add(new Spot(name, lat, lon,
                                System.currentTimeMillis()));
                        SpotStore.save(MainActivity.this, spots);
                        selectedSpot = spots.size() - 1;
                        refreshMapSpots();
                        dialog.dismiss();
                        toast("Saved: " + name);
                    }
                });
        card.addView(dialogButtonRow(cancel, save));

        showDialog(dialog, card);
        input.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    private void showSpotsList() {
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleColumn = new LinearLayout(this);
        titleColumn.setOrientation(LinearLayout.VERTICAL);
        titleColumn.addView(dialogTitle("Saved spots"));
        titleColumn.addView(dialogSubtitle(spots.isEmpty()
                ? "Places you save will appear here."
                : (hasLocation ? "Nearest first. " : "")
                        + "Tap a spot to guide, show, share, edit or delete."));
        header.addView(titleColumn, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView countPill = makeChip(String.valueOf(spots.size()));
        header.addView(countPill);
        card.addView(header);

        Button exportButton = makeDialogButton("Export",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240), COLOR_INK,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        if (spots.isEmpty()) {
                            toast("No spots to export yet.");
                        } else {
                            dialog.dismiss();
                            exportSpots();
                        }
                    }
                });
        Button importButton = makeDialogButton("Import",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240), COLOR_INK,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                        importSpots();
                    }
                });
        card.addView(dialogButtonRow(exportButton, importButton));

        if (spots.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams emptyParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            emptyParams.topMargin = dp(22);
            emptyParams.bottomMargin = dp(6);
            empty.addView(makeIconCircle("\u2691", Color.rgb(254, 226, 226),
                    Color.rgb(211, 47, 47), 56));
            TextView emptyTitle = dialogTitle("No saved spots yet");
            LinearLayout.LayoutParams emptyTitleParams =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            emptyTitleParams.topMargin = dp(12);
            empty.addView(emptyTitle, emptyTitleParams);
            TextView emptySub = new TextView(this);
            emptySub.setText("Tap Save to keep your current location,\n"
                    + "or long-press anywhere on the map.");
            emptySub.setTextSize(13);
            emptySub.setTextColor(COLOR_MUTED);
            emptySub.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams emptySubParams =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            emptySubParams.topMargin = dp(5);
            empty.addView(emptySub, emptySubParams);
            card.addView(empty, emptyParams);

            Button close = makeDialogButton("Close",
                    Color.rgb(238, 242, 247), Color.rgb(219, 228, 240),
                    COLOR_INK, new View.OnClickListener() {
                        public void onClick(View v) {
                            dialog.dismiss();
                        }
                    });
            Button saveHere = makeDialogButton("\u2605  Save current location",
                    COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                    new View.OnClickListener() {
                        public void onClick(View v) {
                            dialog.dismiss();
                            if (hasLocation) {
                                promptSaveSpot(curLat, curLon, defaultSpotName());
                            } else {
                                toast("No GPS fix yet. Long-press the map "
                                        + "to save a spot there.");
                            }
                        }
                    });
            card.addView(dialogButtonRow(close, saveHere));
        } else {
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(0, dp(4), 0, dp(2));
            int[] order = spotOrderByDistance();
            for (int i = 0; i < order.length; i++) {
                final int index = order[i];
                Spot spot = spots.get(index);
                String subtitle = String.format(Locale.US, "%.5f, %.5f",
                        spot.lat, spot.lon);
                LinearLayout row = makeActionRow("\u2691",
                        Color.rgb(254, 226, 226), Color.rgb(211, 47, 47),
                        spot.name, subtitle, COLOR_INK);
                if (hasLocation) {
                    // Distance pill before the chevron.
                    TextView dist = makeChip(formatDistanceShort(
                            distanceMetres(curLat, curLon, spot.lat, spot.lon)));
                    LinearLayout.LayoutParams distParams =
                            new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT);
                    distParams.rightMargin = dp(4);
                    row.addView(dist, row.getChildCount() - 1, distParams);
                }
                row.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                        showSpotOptions(index);
                    }
                });
                list.addView(row);
            }
            ScrollView scroll = new ScrollView(this);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.addView(list);
            LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    spots.size() > 4 ? dp(400)
                            : LinearLayout.LayoutParams.WRAP_CONTENT);
            scrollParams.topMargin = dp(8);
            card.addView(scroll, scrollParams);

            Button close = makeDialogButton("Close",
                    Color.rgb(238, 242, 247), Color.rgb(219, 228, 240),
                    COLOR_INK, new View.OnClickListener() {
                        public void onClick(View v) {
                            dialog.dismiss();
                        }
                    });
            LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
            closeParams.topMargin = dp(16);
            card.addView(close, closeParams);
        }
        showDialog(dialog, card);
    }

    private void showSpotOptions(final int index) {
        if (index < 0 || index >= spots.size()) return;
        final Spot s = spots.get(index);
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();
        String subtitle = String.format(Locale.US, "%.6f, %.6f", s.lat, s.lon);
        if (hasLocation) {
            subtitle += "  \u2022  " + formatDistance(
                    distanceMetres(curLat, curLon, s.lat, s.lon));
        }
        card.addView(dialogHeader("\u2691", Color.rgb(254, 226, 226),
                Color.rgb(211, 47, 47), s.name, subtitle));

        LinearLayout guide = makeActionRow("\u27A4",
                Color.rgb(255, 237, 213), Color.rgb(234, 88, 12),
                "Guide me there", "Arrow, distance and turn directions",
                COLOR_INK);
        guide.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dialog.dismiss();
                startGuide(index);
            }
        });
        card.addView(guide);

        LinearLayout show = makeActionRow("\u25CE", COLOR_CHIP_BG,
                COLOR_ACCENT, "Show on map", "Centre the map on this spot",
                COLOR_INK);
        show.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dialog.dismiss();
                showSpotOnMap(index);
            }
        });
        card.addView(show);

        LinearLayout share = makeActionRow("\u2197", COLOR_CHIP_BG,
                COLOR_ACCENT, "Share", "Send coordinates and a maps link",
                COLOR_INK);
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dialog.dismiss();
                shareLocation(s.name, s.lat, s.lon);
            }
        });
        card.addView(share);

        LinearLayout edit = makeActionRow("\u270E", COLOR_CHIP_BG,
                COLOR_ACCENT, "Edit", "Rename, or move to current location",
                COLOR_INK);
        edit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dialog.dismiss();
                promptEditSpot(index);
            }
        });
        card.addView(edit);

        LinearLayout cache = makeActionRow("\u2913", COLOR_CHIP_BG,
                COLOR_ACCENT, "Cache this area",
                "Save map tiles here for offline use", COLOR_INK);
        cache.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dialog.dismiss();
                cacheSpotArea(s);
            }
        });
        card.addView(cache);

        LinearLayout delete = makeActionRow("\u2715",
                Color.rgb(254, 226, 226), Color.rgb(211, 47, 47),
                "Delete", "Remove this saved spot",
                Color.rgb(185, 28, 28));
        delete.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dialog.dismiss();
                confirmDeleteSpot(index);
            }
        });
        card.addView(delete);

        Button cancel = makeDialogButton("Cancel",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240), COLOR_INK,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        cancelParams.topMargin = dp(16);
        card.addView(cancel, cancelParams);

        showDialog(dialog, card);
    }


    // Spot indices sorted nearest-first when we know where we are,
    // otherwise in saved order. Simple bubble sort: spot counts are small.
    private int[] spotOrderByDistance() {
        int n = spots.size();
        int[] order = new int[n];
        for (int i = 0; i < n; i++) order[i] = i;
        if (!hasLocation || n < 2) return order;
        double[] dist = new double[n];
        for (int i = 0; i < n; i++) {
            Spot spot = spots.get(i);
            dist[i] = distanceMetres(curLat, curLon, spot.lat, spot.lon);
        }
        for (int i = 0; i < n - 1; i++) {
            for (int j = 0; j < n - 1 - i; j++) {
                if (dist[order[j]] > dist[order[j + 1]]) {
                    int tmp = order[j];
                    order[j] = order[j + 1];
                    order[j + 1] = tmp;
                }
            }
        }
        return order;
    }

    private void promptEditSpot(final int index) {
        if (index < 0 || index >= spots.size()) return;
        final Spot spot = spots.get(index);
        final double[] editedLatLon = new double[]{spot.lat, spot.lon};
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();
        card.addView(dialogHeader("\u270E", COLOR_CHIP_BG, COLOR_ACCENT,
                "Edit spot", "Rename it, or move it to where you are now"));

        TextView label = new TextView(this);
        label.setText("NAME");
        label.setTextSize(11);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(18);
        labelParams.bottomMargin = dp(6);
        card.addView(label, labelParams);

        final EditText input = new EditText(this);
        input.setFilters(new InputFilter[]{
                new InputFilter.LengthFilter(40)});
        input.setText(spot.name);
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        input.setTextSize(16);
        input.setTextColor(COLOR_INK);
        input.setHint("Spot name");
        input.setHintTextColor(Color.rgb(148, 163, 184));
        input.setPadding(dp(14), dp(13), dp(14), dp(13));
        input.setBackground(roundedBg(Color.rgb(248, 250, 252), 14,
                Color.rgb(203, 213, 225)));
        card.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final TextView coordsText = new TextView(this);
        coordsText.setText(String.format(Locale.US, "%.6f, %.6f",
                editedLatLon[0], editedLatLon[1]));
        coordsText.setTextSize(13);
        coordsText.setTypeface(Typeface.MONOSPACE);
        coordsText.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams coordsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        coordsParams.topMargin = dp(12);
        card.addView(coordsText, coordsParams);

        if (hasLocation) {
            Button moveHere = makeDialogButton(
                    "\u25CE  Update to current location",
                    Color.rgb(234, 241, 254), Color.rgb(214, 228, 252),
                    COLOR_ACCENT, new View.OnClickListener() {
                        public void onClick(View v) {
                            editedLatLon[0] = curLat;
                            editedLatLon[1] = curLon;
                            coordsText.setText(String.format(Locale.US,
                                    "%.6f, %.6f  (current location)",
                                    curLat, curLon));
                        }
                    });
            LinearLayout.LayoutParams moveParams =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
            moveParams.topMargin = dp(10);
            card.addView(moveHere, moveParams);
        }

        Button cancel = makeDialogButton("Cancel",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240), COLOR_INK,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        Button save = makeDialogButton("Save changes",
                COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        String name = input.getText().toString().trim();
                        if (name.length() > 0) spot.name = name;
                        spot.lat = editedLatLon[0];
                        spot.lon = editedLatLon[1];
                        SpotStore.save(MainActivity.this, spots);
                        selectedSpot = index;
                        refreshMapSpots();
                        if (guideSpot == index) {
                            lastGuideText = null;
                            updateGuide();
                        }
                        dialog.dismiss();
                        toast("Updated: " + spot.name);
                    }
                });
        card.addView(dialogButtonRow(cancel, save));

        showDialog(dialog, card);
        input.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    private void showSpotOnMap(int index) {
        Spot s = spots.get(index);
        selectedSpot = index;
        followMe = false;
        updateRecenterButton();
        mapView.setCenter(s.lat, s.lon);
        ensureCloseZoom();
        refreshMapSpots();
        toast(s.name);
    }

    private void confirmDeleteSpot(final int index) {
        if (index < 0 || index >= spots.size()) return;
        final Spot s = spots.get(index);
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();
        card.addView(dialogHeader("\u2715", Color.rgb(254, 226, 226),
                Color.rgb(211, 47, 47), "Delete spot?",
                s.name + "\n" + String.format(Locale.US, "%.6f, %.6f",
                        s.lat, s.lon)));

        Button cancel = makeDialogButton("Cancel",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240), COLOR_INK,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        Button delete = makeDialogButton("Delete",
                Color.rgb(211, 47, 47), Color.rgb(153, 27, 27), Color.WHITE,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        spots.remove(index);
                        SpotStore.save(MainActivity.this, spots);
                        if (selectedSpot == index) selectedSpot = -1;
                        else if (selectedSpot > index) selectedSpot--;
                        if (guideSpot == index) {
                            guideSpot = -1;
                            updateGuide();
                        } else if (guideSpot > index) {
                            guideSpot--;
                        }
                        refreshMapSpots();
                        dialog.dismiss();
                        toast("Deleted: " + s.name);
                    }
                });
        card.addView(dialogButtonRow(cancel, delete));
        showDialog(dialog, card);
    }

    private void refreshMapSpots() {
        mapView.setSpots(spots, selectedSpot);
    }

    // ---------- Guide to a spot ----------

    private void startGuide(int index) {
        if (index < 0 || index >= spots.size()) return;
        guideArrivedVibrated = false;
        guideSpot = index;
        selectedSpot = index;
        followMe = true;
        updateRecenterButton();
        refreshMapSpots();
        updateGuide();
        toast("Guiding to " + spots.get(index).name
                + ". Tap the orange bar to stop.");
    }

    private void stopGuide() {
        guideArrivedVibrated = false;
        guideSpot = -1;
        updateGuide();
        toast("Guide off.");
    }

    private void updateGuide() {
        if (guideSpot < 0 || guideSpot >= spots.size()) {
            guideSpot = -1;
            lastGuideText = null;
            guideText.setVisibility(View.GONE);
            compassView.setGuideBearing(0, false);
            mapView.setGuideTarget(0, 0, false);
            return;
        }
        Spot s = spots.get(guideSpot);
        mapView.setGuideTarget(s.lat, s.lon, true);
        guideText.setVisibility(View.VISIBLE);
        if (!hasLocation) {
            String waiting = "Guide: " + s.name + " (waiting for GPS)   \u2715";
            if (!waiting.equals(lastGuideText)) {
                lastGuideText = waiting;
                guideText.setText(waiting);
            }
            compassView.setGuideBearing(0, false);
            return;
        }
        double dist = distanceMetres(curLat, curLon, s.lat, s.lon);
        float bearing = bearingDegrees(curLat, curLon, s.lat, s.lon);
        compassView.setGuideBearing(bearing, true);
        String arrow = "\u2191";
        String turn = "";
        if (dist < 15) {
            turn = "  - you are there";
            if (!guideArrivedVibrated) {
                guideArrivedVibrated = true;
                try {
                    Vibrator vibrator = (Vibrator) getSystemService(
                            Context.VIBRATOR_SERVICE);
                    if (vibrator != null) vibrator.vibrate(200);
                } catch (Exception e) {
                    // Vibration is a nicety, never a crash.
                }
            }
        }
        if (hasHeading) {
            float rel = bearing - heading;
            while (rel > 180) rel -= 360;
            while (rel < -180) rel += 360;
            String[] arrows = new String[]{"\u2191", "\u2197", "\u2192",
                    "\u2198", "\u2193", "\u2199", "\u2190", "\u2196"};
            int sector = Math.round(rel / 45f);
            if (sector < 0) sector += 8;
            arrow = arrows[sector % 8];
            if (dist < 15) {
                // Arrived text already set above.
            } else if (Math.abs(rel) <= 15) {
                turn = "  - straight ahead";
            } else if (rel > 0) {
                turn = "  - turn right " + Math.round(rel) + "\u00B0";
            } else {
                turn = "  - turn left " + Math.round(-rel) + "\u00B0";
            }
        }
        String text = arrow + " " + s.name + ": " + formatDistance(dist)
                + ", bearing " + Math.round(bearing) + "\u00B0 "
                + cardinal(bearing) + turn + "   \u2715";
        if (!text.equals(lastGuideText)) {
            lastGuideText = text;
            guideText.setText(text);
        }
    }

    private float bearingDegrees(double lat1, double lon1,
                                 double lat2, double lon2) {
        double phi1 = Math.toRadians(lat1);
        double phi2 = Math.toRadians(lat2);
        double dLon = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dLon) * Math.cos(phi2);
        double x = Math.cos(phi1) * Math.sin(phi2)
                - Math.sin(phi1) * Math.cos(phi2) * Math.cos(dLon);
        double deg = Math.toDegrees(Math.atan2(y, x));
        return (float) ((deg + 360) % 360);
    }

    private void shareLocation(String name, double lat, double lon) {
        String coords = String.format(Locale.US, "%.6f, %.6f", lat, lon);
        String link = String.format(Locale.US,
                "https://maps.google.com/?q=%.6f,%.6f", lat, lon);
        String text = name + "\n" + coords + "\n" + link;
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_SUBJECT, name);
        intent.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(intent, "Share location"));
    }

    private double distanceMetres(double lat1, double lon1, double lat2, double lon2) {
        float[] result = new float[1];
        Location.distanceBetween(lat1, lon1, lat2, lon2, result);
        return result[0];
    }

    private String formatDistance(double metres) {
        if (metres < 1000) return Math.round(metres) + " m away";
        return String.format(Locale.US, "%.1f km away", metres / 1000.0);
    }

    private String formatDistanceShort(double metres) {
        if (metres < 1000) return Math.round(metres) + " m";
        return String.format(Locale.US, "%.1f km", metres / 1000.0);
    }

    private String formatAge(long timeMillis) {
        long ageMs = System.currentTimeMillis() - timeMillis;
        if (ageMs < 60000) return "just now";
        long minutes = ageMs / 60000;
        if (minutes < 60) return minutes + " min ago";
        long hours = minutes / 60;
        if (hours < 24) return hours + " h ago";
        return (hours / 24) + " d ago";
    }

    // ---------- GPS ----------

    private boolean hasLocationPermission() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION) {
            if (hasLocationPermission()) {
                showLastKnown();
                startLocationUpdates();
            } else {
                infoText.setText("Location permission denied");
                detailText.setText("Map still works: drag and pinch to explore.");
                setGpsStatus("\u25CF No permission",
                        Color.rgb(254, 226, 226), Color.rgb(153, 27, 27));
                toast("Location permission denied.");
            }
        }
    }

    private void showLastKnown() {
        if (locationManager == null) return;
        try {
            Location best = null;
            Location gps = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            Location net = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            if (gps != null && net != null) {
                best = gps.getTime() >= net.getTime() ? gps : net;
            } else if (gps != null) {
                best = gps;
            } else {
                best = net;
            }
            if (best != null) applyLocation(best, true);
        } catch (SecurityException e) {
            // Permission not granted yet.
        } catch (IllegalArgumentException e) {
            // Provider does not exist on this device.
        }
    }

    private void startLocationUpdates() {
        if (locationManager == null || !hasLocationPermission()) return;
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, 1000, 1, this);
            }
        } catch (Exception e) {
            // Ignore: network provider below may still work.
        }
        try {
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER, 2000, 5, this);
            }
        } catch (Exception e) {
            // Ignore.
        }
        checkGpsEnabled();
    }

    private void checkGpsEnabled() {
        if (locationManager == null || askedEnableGps) return;
        boolean gpsOn = false;
        boolean netOn = false;
        try {
            gpsOn = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch (Exception e) {
            // ignore
        }
        try {
            netOn = locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Exception e) {
            // ignore
        }
        if (!gpsOn && !netOn) {
            askedEnableGps = true;
            final Dialog dialog = createDialog();
            LinearLayout card = dialogCard();
            card.addView(dialogHeader("\u25CE",
                    Color.rgb(254, 243, 199), Color.rgb(146, 64, 14),
                    "Location is off",
                    "Turn on Location to show your position on the map."));
            Button notNow = makeDialogButton("Not now",
                    Color.rgb(238, 242, 247), Color.rgb(219, 228, 240),
                    COLOR_INK, new View.OnClickListener() {
                        public void onClick(View v) {
                            dialog.dismiss();
                        }
                    });
            Button settings = makeDialogButton("Open settings",
                    COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                    new View.OnClickListener() {
                        public void onClick(View v) {
                            dialog.dismiss();
                            startActivity(new Intent(
                                    Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                        }
                    });
            card.addView(dialogButtonRow(notNow, settings));
            showDialog(dialog, card);
        }
    }

    public void onLocationChanged(Location location) {
        if (location == null) return;
        // Skip a much worse network fix right after a good GPS fix.
        if (lastLocation != null
                && LocationManager.NETWORK_PROVIDER.equals(location.getProvider())
                && location.hasAccuracy() && lastLocation.hasAccuracy()
                && location.getAccuracy() > lastLocation.getAccuracy() * 2
                && location.getTime() - lastLocation.getTime() < 10000) {
            return;
        }
        applyLocation(location, false);
    }

    private void applyLocation(Location location, boolean isLastKnown) {
        lastLocation = location;
        if (!isLastKnown) {
            lastFixTime = System.currentTimeMillis();
            if (locationStale) {
                locationStale = false;
                mapView.setLocationStale(false);
            }
        }
        hasLocation = true;
        curLat = location.getLatitude();
        curLon = location.getLongitude();
        try {
            float altitude = location.hasAltitude()
                    ? (float) location.getAltitude() : 0f;
            declination = new GeomagneticField((float) curLat, (float) curLon,
                    altitude, System.currentTimeMillis()).getDeclination();
        } catch (Exception e) {
            // Keep the previous declination value.
        }
        float accuracy = location.hasAccuracy() ? location.getAccuracy() : 0;
        mapView.setCurrentLocation(curLat, curLon, accuracy);

        if (firstFix && !isLastKnown) {
            firstFix = false;
            followMe = true;
            mapView.setCenter(curLat, curLon);
            mapView.setZoom(17);
            updateRecenterButton();
        } else if (followMe || isLastKnown) {
            mapView.setCenter(curLat, curLon);
            if (isLastKnown) ensureCloseZoom();
        }

        infoText.setText(String.format(Locale.US, "%.6f, %.6f", curLat, curLon));
        StringBuilder sb = new StringBuilder();
        if (accuracy > 0) {
            sb.append("\u00B1").append(Math.round(accuracy)).append(" m");
        }
        if (location.hasAltitude()) {
            if (sb.length() > 0) sb.append("  \u2022  ");
            sb.append("alt ").append(Math.round(location.getAltitude())).append(" m");
        }
        if (location.hasSpeed() && location.getSpeed() > 0.5f) {
            if (sb.length() > 0) sb.append("  \u2022  ");
            sb.append(String.format(Locale.US, "%.1f km/h", location.getSpeed() * 3.6f));
        }
        if (location.getProvider() != null) {
            if (sb.length() > 0) sb.append("  \u2022  ");
            sb.append(location.getProvider());
        }
        if (isLastKnown) {
            if (sb.length() > 0) sb.append("  \u2022  ");
            sb.append(formatAge(location.getTime()));
        }
        detailText.setText(sb.length() > 0 ? sb.toString()
                : (isLastKnown ? "Last known location" : "Location fix received"));
        if (isLastKnown) {
            setGpsStatus("\u25CF Last known",
                    Color.rgb(254, 243, 199), Color.rgb(146, 64, 14));
        } else {
            setGpsStatus("\u25CF Location fixed",
                    Color.rgb(220, 252, 231), Color.rgb(22, 101, 52));
        }
        updateGuide();
    }

    public void onProviderDisabled(String provider) {
        if (LocationManager.GPS_PROVIDER.equals(provider)) {
            toast("GPS turned off.");
        }
    }

    public void onProviderEnabled(String provider) {
        // Providers that were off at startup were never registered,
        // so (re)register now that one has been turned on.
        if (hasLocationPermission()) startLocationUpdates();
        toast(provider + " location on.");
    }

    public void onStatusChanged(String provider, int status, Bundle extras) {
        if (status == LocationProvider.OUT_OF_SERVICE) {
            detailText.setText("GPS out of service. Waiting for a fix...");
            setGpsStatus("\u25CF GPS searching",
                    Color.rgb(254, 243, 199), Color.rgb(146, 64, 14));
        }
    }

    // ---------- Compass sensors ----------

    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            lowPass(event.values, gravity);
            hasGravity = true;
        } else if (event.sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD) {
            lowPass(event.values, geomagnetic);
            hasGeomagnetic = true;
        } else {
            return;
        }
        if (!hasGravity || !hasGeomagnetic) return;

        float[] rotation = new float[9];
        float[] inclination = new float[9];
        if (!SensorManager.getRotationMatrix(rotation, inclination, gravity, geomagnetic)) {
            return; // e.g. phone in free fall / magnetic interference
        }
        float[] orientation = new float[3];
        SensorManager.getOrientation(rotation, orientation);
        float azimuth = (float) Math.toDegrees(orientation[0]);
        azimuth = (azimuth + 360) % 360;

        // Compensate for screen rotation (landscape etc.).
        int rotationDegrees = 0;
        WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (wm != null) {
            int r = wm.getDefaultDisplay().getRotation();
            if (r == Surface.ROTATION_90) rotationDegrees = 90;
            else if (r == Surface.ROTATION_180) rotationDegrees = 180;
            else if (r == Surface.ROTATION_270) rotationDegrees = 270;
        }
        azimuth = (azimuth + rotationDegrees) % 360;
        // Magnetic north to true north, matching map / spot bearings.
        azimuth = (azimuth + declination + 360) % 360;

        if (!hasHeading) {
            heading = azimuth;
            hasHeading = true;
        } else {
            // Smooth, taking the short way around 0/360.
            float diff = azimuth - heading;
            while (diff > 180) diff -= 360;
            while (diff < -180) diff += 360;
            heading = (heading + diff * 0.25f + 360) % 360;
        }

        compassView.setHeading(heading);
        mapView.setHeading(heading);
        String headingText = headingUnreliable
                ? "Heading unreliable - figure-8"
                : "Heading " + Math.round(heading) + "\u00B0 "
                        + cardinal(heading);
        if (!headingText.equals(lastHeadingText)) {
            lastHeadingText = headingText;
            compassText.setText(headingText);
        }
        if (guideSpot >= 0) updateGuide();
    }

    private void lowPass(float[] input, float[] output) {
        float alpha = 0.15f;
        for (int i = 0; i < 3; i++) {
            output[i] = output[i] + alpha * (input[i] - output[i]);
        }
    }

    private String cardinal(float degrees) {
        String[] dirs = new String[]{"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        int index = Math.round(degrees / 45f) % 8;
        return dirs[index];
    }

    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        if (sensor.getType() != Sensor.TYPE_MAGNETIC_FIELD) return;
        boolean unreliable =
                accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE;
        if (unreliable != headingUnreliable) {
            headingUnreliable = unreliable;
            lastHeadingText = null; // force the chip text to refresh
            if (unreliable) {
                compassText.setText("Heading unreliable - figure-8");
                lastHeadingText = "Heading unreliable - figure-8";
            }
        }
    }

    // Amber status + dimmed blue dot when the last fresh fix ages out.
    private void checkStaleFix() {
        if (!hasLocation || lastFixTime <= 0) return;
        long age = System.currentTimeMillis() - lastFixTime;
        if (age > 30000) {
            locationStale = true;
            mapView.setLocationStale(true);
            setGpsStatus("\u25CF Last fix " + formatAge(lastFixTime),
                    Color.rgb(254, 243, 199), Color.rgb(146, 64, 14));
        }
    }

    // ---------- Lifecycle ----------

    protected void onResume() {
        super.onResume();
        try {
            if (sensorManager != null) {
                if (accelSensor != null) {
                    sensorManager.registerListener(this, accelSensor,
                            SensorManager.SENSOR_DELAY_UI);
                }
                if (magneticSensor != null) {
                    sensorManager.registerListener(this, magneticSensor,
                            SensorManager.SENSOR_DELAY_UI);
                }
            }
        } catch (Throwable ignored) {
            // Compass is a nicety; the map must still open.
        }
        try {
            if (hasLocationPermission()) {
                startLocationUpdates();
            }
        } catch (Throwable ignored) {
            // Same for location updates.
        }
        staleHandler.removeCallbacks(staleRunnable);
        staleHandler.postDelayed(staleRunnable, 15000);
    }

    protected void onPause() {
        staleHandler.removeCallbacks(staleRunnable);
        super.onPause();
        if (sensorManager != null) sensorManager.unregisterListener(this);
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (Exception e) {
                // ignore
            }
        }
    }

    // ---------- Go to coordinates ----------

    private void showGoDialog() {
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();
        card.addView(dialogHeader("\u2316", COLOR_CHIP_BG, COLOR_ACCENT,
                "Go to coordinates",
                "Paste lat, lon, a geo: link or a Google Maps link"));

        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextSize(15);
        input.setTextColor(COLOR_INK);
        input.setHint("22.3193, 114.1694");
        input.setHintTextColor(Color.rgb(148, 163, 184));
        input.setPadding(dp(14), dp(13), dp(14), dp(13));
        input.setBackground(roundedBg(Color.rgb(248, 250, 252), 14,
                Color.rgb(203, 213, 225)));
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        inputParams.topMargin = dp(16);
        card.addView(input, inputParams);

        Button save = makeDialogButton("\u2605  Save spot",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240), COLOR_INK,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        double[] ll = parseCoordinates(
                                input.getText().toString());
                        if (ll == null) {
                            toast("Could not read coordinates. "
                                    + "Try: 22.3193, 114.1694");
                            return;
                        }
                        dialog.dismiss();
                        promptSaveSpot(ll[0], ll[1], "Dropped pin");
                    }
                });
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        saveParams.topMargin = dp(16);
        card.addView(save, saveParams);

        Button cancel = makeDialogButton("Cancel",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240), COLOR_INK,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        Button show = makeDialogButton("Show on map",
                COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        double[] ll = parseCoordinates(
                                input.getText().toString());
                        if (ll == null) {
                            toast("Could not read coordinates. "
                                    + "Try: 22.3193, 114.1694");
                            return;
                        }
                        dialog.dismiss();
                        followMe = false;
                        updateRecenterButton();
                        mapView.setCenter(ll[0], ll[1]);
                        ensureCloseZoom();
                        toast(String.format(Locale.US, "%.6f, %.6f",
                                ll[0], ll[1]));
                    }
                });
        card.addView(dialogButtonRow(cancel, show));

        showDialog(dialog, card);
        input.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    // Accepts "lat, lon", "geo:lat,lon", and maps links carrying
    // q=lat,lon or @lat,lon. Returns null when nothing valid is found.
    private double[] parseCoordinates(String text) {
        if (text == null) return null;
        String num = "(-?\\d+(?:\\.\\d+)?)";
        String[] patterns = new String[]{
                "(?:q=|@|geo:)\\s*" + num + "\\s*,\\s*" + num,
                num + "\\s*,\\s*" + num};
        for (int i = 0; i < patterns.length; i++) {
            Matcher m = Pattern.compile(patterns[i]).matcher(text);
            if (m.find()) {
                try {
                    double lat = Double.parseDouble(m.group(1));
                    double lon = Double.parseDouble(m.group(2));
                    if (lat >= -90 && lat <= 90
                            && lon >= -180 && lon <= 180) {
                        return new double[]{lat, lon};
                    }
                    return null;
                } catch (NumberFormatException e) {
                    return null;
                }
            }
        }
        return null;
    }

    // ---------- Export / import spots (Storage Access Framework) ----------

    private void exportSpots() {
        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "compassmap-spots.json");
            startActivityForResult(intent, REQ_EXPORT_SPOTS);
        } catch (Exception e) {
            toast("No file app available for export.");
        }
    }

    private void importSpots() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, REQ_IMPORT_SPOTS);
        } catch (Exception e) {
            toast("No file app available for import.");
        }
    }

    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null
                || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQ_EXPORT_SPOTS) {
            writeSpotsExport(uri);
        } else if (requestCode == REQ_IMPORT_SPOTS) {
            readSpotsImport(uri);
        }
    }

    private void writeSpotsExport(Uri uri) {
        OutputStream out = null;
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < spots.size(); i++) {
                Spot spot = spots.get(i);
                JSONObject o = new JSONObject();
                o.put("name", spot.name);
                o.put("lat", spot.lat);
                o.put("lon", spot.lon);
                o.put("time", spot.time);
                arr.put(o);
            }
            out = getContentResolver().openOutputStream(uri);
            if (out == null) throw new Exception("no output stream");
            out.write(arr.toString().getBytes("UTF-8"));
            out.flush();
            toast("Exported " + spots.size() + " spot(s).");
        } catch (Exception e) {
            toast("Export failed.");
        } finally {
            if (out != null) {
                try { out.close(); } catch (Exception e) { }
            }
        }
    }

    private void readSpotsImport(Uri uri) {
        InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) throw new Exception("no input stream");
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
            JSONArray arr = new JSONArray(baos.toString("UTF-8"));
            int added = 0;
            int skipped = 0;
            for (int i = 0; i < arr.length(); i++) {
                try {
                    JSONObject o = arr.getJSONObject(i);
                    String name = o.optString("name", "Spot").trim();
                    if (name.length() == 0) name = "Spot";
                    if (name.length() > 40) name = name.substring(0, 40);
                    double lat = o.optDouble("lat", Double.NaN);
                    double lon = o.optDouble("lon", Double.NaN);
                    if (Double.isNaN(lat) || Double.isNaN(lon)
                            || lat < -90 || lat > 90
                            || lon < -180 || lon > 180) {
                        skipped++;
                        continue;
                    }
                    boolean duplicate = false;
                    for (int j = 0; j < spots.size(); j++) {
                        Spot existing = spots.get(j);
                        if (existing.name.equals(name)
                                && Math.abs(existing.lat - lat) < 1e-6
                                && Math.abs(existing.lon - lon) < 1e-6) {
                            duplicate = true;
                            break;
                        }
                    }
                    if (duplicate) {
                        skipped++;
                        continue;
                    }
                    spots.add(new Spot(name, lat, lon,
                            o.optLong("time", System.currentTimeMillis())));
                    added++;
                } catch (Exception e) {
                    skipped++;
                }
            }
            if (added > 0) {
                SpotStore.save(this, spots);
                refreshMapSpots();
            }
            toast("Imported " + added + " spot(s), skipped " + skipped + ".");
        } catch (Exception e) {
            toast("Import failed: not a spots file.");
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception e) { }
            }
        }
    }

    // ---------- Cache map tiles around a spot for offline use ----------

    private void cacheSpotArea(final Spot spot) {
        toast("Caching map area around " + spot.name + "...");
        mapView.cacheArea(spot.lat, spot.lon,
                new MapView.CacheCallback() {
                    public void onCacheDone(int done, int total, int failed) {
                        if (failed > 0) {
                            toast("Cached " + done + "/" + total
                                    + " tiles (" + failed + " failed).");
                        } else {
                            toast("Map area cached: " + done
                                    + " tiles for offline use.");
                        }
                    }
                });
    }
}
