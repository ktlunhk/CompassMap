package com.compassmap;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.Configuration;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Rect;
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
import android.util.TypedValue;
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
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Compass + GPS + map.
//  - Compass dial (accelerometer + magnetometer) top-right
//  - GPS blue dot on an OpenStreetMap map: drag to pan, pinch / double-tap
//    or +/- buttons to zoom, Recenter button to follow your location again
//  - Share current location, save spots (current place or long-press the
//    map), then show / share / delete them from the Spots list
// Plain Java, no AndroidX, no lambdas. minSdk 21, targetSdk 36
// v1.28: compass tools (true/magnetic north, accuracy dot +
// calibration guide, magnetic field strength, sunrise/sunset +
// sun marker, Qibla marker), altitude/speed always in detail line.
// v1.17: keep-screen-on guide toggle, About/privacy, adaptive
// location rates, stale-fix honesty, undo-delete, import fixes.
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
    private static final int ID_INFO = 10;
    private static final int ID_TOOLS = 11;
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
    private TextView guideDetailText;
    private Button guideCloseButton;
    private LinearLayout guideBar;
    private Button screenButton;
    private LinearLayout undoBar;
    private TextView undoText;
    private TextView statusPill;
    private TextView detailText;
    private TextView followChip;
    private Button recenterButton;
    private Button labelsButton;
    private FrameLayout rootView;
    // Overlay views/params kept for landscape re-layout (v1.21):
    // top card narrows, zoom card re-centres in the gap, chips may
    // wrap, and the map centre offsets into the visible gap.
    private LinearLayout topPanel;
    private LinearLayout bottomBar;
    private LinearLayout zoomCard;
    private LinearLayout chipRow;
    private LinearLayout chipRow2;
    private LinearLayout chipRow3;
    private Button helpButton;
    private Button infoButton;
    private FrameLayout.LayoutParams compassParams;
    private FrameLayout.LayoutParams topParams;
    private FrameLayout.LayoutParams zoomParams;
    private FrameLayout.LayoutParams undoParams;
    // 0 = all chips row 1; 1 = status row 2; 2 = Following+status
    // row 2; 3 = one chip per row (v1.23).
    private int chipWrapState = -1;
    private boolean compassRepositionPosted = false;
    private int lastHeadingTextLen = -1;
    private boolean layingOutOverlays = false;
    // Open dialogs, so rotation can re-apply width and re-clamp
    // position instead of leaving a landscape-width window clipped
    // in portrait (v1.21). Parallel lists: dialog + its content.
    private final ArrayList<Dialog> openDialogs =
            new ArrayList<Dialog>();
    private final ArrayList<View> openDialogContents =
            new ArrayList<View>();

    // Compass drag state.
    private float compassDragRawX = 0;
    private float compassDragRawY = 0;
    private float compassStartX = 0;
    private float compassStartY = 0;
    private boolean compassMoved = false;
    // True once the user has dragged the compass (or a saved
    // position was restored): rotation then reapplies the saved
    // fraction. False = default position, which is recomputed
    // per orientation so it never covers the zoom card (v1.22).
    private boolean compassUserPlaced = false;
    private float compassFracX = -1f;
    private float compassFracY = -1f;
    private long compassLastTap = 0;
    // Latest system-bar insets. The root is edge-to-edge, so its
    // full size includes area behind the status/navigation bars;
    // compass bounds must use the visible area inside these insets
    // or the dial can be dragged partly off the visible screen
    // (v1.19 fix for the bottom-boundary cut-off).
    private int barInsetLeft = 0;
    private int barInsetTop = 0;
    private int barInsetRight = 0;
    private int barInsetBottom = 0;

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
    private Sensor rotationSensor;

    private boolean hasLocation = false;
    private double curLat = 0;
    private double curLon = 0;
    private Location lastLocation = null;
    private boolean followMe = true;
    private boolean firstFix = true;
    private boolean askedEnableGps = false;
    private long lastFixTime = 0; // fresh fixes only, for stale detection
    private boolean locationStale = false;
    private boolean lastKnownOnly = false;
    private float lastFixAccuracy = 0;
    private boolean userInteractedWithMap = false;
    private boolean keepScreenOnWhileGuiding = true;
    // Adaptive location rates (battery): fast only while following /
    // guiding; network provider only until a good GPS fix arrives.
    private boolean locationUpdatesActive = false;
    private boolean currentFastRate = false;
    private boolean networkRegistered = false;
    private boolean hasGoodGpsFix = false;
    private long lastGpsFixTime = 0;
    private boolean lastParseSwapped = false;
    private Spot deletedSpot = null;
    private int deletedIndex = -1;
    private boolean deletedWasGuide = false;
    private boolean deletedWasSelected = false;
    private final Handler undoHandler = new Handler(Looper.getMainLooper());
    private final Runnable undoHideRunnable = new Runnable() {
        public void run() {
            hideUndoBar();
        }
    };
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
    private final float[] rotationMatrix = new float[9];
    private final float[] remappedMatrix = new float[9];
    private final float[] inclinationMatrix = new float[9];
    private final float[] orientationValues = new float[3];
    private boolean hasGravity = false;
    private boolean hasGeomagnetic = false;
    private float heading = 0;
    private boolean hasHeading = false;
    // Magnetic declination at the current location, so the compass and
    // guide directions use true north like the map and spot bearings.
    private float declination = 0;
    private double declinationLat = 0;
    private double declinationLon = 0;
    private boolean hasDeclinationPoint = false;
    private String lastHeadingText = null;
    private String lastGuideText = null;
    private boolean headingUnreliable = false;
    private boolean guideArrivedVibrated = false;

    // Compass tools (v1.28). Internal heading/bearings always stay
    // true-north; magnetic mode only changes what is displayed
    // (display = true - declination), so guide turn directions
    // and the map cone need no frame juggling.
    private boolean magneticNorth = false;
    private boolean sunMarkerOn = true;
    private boolean qiblaMarkerOn = false;
    // Sensor accuracy per source (SensorManager SENSOR_STATUS_*,
    // -1 = not reported yet) and the rotation-vector heading
    // accuracy estimate in radians (-1 = unknown).
    private int magneticAccuracy = -1;
    private int rotationAccuracy = -1;
    private float headingAccuracyRad = -1f;
    private float fieldStrengthUt = 0f;
    private boolean hasFieldStrength = false;
    // Live-updated rows while the tools / calibration dialog is
    // open; refreshed from the sensor handler when showing.
    private Dialog toolsDialog = null;
    private TextView toolsAccuracyText = null;
    private TextView toolsFieldText = null;
    private TextView toolsSunText = null;
    private TextView toolsDeclinationText = null;
    private TextView toolsQiblaSubText = null;
    private Dialog calibDialog = null;
    private TextView calibStatusText = null;
    private String lastToolsFieldText = null;
    private String lastCalibStatusText = null;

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
                window.setStatusBarColor(Color.TRANSPARENT);
                window.setNavigationBarColor(Color.TRANSPARENT);
            } catch (Throwable ignored) {
                // Bar colours are cosmetic; never block startup.
            }
        }

        final FrameLayout root = new FrameLayout(this);
        rootView = root;
        // Clean solid colour behind the status/navigation bars: the
        // map itself is inset inside the bars (v1.20), so no tiles or
        // labels draw under the system icons.
        root.setBackgroundColor(Color.rgb(248, 250, 252));

        mapView = new MapView(this);
        mapView.setMapListener(this);
        mapView.setContentDescription("Map. Drag to pan, pinch to zoom, "
                + "long-press to save a spot.");
        // MapListener only reports pans, so watch touches here (without
        // consuming them) to notice pinch / double-tap zoom as well:
        // a user who has already moved the map must not be yanked to
        // the first GPS fix.
        mapView.setOnTouchListener(new View.OnTouchListener() {
            private float downX = 0;
            private float downY = 0;
            private long lastTapUp = 0;
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    downX = event.getX();
                    downY = event.getY();
                } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
                    userInteractedWithMap = true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    if (dx * dx + dy * dy > dp(12) * dp(12)) {
                        userInteractedWithMap = true;
                    }
                } else if (action == MotionEvent.ACTION_UP) {
                    long now = System.currentTimeMillis();
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    if (dx * dx + dy * dy <= dp(12) * dp(12)) {
                        if (now - lastTapUp < 350) {
                            userInteractedWithMap = true; // double-tap zoom
                        }
                        lastTapUp = now;
                    }
                }
                return false; // MapView still handles the gesture
            }
        });
        // Map fills the visible area only: margins equal to the
        // system-bar insets are applied in the insets listener, so
        // tiles never draw behind the status/navigation bars.
        // All MapView geometry (projection, pan/pinch focal point,
        // long-press, pins, attribution) uses its own width/height
        // and local touch coordinates, so it stays correct at the
        // inset size.
        final FrameLayout.LayoutParams mapParams =
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT);
        root.addView(mapView, mapParams);

        // Top info card: floating, rounded, with a GPS status pill.
        topPanel = new LinearLayout(this);
        topPanel.setOrientation(LinearLayout.VERTICAL);
        topPanel.setBackground(roundedBg(COLOR_CARD, 18, COLOR_STROKE));
        topPanel.setElevation(dp(8));
        topPanel.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("Compass Map");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(COLOR_INK);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button goButton = new Button(this);
        goButton.setText("Go");
        goButton.setId(ID_GO);
        goButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        goButton.setAllCaps(false);
        goButton.setTypeface(Typeface.DEFAULT_BOLD);
        goButton.setTextColor(Color.WHITE);
        goButton.setPadding(0, 0, 0, 0);
        goButton.setStateListAnimator(null);
        goButton.setElevation(0);
        goButton.setBackground(buttonBg(COLOR_ACCENT, COLOR_ACCENT_DARK, 999));
        goButton.setOnClickListener(this);
        goButton.setContentDescription("Go to coordinates");
        goButton.setMinWidth(dp(48));
        goButton.setMinHeight(dp(48));
        LinearLayout.LayoutParams goParams =
                new LinearLayout.LayoutParams(dp(52), dp(48));
        goParams.rightMargin = dp(6);
        titleRow.addView(goButton, goParams);

        helpButton = new Button(this);
        helpButton.setText("?");
        helpButton.setId(ID_HELP);
        helpButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        helpButton.setAllCaps(false);
        helpButton.setTypeface(Typeface.DEFAULT_BOLD);
        helpButton.setTextColor(COLOR_MUTED);
        helpButton.setPadding(0, 0, 0, 0);
        helpButton.setStateListAnimator(null);
        helpButton.setElevation(0);
        helpButton.setBackground(buttonBg(Color.rgb(241, 245, 249),
                Color.rgb(226, 232, 240), 999));
        helpButton.setOnClickListener(this);
        helpButton.setContentDescription("Help, gestures and buttons");
        helpButton.setMinWidth(dp(48));
        helpButton.setMinHeight(dp(48));
        LinearLayout.LayoutParams helpParams =
                new LinearLayout.LayoutParams(dp(48), dp(48));
        helpParams.rightMargin = dp(6);
        titleRow.addView(helpButton, helpParams);

        infoButton = new Button(this);
        infoButton.setText("i");
        infoButton.setId(ID_INFO);
        infoButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        infoButton.setAllCaps(false);
        infoButton.setTypeface(Typeface.create("serif", Typeface.ITALIC));
        infoButton.setTextColor(COLOR_MUTED);
        infoButton.setPadding(0, 0, 0, 0);
        infoButton.setStateListAnimator(null);
        infoButton.setElevation(0);
        infoButton.setBackground(buttonBg(Color.rgb(241, 245, 249),
                Color.rgb(226, 232, 240), 999));
        infoButton.setOnClickListener(this);
        infoButton.setContentDescription("About and privacy");
        infoButton.setMinWidth(dp(48));
        infoButton.setMinHeight(dp(48));
        titleRow.addView(infoButton,
                new LinearLayout.LayoutParams(dp(48), dp(48)));

        statusPill = new TextView(this);
        statusPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusPill.setTypeface(Typeface.DEFAULT_BOLD);
        statusPill.setPadding(dp(9), dp(3), dp(9), dp(3));
        statusPill.setSingleLine(true);
        topPanel.addView(titleRow);
        setGpsStatus("\u25CF Searching",
                Color.rgb(254, 243, 199), Color.rgb(146, 64, 14));

        infoText = new TextView(this);
        infoText.setText("Waiting for GPS fix...");
        infoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        infoText.setTypeface(Typeface.MONOSPACE);
        infoText.setTextColor(COLOR_INK);
        infoText.setSingleLine(true);
        infoText.setEllipsize(TextUtils.TruncateAt.END);
        // Tap target (tap copies coordinates), text centred in
        // it. 24dp (v1.27; 32 in v1.26, 48 before): the user
        // picked the tightest row from a spacing mock. The
        // full-width row stays easy to hit.
        infoText.setMinHeight(dp(24));
        infoText.setGravity(Gravity.CENTER_VERTICAL);
        infoText.setContentDescription("Current coordinates. "
                + "Tap to copy.");
        infoText.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!hasLocation) {
                    toast("No location yet to copy.");
                    return;
                }
                copyToClipboard("Compass Map coordinates",
                        String.format(Locale.US, "%.6f, %.6f",
                                curLat, curLon));
                toast("Coordinates copied.");
            }
        });
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        infoParams.topMargin = dp(2);
        topPanel.addView(infoText, infoParams);

        detailText = new TextView(this);
        detailText.setText("Drag to explore, pinch to zoom. Long-press to save a spot.");
        detailText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        detailText.setTextColor(COLOR_MUTED);
        // One line always (v1.28): the accuracy/altitude/speed
        // readout must never wrap and grow the top card.
        detailText.setSingleLine(true);
        detailText.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        detailParams.topMargin = dp(2);
        topPanel.addView(detailText, detailParams);

        chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams chipRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        chipRowParams.topMargin = dp(9);

        compassText = makeChip("Heading --");
        compassText.setSingleLine(true);
        compassText.setEllipsize(TextUtils.TruncateAt.END);
        compassText.setMaxWidth(dp(150));
        chipRow.addView(compassText);
        followChip = makeChip("\u25CF Following");
        LinearLayout.LayoutParams followParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        followParams.leftMargin = dp(6);
        chipRow.addView(followChip, followParams);
        View chipSpacer = new View(this);
        chipRow.addView(chipSpacer, new LinearLayout.LayoutParams(
                0, dp(1), 1f));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.leftMargin = dp(6);
        chipRow.addView(statusPill, statusParams);
        topPanel.addView(chipRow, chipRowParams);
        // Second chip row, used only when the first would overflow
        // (narrow screen / large font): the status pill moves here
        // instead of being squeezed or clipped (v1.21).
        chipRow2 = new LinearLayout(this);
        chipRow2.setOrientation(LinearLayout.HORIZONTAL);
        chipRow2.setVisibility(View.GONE);
        LinearLayout.LayoutParams chipRow2Params =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        chipRow2Params.topMargin = dp(6);
        topPanel.addView(chipRow2, chipRow2Params);
        // Third chip row for the extreme case (narrow pane at
        // large font) where even heading + Following overflow
        // row 1 and Following + status overflow row 2 (v1.23).
        chipRow3 = new LinearLayout(this);
        chipRow3.setOrientation(LinearLayout.HORIZONTAL);
        chipRow3.setVisibility(View.GONE);
        LinearLayout.LayoutParams chipRow3Params =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        chipRow3Params.topMargin = dp(6);
        topPanel.addView(chipRow3, chipRow3Params);

        guideBar = new LinearLayout(this);
        guideBar.setOrientation(LinearLayout.HORIZONTAL);
        guideBar.setGravity(Gravity.CENTER_VERTICAL);
        guideBar.setBackground(roundedBg(Color.rgb(255, 247, 237), 12,
                Color.rgb(253, 186, 116)));
        guideBar.setPadding(dp(11), dp(4), dp(6), dp(4));
        guideBar.setVisibility(View.GONE);
        // Name and directions are separate lines (v1.22): a long
        // spot name ellipsizes on its own line and can no longer
        // push the distance / turn instruction off the end. The
        // stop control is a real 48dp button, not a trailing glyph.
        LinearLayout guideTexts = new LinearLayout(this);
        guideTexts.setOrientation(LinearLayout.VERTICAL);
        guideTexts.setGravity(Gravity.CENTER_VERTICAL);
        guideText = new TextView(this);
        guideText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        guideText.setTypeface(Typeface.DEFAULT_BOLD);
        guideText.setTextColor(Color.rgb(154, 52, 18));
        guideText.setSingleLine(true);
        guideText.setEllipsize(TextUtils.TruncateAt.END);
        guideTexts.addView(guideText, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        guideDetailText = new TextView(this);
        guideDetailText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        guideDetailText.setTypeface(Typeface.DEFAULT_BOLD);
        guideDetailText.setTextColor(Color.rgb(154, 52, 18));
        guideDetailText.setMaxLines(3);
        guideDetailText.setEllipsize(TextUtils.TruncateAt.END);
        guideTexts.addView(guideDetailText,
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
        guideTexts.setMinimumHeight(dp(48));
        guideTexts.setContentDescription("Guide directions. "
                + "Tap to stop guiding.");
        guideTexts.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                stopGuide();
            }
        });
        guideBar.addView(guideTexts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        screenButton = new Button(this);
        screenButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        screenButton.setAllCaps(false);
        screenButton.setTypeface(Typeface.DEFAULT_BOLD);
        screenButton.setPadding(dp(10), 0, dp(10), 0);
        screenButton.setStateListAnimator(null);
        screenButton.setElevation(0);
        screenButton.setMinHeight(dp(48));
        screenButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                keepScreenOnWhileGuiding = !keepScreenOnWhileGuiding;
                SharedPreferences prefs = getSharedPreferences(
                        "compassmap_ui", Context.MODE_PRIVATE);
                prefs.edit().putBoolean("keep_screen_on_guide",
                        keepScreenOnWhileGuiding).apply();
                updateScreenButton();
                applyKeepScreenOn();
                toast(keepScreenOnWhileGuiding
                        ? "Screen will stay on while guiding."
                        : "Screen can turn off while guiding.");
            }
        });
        LinearLayout.LayoutParams screenParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48));
        screenParams.leftMargin = dp(8);
        guideBar.addView(screenButton, screenParams);
        guideCloseButton = new Button(this);
        guideCloseButton.setText("\u2715");
        guideCloseButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        guideCloseButton.setAllCaps(false);
        guideCloseButton.setTypeface(Typeface.DEFAULT_BOLD);
        guideCloseButton.setTextColor(Color.rgb(154, 52, 18));
        guideCloseButton.setPadding(0, 0, 0, 0);
        guideCloseButton.setStateListAnimator(null);
        guideCloseButton.setElevation(0);
        guideCloseButton.setMinWidth(dp(48));
        guideCloseButton.setMinHeight(dp(48));
        guideCloseButton.setBackground(buttonBg(
                Color.rgb(255, 237, 213), Color.rgb(254, 215, 170), 999));
        guideCloseButton.setContentDescription("Stop guiding");
        guideCloseButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                stopGuide();
            }
        });
        LinearLayout.LayoutParams guideCloseParams =
                new LinearLayout.LayoutParams(dp(48), dp(48));
        guideCloseParams.leftMargin = dp(6);
        guideBar.addView(guideCloseButton, guideCloseParams);
        updateScreenButton();
        LinearLayout.LayoutParams guideParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        guideParams.topMargin = dp(10);
        topPanel.addView(guideBar, guideParams);

        topParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        topParams.gravity = Gravity.TOP;
        topParams.setMargins(dp(12), dp(12), dp(12), 0);
        root.addView(topPanel, topParams);

        // Zoom card on the right; the compass is separate so it can be
        // dragged anywhere on the map (double-tap it to reset position).
        zoomCard = new LinearLayout(this);
        zoomCard.setOrientation(LinearLayout.VERTICAL);
        zoomCard.setBackground(roundedBg(COLOR_CARD, 16, COLOR_STROKE));
        zoomCard.setElevation(dp(6));
        zoomCard.setPadding(0, dp(4), 0, dp(4));
        zoomCard.addView(makeZoomButton("+", ID_ZOOM_IN),
                new LinearLayout.LayoutParams(dp(60), dp(48)));
        View divider = new View(this);
        divider.setBackgroundColor(COLOR_STROKE);
        LinearLayout.LayoutParams dividerParams =
                new LinearLayout.LayoutParams(dp(38), dp(1));
        dividerParams.gravity = Gravity.CENTER_HORIZONTAL;
        zoomCard.addView(divider, dividerParams);
        zoomCard.addView(makeZoomButton("\u2212", ID_ZOOM_OUT),
                new LinearLayout.LayoutParams(dp(60), dp(48)));
        View divider2 = new View(this);
        divider2.setBackgroundColor(COLOR_STROKE);
        LinearLayout.LayoutParams divider2Params =
                new LinearLayout.LayoutParams(dp(38), dp(1));
        divider2Params.gravity = Gravity.CENTER_HORIZONTAL;
        zoomCard.addView(divider2, divider2Params);
        labelsButton = makeZoomButton("Aa", ID_LABELS);
        labelsButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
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

        zoomParams = new FrameLayout.LayoutParams(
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
        // Highest elevation of any overlay (top card 8, zoom 6,
        // bottom bar 10, undo pill 12): the compass must render
        // fully on top wherever it is dragged (v1.18).
        compassView.setElevation(dp(24));
        compassView.setContentDescription("Compass. Drag to move, "
                + "double-tap to reset position.");
        compassParams =
                new FrameLayout.LayoutParams(dp(108), dp(108));
        compassParams.gravity = Gravity.RIGHT | Gravity.CENTER_VERTICAL;
        compassParams.rightMargin = dp(12);
        compassParams.bottomMargin = dp(214);
        root.addView(compassView, compassParams);
        setupCompassDrag();
        restoreCompassPosition();

        // Bottom action bar: floating card, Center is the primary action.
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setBackground(roundedBg(COLOR_CARD, 20, COLOR_STROKE));
        bottomBar.setElevation(dp(10));
        bottomBar.setPadding(dp(8), dp(8), dp(8), dp(8));

        // Five actions since v1.28 (Tools added): single-space
        // labels so every button fits a 360dp portrait bar, and
        // makeButton ellipsizes instead of wrapping in narrow
        // split panes. Bar height is unchanged. v1.29: weights
        // rebalanced (Center 1.2, Share 1.1) with 13sp text and
        // tighter padding/margins after "Share" truncated to
        // "Sha..." on device in v1.28.
        recenterButton = makeButton("\u25CE Center", ID_RECENTER, true);
        bottomBar.addView(recenterButton, buttonParams(1.2f));
        bottomBar.addView(makeButton("\u2197 Share", ID_SHARE, false),
                buttonParams(1.1f));
        bottomBar.addView(makeButton("\u2605 Save", ID_SAVE, false),
                buttonParams(1.0f));
        bottomBar.addView(makeButton("\u2691 Spots", ID_SPOTS, false),
                buttonParams(1.0f));
        Button toolsButton = makeButton("\u2726 Tools", ID_TOOLS, false);
        toolsButton.setContentDescription("Compass tools: north mode, "
                + "accuracy, calibration, sun and Qibla");
        bottomBar.addView(toolsButton, buttonParams(1.0f));

        final FrameLayout.LayoutParams bottomParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        bottomParams.gravity = Gravity.BOTTOM;
        bottomParams.setMargins(dp(12), 0, dp(12), dp(12));
        root.addView(bottomBar, bottomParams);

        // Undo-delete pill, floating above the bottom bar for ~5 s.
        undoBar = new LinearLayout(this);
        undoBar.setOrientation(LinearLayout.HORIZONTAL);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        undoBar.setBackground(roundedBg(COLOR_INK, 999, 0));
        undoBar.setElevation(dp(12));
        undoBar.setPadding(dp(16), dp(4), dp(6), dp(4));
        undoBar.setVisibility(View.GONE);
        undoText = new TextView(this);
        undoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        undoText.setTextColor(Color.WHITE);
        undoText.setSingleLine(true);
        undoText.setEllipsize(TextUtils.TruncateAt.END);
        undoBar.addView(undoText, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button undoButton = new Button(this);
        undoButton.setText("Undo");
        undoButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        undoButton.setAllCaps(false);
        undoButton.setTypeface(Typeface.DEFAULT_BOLD);
        undoButton.setTextColor(Color.rgb(147, 197, 253));
        undoButton.setPadding(dp(14), 0, dp(14), 0);
        undoButton.setStateListAnimator(null);
        undoButton.setElevation(0);
        undoButton.setMinHeight(dp(48));
        undoButton.setBackground(buttonBg(Color.TRANSPARENT,
                Color.rgb(51, 65, 85), 999));
        undoButton.setContentDescription("Undo delete spot");
        undoButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                undoDeleteSpot();
            }
        });
        undoBar.addView(undoButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)));
        undoParams =
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT);
        undoParams.gravity = Gravity.BOTTOM;
        undoParams.setMargins(dp(12), 0, dp(12), dp(84));
        root.addView(undoBar, undoParams);

        // Compass added before bottom bar / undo pill: restack so
        // it is the topmost child as well as the highest elevation.
        bringCompassToFront();
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int left, int top,
                    int right, int bottom, int oldLeft, int oldTop,
                    int oldRight, int oldBottom) {
                clampCompassOnScreen();
                if (right - left != oldRight - oldLeft
                        || bottom - top != oldBottom - oldTop) {
                    layoutOverlays();
                }
            }
        });
        // Top card height changes (guide bar, chip wrap) move the
        // visible gap, so the map centre offset follows them.
        View.OnLayoutChangeListener gapListener =
                new View.OnLayoutChangeListener() {
                    public void onLayoutChange(View v, int left, int top,
                            int right, int bottom, int oldLeft,
                            int oldTop, int oldRight, int oldBottom) {
                        updateMapCenterOffset();
                    }
                };
        topPanel.addOnLayoutChangeListener(gapListener);
        bottomBar.addOnLayoutChangeListener(gapListener);

        setContentView(root);
        // Edge to edge (enforced from targetSdk 35): the window spans
        // the full screen, but the map is inset by the system-bar
        // insets so it stays inside the visible boundary, and the
        // floating cards keep their usual 12dp gap inside that area.
        root.setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
                    public WindowInsets onApplyWindowInsets(View v,
                            WindowInsets insets) {
                        int left;
                        int top;
                        int right;
                        int bottom;
                        if (Build.VERSION.SDK_INT >= 30) {
                            // Include the display cutout so map and
                            // cards never extend under a camera
                            // punch-hole in landscape (v1.21).
                            Insets bars = insets.getInsets(
                                    WindowInsets.Type.systemBars()
                                            | WindowInsets.Type
                                                    .displayCutout());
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
                        barInsetLeft = left;
                        barInsetTop = top;
                        barInsetRight = right;
                        barInsetBottom = bottom;
                        int newTop = dp(12) + top;
                        int newBottom = dp(12) + bottom;
                        int newLeft = dp(12) + left;
                        int newRight = dp(12) + right;
                        int newUndoBottom = dp(84) + bottom;
                        if (mapParams.leftMargin != left
                                || mapParams.topMargin != top
                                || mapParams.rightMargin != right
                                || mapParams.bottomMargin != bottom
                                || topParams.topMargin != newTop
                                || topParams.leftMargin != newLeft
                                || topParams.rightMargin != newRight
                                || bottomParams.bottomMargin != newBottom
                                || undoParams.bottomMargin != newUndoBottom
                                || zoomParams.rightMargin != newRight) {
                            mapParams.setMargins(left, top, right, bottom);
                            topParams.setMargins(newLeft, newTop,
                                    newRight, 0);
                            zoomParams.rightMargin = newRight;
                            bottomParams.setMargins(newLeft, 0,
                                    newRight, newBottom);
                            undoParams.setMargins(newLeft, 0,
                                    newRight, newUndoBottom);
                            root.requestLayout();
                        }
                        bringCompassToFront();
                        clampCompassOnScreen();
                        layoutOverlays();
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
        updateLabelsButton(); // show the % from the start, not just "Aa"
        keepScreenOnWhileGuiding = uiPrefs.getBoolean(
                "keep_screen_on_guide", true);
        updateScreenButton();
        // Compass tools toggles (v1.28).
        magneticNorth = uiPrefs.getBoolean("north_magnetic", false);
        sunMarkerOn = uiPrefs.getBoolean("sun_marker", true);
        qiblaMarkerOn = uiPrefs.getBoolean("qibla_marker", false);
        compassView.setMagneticNorth(magneticNorth);
        compassView.setContentDescription("Compass. Drag to move, "
                + "double-tap to reset position. "
                + (magneticNorth ? "Magnetic north." : "True north."));

        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            magneticSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            // Preferred heading source (v1.24): the fused rotation
            // vector is steadier than raw accel+magnetic and keeps
            // updating while the phone turns.
            rotationSensor = sensorManager.getDefaultSensor(
                    Sensor.TYPE_ROTATION_VECTOR);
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
        // Transparent bars (set in onCreate) pair with dark icons;
        // never light icons over a light / transparent bar.
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                getWindow().getDecorView().setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {
            // Cosmetic only.
        }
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


    // ---------- Landscape / short-height overlay layout (v1.21) ----------

    // Rotation is handled without recreation (configChanges), so
    // overlays and any open dialog must be re-laid-out by hand.
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (rootView != null) {
            rootView.post(new Runnable() {
                public void run() {
                    layoutOverlays();
                    repositionCompassAfterRotation();
                    relayoutOpenDialogs();
                }
            });
        }
    }

    // In landscape the full-width top card used to cover the zoom
    // card (+ / - / Aa untappable) and the map centre sat under
    // the top card. Fixes: the top card narrows to the left
    // (max 420dp, always leaving the zoom column clear), the
    // detail line hides to compact it, the zoom card centres in
    // the gap above the bottom bar, chips wrap if they would
    // overflow, and the map centre offsets into the visible gap.
    // Portrait layout is unchanged.
    private void layoutOverlays() {
        if (rootView == null || topPanel == null || zoomCard == null) {
            return;
        }
        int rootW = rootView.getWidth();
        int rootH = rootView.getHeight();
        if (rootW == 0 || rootH == 0 || layingOutOverlays) return;
        layingOutOverlays = true;
        try {
            boolean landscape = rootW > rootH;
            boolean shortHeight = rootH < dp(520);
            // Compact/narrow top card also in split-screen portrait
            // under 660dp tall (v1.23): at 360x560 guiding the
            // full-width card bottom (~273dp) covered the top of
            // the zoom + button. Detail line hides in compact
            // layouts (coordinates row is 24dp everywhere since
            // v1.27); at large
            // font in short layouts the coordinates row hides
            // entirely so the card cannot overlap the bottom bar
            // (800x360 at 1.3x guiding + wrapped chips did).
            boolean compactHeight = rootH < dp(660);
            boolean narrowTop = landscape || compactHeight;
            float fontScale = getResources().getConfiguration()
                    .fontScale;
            int topWidth = FrameLayout.LayoutParams.MATCH_PARENT;
            if (narrowTop) {
                // 92dp = zoom column 72dp + 12dp right margin +
                // 8dp real gap (v1.23; was 84dp = 0dp gap, and
                // the 200dp floor overlapped zoom below a 284dp
                // pane). No floor above the available width: the
                // card narrows instead of covering zoom.
                int avail = rootW - dp(92)
                        - barInsetLeft - barInsetRight;
                topWidth = Math.min(dp(420), avail);
                if (topWidth < dp(80)) topWidth = dp(80);
            }
            if (topParams.width != topWidth) {
                topParams.width = topWidth;
                topPanel.setLayoutParams(topParams);
            }
            int detailVis = narrowTop ? View.GONE : View.VISIBLE;
            if (detailText != null
                    && detailText.getVisibility() != detailVis) {
                detailText.setVisibility(detailVis);
            }
            if (infoText != null) {
                int infoVis = (shortHeight && fontScale > 1.15f)
                        ? View.GONE : View.VISIBLE;
                if (infoText.getVisibility() != infoVis) {
                    infoText.setVisibility(infoVis);
                }
                int infoMin = dp(24);
                if (infoText.getMinHeight() != infoMin) {
                    infoText.setMinHeight(infoMin);
                }
            }
            // Very narrow card: ?/i would squeeze the title to
            // nothing; Go stays. They return when there is room.
            int auxVis = (!narrowTop || topWidth >= dp(300))
                    ? View.VISIBLE : View.GONE;
            if (helpButton != null
                    && helpButton.getVisibility() != auxVis) {
                helpButton.setVisibility(auxVis);
            }
            if (infoButton != null
                    && infoButton.getVisibility() != auxVis) {
                infoButton.setVisibility(auxVis);
            }
            int zoomTop = shortHeight ? barInsetTop + dp(12) : dp(56);
            int zoomBottom = shortHeight
                    ? barInsetBottom + dp(88) : 0;
            if (zoomParams.topMargin != zoomTop
                    || zoomParams.bottomMargin != zoomBottom) {
                zoomParams.topMargin = zoomTop;
                zoomParams.bottomMargin = zoomBottom;
                zoomCard.setLayoutParams(zoomParams);
            }
            // Compass size (v1.23): 108dp normally and whenever
            // the free column between top card and zoom card fits
            // it; in short layouts with no such column (400x360
            // split pane) it shrinks to fit the strip below the
            // zoom card (60-84dp) instead of covering the guide
            // text / attribution / undo text. CompassView scales
            // its drawing to the view size.
            int compassSize = dp(108);
            if (landscape || shortHeight) {
                int topRight = barInsetLeft + dp(12)
                        + (narrowTop ? topWidth
                                : rootW - barInsetLeft
                                        - barInsetRight - dp(24));
                int zoomLeft = rootW - barInsetRight - dp(72);
                int usableColumn = (zoomLeft - dp(8))
                        - (topRight + dp(12));
                if (usableColumn < dp(108)) {
                    int zoomH = dp(158);
                    int availH = rootH - zoomTop - zoomBottom;
                    int zoomY = zoomTop
                            + Math.max(0, (availH - zoomH) / 2);
                    int bottomTop = rootH - barInsetBottom
                            - dp(76);
                    int fit = bottomTop - (zoomY + zoomH) - dp(8);
                    compassSize = Math.max(dp(60),
                            Math.min(dp(84), fit));
                }
            }
            if (compassParams != null
                    && compassParams.width != compassSize) {
                compassParams.width = compassSize;
                compassParams.height = compassSize;
                compassView.setLayoutParams(compassParams);
            }
            // Short height: the undo pill stops clear of the
            // zoom column and of a shrunk compass parked under
            // it, so Undo stays tappable.
            if (undoParams != null) {
                int undoRight = dp(12) + barInsetRight
                        + (shortHeight ? compassSize + dp(12) : 0);
                // Short layouts also cap the pill width (anchored
                // left) so a compass parked in the free column
                // or under the zoom card never covers the undo
                // text / button (v1.23).
                int undoWidth = shortHeight
                        ? Math.min(dp(420), rootW - dp(12)
                                - barInsetLeft - undoRight)
                        : FrameLayout.LayoutParams.MATCH_PARENT;
                if (undoParams.rightMargin != undoRight
                        || undoParams.width != undoWidth) {
                    undoParams.rightMargin = undoRight;
                    undoParams.width = undoWidth;
                    undoParams.gravity = Gravity.BOTTOM
                            | Gravity.LEFT;
                    undoBar.setLayoutParams(undoParams);
                }
            }
            updateChipWrap(rootW, landscape);
        } finally {
            layingOutOverlays = false;
        }
        updateMapCenterOffset();
        // Top-card height may have changed (guide bar, chip
        // wrap, compact mode): a default (not user-dragged)
        // compass follows the actual card bottom (v1.23).
        postRepositionDefaultCompass();
    }

    // Heading + Following + status pill, measured with the
    // actual current texts. Wrap states (v1.23): 0 all on row 1,
    // 1 status to row 2, 2 Following+status to row 2 (heading
    // alone on row 1, for narrow panes at large font where
    // heading + Following alone overflowed), 3 one chip per row.
    private void updateChipWrap(int rootW, boolean landscape) {
        if (chipRow == null || chipRow2 == null
                || chipRow3 == null || statusPill == null) {
            return;
        }
        float cardW;
        if (topParams != null && topParams.width > 0) {
            cardW = topParams.width;
        } else {
            cardW = rootW - barInsetLeft - barInsetRight - dp(24);
        }
        float innerW = cardW - dp(32); // card padding
        float headingW = Math.min(dp(150),
                chipTextWidth(compassText) + dp(20));
        float followW = chipTextWidth(followChip) + dp(20);
        float statusW = chipTextWidth(statusPill) + dp(18);
        int state;
        if (headingW + dp(6) + followW + dp(6) + statusW
                + dp(6) <= innerW) {
            state = 0;
        } else if (headingW + dp(6) + followW + dp(6) <= innerW) {
            state = 1;
        } else if (followW + dp(6) + statusW <= innerW) {
            state = 2;
        } else {
            state = 3;
        }
        if (state == chipWrapState) return;
        chipWrapState = state;
        removeChip(compassText);
        removeChip(followChip);
        removeChip(statusPill);
        if (state == 0) {
            addChip(chipRow, compassText, false);
            addChip(chipRow, followChip, true);
            addChip(chipRow, statusPill, true);
        } else if (state == 1) {
            addChip(chipRow, compassText, false);
            addChip(chipRow, followChip, true);
            addChip(chipRow2, statusPill, false);
        } else if (state == 2) {
            addChip(chipRow, compassText, false);
            addChip(chipRow2, followChip, false);
            addChip(chipRow2, statusPill, true);
        } else {
            addChip(chipRow, compassText, false);
            addChip(chipRow2, followChip, false);
            addChip(chipRow3, statusPill, false);
        }
        chipRow2.setVisibility(state >= 1
                ? View.VISIBLE : View.GONE);
        chipRow3.setVisibility(state >= 3
                ? View.VISIBLE : View.GONE);
    }

    private void removeChip(View chip) {
        if (chip != null && chip.getParent() instanceof LinearLayout) {
            ((LinearLayout) chip.getParent()).removeView(chip);
        }
    }

    private void addChip(LinearLayout row, View chip,
                         boolean leftMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        if (leftMargin) p.leftMargin = dp(6);
        row.addView(chip, p);
    }

    private float chipTextWidth(TextView chip) {
        if (chip == null || chip.getText() == null) return 0;
        return chip.getPaint().measureText(chip.getText().toString());
    }

    // Map centre offset from the actual card bottoms at any
    // height (v1.23; was short-height only, so a 360x600 pane
    // at 1.3x put the dot under the guide bar). Minimal offset:
    // 0 while the centre already sits in the visible gap with
    // 48dp clearance (tall portrait unchanged); otherwise move
    // just enough to clear the nearer card, or to the gap
    // middle when the gap is small. Applied regardless of
    // follow state so the map never jumps under a dragging
    // finger.
    private void updateMapCenterOffset() {
        if (mapView == null || topPanel == null || bottomBar == null) {
            return;
        }
        int mapH = mapView.getHeight();
        if (mapH == 0) return;
        int gapTop = topPanel.getBottom();
        int gapBottom = bottomBar.getTop();
        float offset = 0;
        if (gapTop > 0 && gapBottom > 0) {
            float centreRoot = barInsetTop + mapH / 2f;
            float desired;
            if (gapBottom - gapTop >= dp(96)) {
                desired = Math.max(gapTop + dp(48),
                        Math.min(gapBottom - dp(48), centreRoot));
            } else if (gapBottom > gapTop) {
                desired = (gapTop + gapBottom) / 2f;
            } else {
                // Cards overlap despite compact mode: park the
                // dot just above the bottom bar (least harm).
                desired = gapBottom - dp(48);
            }
            offset = desired - centreRoot;
            float maxOffset = mapH / 3f;
            if (offset > maxOffset) offset = maxOffset;
            if (offset < -maxOffset) offset = -maxOffset;
        }
        mapView.setCenterOffsetY(offset);
    }

    // If a previous run crashed and the crash screen could not be
    // shown then (background-start restrictions), show the saved
    // trace now so it can be screenshotted instead of lost.
    private void showSavedCrashIfAny() {
        try {
            final String trace =
                    CompassApp.getUnconsumedCrashTrace(this);
            if (trace == null || trace.length() == 0) return;
            CompassApp.clearSavedCrash(this);
            final Dialog dialog = createDialog();
            LinearLayout card = dialogCard();
            card.addView(dialogHeader("\u26A0",
                    Color.rgb(254, 226, 226), Color.rgb(153, 27, 27),
                    "Compass Map stopped last time",
                    "Please screenshot this, or tap Copy and send the text."));
            TextView traceView = new TextView(this);
            traceView.setText(trace);
            traceView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            traceView.setTypeface(Typeface.MONOSPACE);
            traceView.setTextColor(Color.rgb(51, 65, 85));
            traceView.setTextIsSelectable(true);
            traceView.setPadding(dp(12), dp(12), dp(12), dp(12));
            traceView.setBackground(roundedBg(
                    Color.rgb(248, 250, 252), 14, COLOR_STROKE));
            ScrollView scroll = new ScrollView(this);
            keepOwnTouches(scroll);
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
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setTextColor(COLOR_ACCENT_DARK);
        chip.setBackground(roundedBg(COLOR_CHIP_BG, 999, 0));
        chip.setPadding(dp(10), dp(4), dp(10), dp(4));
        return chip;
    }

    private void setGpsStatus(String text, int bg, int fg) {
        if (statusPill == null) return;
        statusPill.setText(text);
        statusPill.setContentDescription("GPS status: " + text);
        statusPill.setTextColor(fg);
        statusPill.setBackground(roundedBg(bg, 999, 0));
        // A longer status text may now need the second chip row.
        if (rootView != null) {
            rootView.post(new Runnable() {
                public void run() {
                    layoutOverlays();
                }
            });
        }
    }

    private Button makeButton(String text, int id, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setId(id);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setAllCaps(false);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setPadding(dp(2), 0, dp(2), 0);
        // Default Button min width would distort the weight split
        // (v1.29 bottom-bar label fix).
        b.setMinWidth(0);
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
        b.setMinHeight(dp(48));
        // Never wrap to a second line in a narrow split pane
        // (v1.28, five bottom-bar buttons): ellipsize instead.
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setContentDescription(text.replaceAll("^[^A-Za-z]+", "").trim());
        b.setOnClickListener(this);
        return b;
    }

    private Button makeZoomButton(String text, int id) {
        Button b = new Button(this);
        b.setText(text);
        b.setId(id);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        b.setAllCaps(false);
        b.setTextColor(COLOR_INK);
        b.setPadding(0, 0, 0, 0);
        b.setStateListAnimator(null);
        b.setElevation(0);
        b.setBackground(buttonBg(Color.TRANSPARENT,
                Color.rgb(238, 242, 247), 12));
        b.setMinWidth(dp(48));
        b.setMinHeight(dp(48));
        if (id == ID_ZOOM_IN) b.setContentDescription("Zoom in");
        else if (id == ID_ZOOM_OUT) b.setContentDescription("Zoom out");
        else if (id == ID_LABELS) {
            b.setContentDescription("Map label size. Tap to change, "
                    + "long-press to reset to 160 percent.");
        }
        b.setOnClickListener(this);
        return b;
    }

    private LinearLayout.LayoutParams buttonParams(float weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, dp(48), weight);
        params.setMargins(dp(2), 0, dp(2), 0);
        return params;
    }

    public void onClick(View v) {
        int id = v.getId();
        if (id == ID_RECENTER) {
            recenter();
        } else if (id == ID_ZOOM_IN) {
            userInteractedWithMap = true;
            mapView.zoomBy(1.0);
        } else if (id == ID_ZOOM_OUT) {
            userInteractedWithMap = true;
            mapView.zoomBy(-1.0);
        } else if (id == ID_SHARE) {
            if (hasLocation) {
                confirmIfStale("Share", new Runnable() {
                    public void run() {
                        shareLocation("My location", curLat, curLon, true);
                    }
                });
            } else {
                toast("No GPS fix yet, cannot share location.");
            }
        } else if (id == ID_SAVE) {
            if (hasLocation) {
                confirmIfStale("Save", new Runnable() {
                    public void run() {
                        promptSaveSpot(curLat, curLon, defaultSpotName());
                    }
                });
            } else {
                toast("No GPS fix yet. Long-press the map to save a spot there.");
            }
        } else if (id == ID_SPOTS) {
            showSpotsList();
        } else if (id == ID_TOOLS) {
            showToolsDialog();
        } else if (id == ID_HELP) {
            showHelpDialog();
        } else if (id == ID_INFO) {
            showAboutDialog();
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
            labelsButton.setContentDescription("Map label size "
                    + Math.round(LABEL_SCALES[labelScaleIndex] * 100)
                    + " percent. Tap to change, long-press to reset.");
        }
    }

    private void recenter() {
        if (!hasLocationPermission() && Build.VERSION.SDK_INT >= 23) {
            try {
                requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION},
                        REQ_LOCATION);
            } catch (Throwable ignored) {
                toast("Location permission is off for Compass Map.");
            }
            return;
        }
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
        refreshLocationRate();
        if (rootView != null) {
            rootView.post(new Runnable() {
                public void run() {
                    layoutOverlays();
                }
            });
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
                    compassView.setElevation(dp(28));
                    compassView.setScaleX(1.05f);
                    compassView.setScaleY(1.05f);
                    return true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    float dx = event.getRawX() - compassDragRawX;
                    float dy = event.getRawY() - compassDragRawY;
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                        compassMoved = true;
                        compassUserPlaced = true;
                    }
                    if (compassMoved && rootView != null) {
                        // Drag lift scales the dial to 1.05 about its
                        // centre; keep even the scaled dial fully
                        // inside the visible bounds (inside the
                        // system bars), never half off an edge.
                        float insetX = compassView.getWidth() * 0.025f;
                        float insetY = compassView.getHeight() * 0.025f;
                        float newX = compassStartX + dx;
                        float newY = compassStartY + dy;
                        float minX = compassMinX() + insetX;
                        float maxX = compassMaxX() - insetX;
                        float minY = compassMinY() + insetY;
                        float maxY = compassMaxY() - insetY;
                        if (newX < minX) newX = minX;
                        if (newX > maxX) newX = maxX;
                        if (newY < minY) newY = minY;
                        if (newY > maxY) newY = maxY;
                        compassView.setX(newX);
                        compassView.setY(newY);
                    }
                    return true;
                } else if (action == MotionEvent.ACTION_UP
                        || action == MotionEvent.ACTION_CANCEL) {
                    compassView.setScaleX(1.0f);
                    compassView.setScaleY(1.0f);
                    bringCompassToFront();
                    clampCompassOnScreen();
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

    // The compass is always the topmost overlay: highest elevation
    // plus last in the root's child order, re-asserted whenever
    // another overlay is shown or layout/insets change (v1.18).
    private void bringCompassToFront() {
        if (compassView == null) return;
        compassView.setElevation(dp(24));
        compassView.bringToFront();
    }

    // Visible bounds for the compass: root size minus system-bar
    // insets. Overlap over the cards is fine; cut off by a screen
    // edge or hidden behind a system bar is not.
    private float compassMinX() {
        return barInsetLeft;
    }

    private float compassMinY() {
        return barInsetTop;
    }

    private float compassMaxX() {
        float size = compassParams != null
                ? compassParams.width : compassView.getWidth();
        return rootView.getWidth() - barInsetRight - size;
    }

    private float compassMaxY() {
        float size = compassParams != null
                ? compassParams.height : compassView.getHeight();
        return rootView.getHeight() - barInsetBottom - size;
    }

    // Keep the whole dial visible (rotation, restore, insets).
    private void clampCompassOnScreen() {
        if (rootView == null || compassView == null) return;
        float minX = compassMinX();
        float minY = compassMinY();
        float maxX = compassMaxX();
        float maxY = compassMaxY();
        if (maxX < minX || maxY < minY) return;
        float x = compassView.getX();
        float y = compassView.getY();
        if (x < minX) x = minX;
        if (x > maxX) x = maxX;
        if (y < minY) y = minY;
        if (y > maxY) y = maxY;
        if (x != compassView.getX()) compassView.setX(x);
        if (y != compassView.getY()) compassView.setY(y);
    }

    // Returns the x the compass will end at (after any edge snap).
    private float snapCompassToEdge() {
        if (rootView == null) return compassView.getX();
        float minX = compassMinX();
        float maxX = compassMaxX();
        float x = compassView.getX();
        float target = -1;
        if (x < minX + dp(40)) {
            target = minX + dp(12);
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
        float minX = compassMinX();
        float minY = compassMinY();
        float rangeX = compassMaxX() - minX;
        float rangeY = compassMaxY() - minY;
        if (rangeX <= 0 || rangeY <= 0) return;
        float fx = (x - minX) / rangeX;
        float fy = (y - minY) / rangeY;
        if (fx < 0) fx = 0;
        if (fx > 1) fx = 1;
        if (fy < 0) fy = 0;
        if (fy > 1) fy = 1;
        compassFracX = fx;
        compassFracY = fy;
        compassUserPlaced = true;
        SharedPreferences prefs =
                getSharedPreferences("compassmap_ui", Context.MODE_PRIVATE);
        prefs.edit()
                .putFloat("compass_x_frac", fx)
                .putFloat("compass_y_frac", fy)
                .apply();
    }

    private void restoreCompassPosition() {
        if (rootView == null) return;
        rootView.post(new Runnable() {
            public void run() {
                layoutOverlays();
                // Post again so defaultCompassXY reads laid-out
                // card bounds, not stale pre-layout values.
                rootView.post(new Runnable() {
                    public void run() {
                        restoreCompassPositionNow();
                    }
                });
            }
        });
    }

    private void restoreCompassPositionNow() {
        if (rootView == null) return;
        layoutOverlays();
        SharedPreferences prefs = getSharedPreferences(
                "compassmap_ui", Context.MODE_PRIVATE);
        float fx = prefs.getFloat("compass_x_frac", -1f);
        float fy = prefs.getFloat("compass_y_frac", -1f);
        if (fx < 0 || fy < 0) {
            // No saved position: default scored against the
            // actual card bounds (v1.23).
            float[] def = defaultCompassXY();
            compassView.setX(def[0]);
            compassView.setY(def[1]);
            clampCompassOnScreen();
            bringCompassToFront();
            return;
        }
        compassUserPlaced = true;
        compassFracX = Math.min(1f, fx);
        compassFracY = Math.min(1f, fy);
        applyCompassFraction();
    }

    private void applyCompassFraction() {
        float minX = compassMinX();
        float minY = compassMinY();
        float rangeX = compassMaxX() - minX;
        float rangeY = compassMaxY() - minY;
        if (rangeX <= 0 || rangeY <= 0) return;
        compassView.setX(minX + compassFracX * rangeX);
        compassView.setY(minY + compassFracY * rangeY);
        clampCompassOnScreen();
        bringCompassToFront();
    }

    // Rotation: a user-dragged compass keeps its relative
    // (fraction) place; a default compass moves to the new
    // orientation's default instead of landing over the zoom
    // card or another control (v1.22).
    private void repositionCompassAfterRotation() {
        if (rootView == null || compassView == null) return;
        if (compassUserPlaced && compassFracX >= 0) {
            applyCompassFraction();
        } else if (!compassUserPlaced) {
            float[] def = defaultCompassXY();
            compassView.setX(def[0]);
            compassView.setY(def[1]);
            clampCompassOnScreen();
            bringCompassToFront();
        } else {
            clampCompassOnScreen();
        }
    }

    // Default compass position (v1.23): candidate positions
    // scored by overlap with the protected rects (top card,
    // zoom card, bottom bar, reserved undo pill, attribution
    // pill) using actual laid-out bounds, so the top card's
    // real height (guide bar +66dp, chip wrap +29dp) is always
    // accounted for. Preference point: right side above centre
    // in tall portrait; the free column in landscape/short
    // layouts when it fits, else below the zoom card. A
    // user-dragged compass is never moved by this.
    private float[] defaultCompassXY() {
        float size = compassParams != null
                ? compassParams.width : dp(108);
        int rootW = rootView.getWidth();
        int rootH = rootView.getHeight();
        boolean shortLayout = rootW > rootH || rootH < dp(520);
        float leftX = compassMinX() + dp(12);
        float rightX = compassMaxX() - dp(12);
        float topBottom = topPanel != null
                && topPanel.getBottom() > 0
                ? topPanel.getBottom() : barInsetTop + dp(195);
        float topRight = topPanel != null && topPanel.getRight() > 0
                ? topPanel.getRight()
                : rootW - barInsetRight - dp(12);
        float zoomLeft = zoomCard != null && zoomCard.getLeft() > 0
                ? zoomCard.getLeft()
                : rootW - barInsetRight - dp(72);
        float zoomBottom = zoomCard != null
                && zoomCard.getBottom() > 0
                ? zoomCard.getBottom() : rootH / 2f + dp(79);
        float bottomTop = bottomBar != null
                && bottomBar.getTop() > 0
                ? bottomBar.getTop()
                : rootH - barInsetBottom - dp(76);
        float gapCentreY = (topBottom + bottomTop) / 2f - size / 2f;
        float prefX;
        float prefY;
        if (!shortLayout) {
            prefX = rightX;
            prefY = (compassMinY() + compassMaxY()) / 2f - dp(107);
        } else if (topRight + dp(12) + size <= zoomLeft - dp(8)) {
            prefX = topRight + dp(12);
            prefY = gapCentreY;
        } else {
            prefX = rightX;
            prefY = zoomBottom + dp(4);
        }
        float[] candX = new float[]{prefX, rightX, leftX,
                topRight + dp(12), (leftX + rightX) / 2f};
        float[] candY = new float[]{prefY, topBottom + dp(8),
                zoomBottom + dp(2), zoomBottom + dp(4),
                bottomTop - size - dp(2),
                bottomTop - size - dp(4),
                gapCentreY, compassMinY() + dp(12)};
        // Protected rects: left, top, right, bottom, weight.
        // Blue-dot area at the (offset) map centre is protected
        // too: a default compass centred under the card would
        // otherwise sit on the dot while following.
        float mapH = rootH - barInsetTop - barInsetBottom;
        float centreRoot = barInsetTop + mapH / 2f;
        float dotY;
        if (bottomTop - topBottom >= dp(96)) {
            dotY = Math.max(topBottom + dp(48),
                    Math.min(bottomTop - dp(48), centreRoot));
        } else if (bottomTop > topBottom) {
            dotY = (topBottom + bottomTop) / 2f;
        } else {
            dotY = bottomTop - dp(48);
        }
        float dotX = rootW / 2f;
        float undoRight = undoBar != null && undoBar.getRight() > 0
                ? undoBar.getRight()
                : rootW - barInsetRight - dp(84);
        float mapBottom = rootH - barInsetBottom;
        float[][] prot = new float[][]{
                {topPanel != null ? topPanel.getLeft() : leftX,
                        topPanel != null ? topPanel.getTop()
                                : barInsetTop,
                        topRight, topBottom, 3f},
                {zoomLeft,
                        zoomCard != null ? zoomCard.getTop() : 0,
                        rootW - barInsetRight - dp(12),
                        zoomBottom, 3f},
                {barInsetLeft + dp(12), bottomTop,
                        rootW - barInsetRight - dp(12),
                        mapBottom - dp(12), 3f},
                {barInsetLeft + dp(12), mapBottom - dp(140),
                        undoRight, mapBottom - dp(84), 3f},
                {barInsetLeft + dp(12), mapBottom - dp(168),
                        barInsetLeft + dp(202), mapBottom - dp(80),
                        2f},
                {dotX - dp(48), dotY - dp(48),
                        dotX + dp(48), dotY + dp(48), 3f}};
        float density = getResources().getDisplayMetrics().density;
        float bestScore = Float.MAX_VALUE;
        float bestX = clampCompassX(prefX);
        float bestY = clampCompassY(prefY);
        for (int i = 0; i < candX.length; i++) {
            for (int j = 0; j < candY.length; j++) {
                float x = clampCompassX(candX[i]);
                float y = clampCompassY(candY[j]);
                float score = 0;
                for (int k = 0; k < prot.length; k++) {
                    float ox = Math.min(x + size, prot[k][2])
                            - Math.max(x, prot[k][0]);
                    float oy = Math.min(y + size, prot[k][3])
                            - Math.max(y, prot[k][1]);
                    if (ox > 0 && oy > 0) {
                        score += prot[k][4] * ox * oy
                                / (density * density);
                    }
                }
                score += 2f * (Math.abs(x - prefX)
                        + Math.abs(y - prefY)) / density;
                if (score < bestScore) {
                    bestScore = score;
                    bestX = x;
                    bestY = y;
                }
            }
        }
        return new float[]{bestX, bestY};
    }

    // Reposition a default (not user-dragged) compass after
    // the top card height changes: guide start/stop, chip
    // wrap, compact mode, rotation. Posted so laid-out bounds
    // are current; coalesced via the flag.
    private void postRepositionDefaultCompass() {
        if (rootView == null || compassUserPlaced
                || compassRepositionPosted) {
            return;
        }
        compassRepositionPosted = true;
        rootView.post(new Runnable() {
            public void run() {
                compassRepositionPosted = false;
                if (compassUserPlaced || rootView == null
                        || compassView == null
                        || rootView.getWidth() == 0) {
                    return;
                }
                float[] def = defaultCompassXY();
                compassView.setX(def[0]);
                compassView.setY(def[1]);
                clampCompassOnScreen();
                bringCompassToFront();
                updateMapCenterOffset();
            }
        });
    }

    private float clampCompassX(float x) {
        if (x < compassMinX()) x = compassMinX();
        if (x > compassMaxX()) x = compassMaxX();
        return x;
    }

    private float clampCompassY(float y) {
        if (y < compassMinY()) y = compassMinY();
        if (y > compassMaxY()) y = compassMaxY();
        return y;
    }

    private void resetCompassPosition() {
        if (rootView == null) return;
        compassUserPlaced = false;
        compassFracX = -1f;
        compassFracY = -1f;
        float[] def = defaultCompassXY();
        bringCompassToFront();
        compassView.animate().x(def[0]).y(def[1])
                .setDuration(220).start();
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
                "Tap Tools for true/magnetic north, compass "
                        + "accuracy and calibration, sunrise/sunset, "
                        + "and the sun / Qibla dial markers. The small "
                        + "dot on the dial is green when accuracy "
                        + "is high.",
                "In Spots, Export / Import backs up your saved spots.",
                "In Spots, Hide takes a pin off the map without "
                        + "deleting it; Show brings it back.",
                "Tap the coordinates at the top to copy them.",
                "While guiding, tap the orange bar or \u2715 to stop; "
                        + "Screen on/off keeps the display awake.",
                "Tap i for About and privacy."};
        for (int i = 0; i < lines.length; i++) {
            TextView line = new TextView(this);
            line.setText("\u2022  " + lines[i]);
            line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            line.setTextColor(COLOR_INK);
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lineParams.topMargin = dp(11);
            card.addView(line, lineParams);
        }
        Button about = makeDialogButton("About & privacy",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240),
                COLOR_INK, new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                        showAboutDialog();
                    }
                });
        Button close = makeDialogButton("Close",
                COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        card.addView(dialogButtonRow(about, close));
        showDialog(dialog, card);
    }

    // About / privacy (v1.17). The privacy page is committed in the
    // project repository; do not claim its public URL works until
    // GitHub Pages is enabled, so it is shown as plain text only.
    private void showAboutDialog() {
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();
        card.addView(dialogHeader("i", COLOR_CHIP_BG, COLOR_ACCENT,
                "Compass Map", "Version 1.30"));
        String[] lines = new String[]{
                "Your location stays on this device. Compass Map has "
                        + "no account and sends no location to us.",
                "Saved spots are stored only on this device, unless "
                        + "you export or share them yourself.",
                "Map tiles come from OpenStreetMap, so tile requests "
                        + "go to OpenStreetMap servers like any map app.",
                "Map data \u00A9 OpenStreetMap contributors.",
                "Privacy page: committed in the project repository. "
                        + "It will be at "
                        + "ktlunhk.github.io/CompassMap/privacy.html "
                        + "once GitHub Pages is enabled."};
        for (int i = 0; i < lines.length; i++) {
            TextView line = new TextView(this);
            line.setText(lines[i]);
            line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            line.setTextColor(COLOR_INK);
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lineParams.topMargin = dp(12);
            card.addView(line, lineParams);
        }
        LinearLayout emailRow = makeActionRow("\u2709", COLOR_CHIP_BG,
                COLOR_ACCENT, "ktlunhk@gmail.com",
                "Tap to copy, or use Email below", COLOR_INK);
        emailRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                copyToClipboard("Compass Map contact",
                        "ktlunhk@gmail.com");
                toast("Email address copied.");
            }
        });
        card.addView(emailRow);
        Button email = makeDialogButton("Email",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240),
                COLOR_INK, new View.OnClickListener() {
                    public void onClick(View v) {
                        try {
                            Intent intent = new Intent(Intent.ACTION_SENDTO,
                                    Uri.parse("mailto:ktlunhk@gmail.com"));
                            intent.putExtra(Intent.EXTRA_SUBJECT,
                                    "Compass Map 1.30");
                            startActivity(intent);
                        } catch (Exception e) {
                            copyToClipboard("Compass Map contact",
                                    "ktlunhk@gmail.com");
                            toast("No email app found. Address copied.");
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
        card.addView(dialogButtonRow(email, close));
        showDialog(dialog, card);
    }

    // ---------- Compass tools (v1.28) ----------

    // Sun (yellow) and Qibla (green) rim markers. Bearings are
    // computed true, then converted to the displayed north
    // frame, so in magnetic mode they shift with the dial by
    // the declination and still point the right way relative
    // to the phone. Hidden until a location is known.
    private void refreshSunQiblaMarkers() {
        if (compassView == null) return;
        if (!hasLocation) {
            compassView.setSunBearing(0, false);
            compassView.setQiblaBearing(0, false);
            return;
        }
        double sunAz = SunCalc.sunAzimuth(curLat, curLon,
                System.currentTimeMillis());
        compassView.setSunBearing(displayBearing((float) sunAz),
                sunMarkerOn);
        compassView.setQiblaBearing(displayBearing(qiblaBearingTrue()),
                qiblaMarkerOn);
    }

    private float qiblaBearingTrue() {
        // Kaaba, Mecca.
        return bearingDegrees(curLat, curLon, 21.4225, 39.8262);
    }

    private void setMagneticNorth(boolean magnetic) {
        magneticNorth = magnetic;
        SharedPreferences prefs = getSharedPreferences(
                "compassmap_ui", Context.MODE_PRIVATE);
        prefs.edit().putBoolean("north_magnetic", magnetic).apply();
        compassView.setMagneticNorth(magnetic);
        compassView.setContentDescription("Compass. Drag to move, "
                + "double-tap to reset position. "
                + (magnetic ? "Magnetic north." : "True north."));
        lastHeadingText = null;
        updateHeadingDisplay();
        refreshSunQiblaMarkers();
        if (guideSpot >= 0) {
            lastGuideText = null;
            updateGuide();
        }
        updateToolsLiveRows();
    }

    private String declinationText() {
        if (!hasDeclinationPoint) {
            return "Declination unknown until the first GPS fix; "
                    + "both modes read the same until then.";
        }
        float abs = Math.abs(declination);
        if (abs < 0.05f) {
            return "Declination near 0\u00B0 here \u2014 both modes "
                    + "read the same.";
        }
        return String.format(Locale.US,
                "Declination %.1f\u00B0 %s here \u2014 magnetic "
                        + "reads %.1f\u00B0 %s than true.",
                abs, declination < 0 ? "W" : "E", abs,
                declination < 0 ? "higher" : "lower");
    }

    private String sunTimesText() {
        if (!hasLocation) return "Waiting for GPS fix";
        long[] times = SunCalc.sunriseSunset(curLat, curLon,
                System.currentTimeMillis(), TimeZone.getDefault());
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm",
                Locale.US);
        String rise = times[0] >= 0
                ? fmt.format(new Date(times[0])) : "\u2014";
        String set = times[1] >= 0
                ? fmt.format(new Date(times[1])) : "\u2014";
        if (times[0] < 0 && times[1] < 0) {
            return SunCalc.sunAltitude(curLat, curLon,
                    System.currentTimeMillis()) > 0
                    ? "Polar day \u2014 sun stays up"
                    : "Polar night \u2014 sun stays down";
        }
        return "Sunrise " + rise + " \u2022 Sunset " + set;
    }

    private boolean fieldInterference() {
        return hasFieldStrength
                && (fieldStrengthUt < 25f || fieldStrengthUt > 65f);
    }

    private String fieldText() {
        if (!hasFieldStrength) return "No magnetometer reading";
        return Math.round(fieldStrengthUt) + " \u00B5T"
                + (fieldInterference()
                        ? " \u2022 \u26A0 interference nearby"
                        : " \u2022 normal Earth field");
    }

    // Refresh live rows in the tools / calibration dialogs.
    // Called from sensor and location handlers; returns at once
    // when neither dialog is open, and only touches a TextView
    // when its text actually changed.
    private void updateToolsLiveRows() {
        boolean toolsOpen = toolsDialog != null
                && toolsDialog.isShowing();
        boolean calibOpen = calibDialog != null
                && calibDialog.isShowing();
        if (!toolsOpen && !calibOpen) return;
        int state = compassAccuracyState();
        if (toolsOpen) {
            if (toolsAccuracyText != null) {
                String hint = state >= 3
                        ? "High \u2014 reading should be trustworthy"
                        : accuracyLabel(state)
                                + " \u2014 tap to calibrate";
                if (!hint.equals(toolsAccuracyText.getText())) {
                    toolsAccuracyText.setText(hint);
                }
            }
            if (toolsFieldText != null) {
                String text = fieldText();
                if (!text.equals(lastToolsFieldText)) {
                    lastToolsFieldText = text;
                    toolsFieldText.setText(text);
                    toolsFieldText.setTextColor(fieldInterference()
                            ? Color.rgb(194, 65, 12) : COLOR_MUTED);
                }
            }
            if (toolsSunText != null) {
                String text = sunTimesText()
                        + " \u2022 yellow dot on dial";
                if (!text.equals(toolsSunText.getText())) {
                    toolsSunText.setText(text);
                }
            }
            if (toolsDeclinationText != null) {
                String text = declinationText();
                if (!text.equals(toolsDeclinationText.getText())) {
                    toolsDeclinationText.setText(text);
                }
            }
            if (toolsQiblaSubText != null) {
                String text = hasLocation
                        ? "Direction to Kaaba: "
                                + Math.round(displayBearing(
                                        qiblaBearingTrue()))
                                + "\u00B0"
                                + (magneticNorth ? "M" : "T")
                                + " \u2022 green dot on dial"
                        : "Waiting for GPS fix";
                if (!text.equals(toolsQiblaSubText.getText())) {
                    toolsQiblaSubText.setText(text);
                }
            }
        }
        if (calibOpen && calibStatusText != null) {
            String text = "Accuracy: " + accuracyLabel(state)
                    + " \u2022 Field: " + fieldText();
            if (!text.equals(lastCalibStatusText)) {
                lastCalibStatusText = text;
                calibStatusText.setText(text);
                calibStatusText.setTextColor(
                        state >= 3 && !fieldInterference()
                                ? Color.rgb(22, 101, 52)
                                : Color.rgb(194, 65, 12));
            }
        }
    }

    // Info row for the tools dialog: icon circle + title +
    // subtitle, with an optional right-hand view (toggle pill
    // or chevron). Title/subtitle refs go into refs[0]/refs[1]
    // when refs is non-null, for live updates.
    private LinearLayout makeToolsRow(String glyph, int iconBg,
                                      int iconFg, String title,
                                      String subtitle, View right,
                                      TextView[] refs) {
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
        // Title + right view on one line; subtitle spans the
        // full column width below, so on a 360dp phone (280dp
        // dialog) the sunset time / Qibla bearing are not
        // ellipsized away by the toggle pill.
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleView.setTypeface(
                Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setTextColor(COLOR_INK);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(titleView, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (right != null) titleRow.addView(right);
        column.addView(titleRow);
        TextView subView = new TextView(this);
        subView.setText(subtitle);
        subView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subView.setTextColor(COLOR_MUTED);
        subView.setMaxLines(2);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        column.addView(subView);
        row.addView(column, columnParams);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(9);
        row.setLayoutParams(rowParams);
        row.setFocusable(true);
        row.setContentDescription(title + ". " + subtitle);
        if (refs != null) {
            refs[0] = titleView;
            refs[1] = subView;
        }
        return row;
    }

    private TextView makeTogglePill(boolean on) {
        TextView pill = new TextView(this);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(14), dp(6), dp(14), dp(6));
        pill.setMinWidth(dp(56));
        styleTogglePill(pill, on);
        return pill;
    }

    private void styleTogglePill(TextView pill, boolean on) {
        pill.setText(on ? "On" : "Off");
        if (on) {
            pill.setTextColor(Color.WHITE);
            pill.setBackground(roundedBg(COLOR_ACCENT, 999, 0));
        } else {
            pill.setTextColor(COLOR_MUTED);
            pill.setBackground(roundedBg(
                    Color.rgb(226, 232, 240), 999, 0));
        }
    }

    private void styleNorthButton(Button button, boolean selected) {
        if (selected) {
            button.setTextColor(Color.WHITE);
            button.setBackground(buttonBg(
                    COLOR_ACCENT, COLOR_ACCENT_DARK, 11));
        } else {
            button.setTextColor(COLOR_MUTED);
            button.setBackground(buttonBg(Color.TRANSPARENT,
                    Color.rgb(226, 232, 240), 11));
        }
    }

    private void showToolsDialog() {
        final Dialog dialog = createDialog();
        toolsDialog = dialog;
        lastToolsFieldText = null;
        LinearLayout card = dialogCard();
        card.addView(dialogHeader("\u2726", COLOR_CHIP_BG, COLOR_ACCENT,
                "Compass tools",
                "North mode, accuracy, sun and Qibla"));

        // True / magnetic segmented control.
        LinearLayout northRow = new LinearLayout(this);
        northRow.setOrientation(LinearLayout.HORIZONTAL);
        northRow.setBackground(roundedBg(
                Color.rgb(238, 242, 247), 14, COLOR_STROKE));
        northRow.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams northParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        northParams.topMargin = dp(14);
        northRow.setLayoutParams(northParams);
        final Button trueButton = new Button(this);
        trueButton.setText("True north \u00B0T");
        final Button magneticButton = new Button(this);
        magneticButton.setText("Magnetic \u00B0M");
        Button[] northButtons = new Button[]{trueButton, magneticButton};
        for (int i = 0; i < northButtons.length; i++) {
            Button b = northButtons[i];
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            b.setAllCaps(false);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setPadding(dp(4), 0, dp(4), 0);
            b.setStateListAnimator(null);
            b.setElevation(0);
            b.setMinHeight(dp(44));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            if (i == 0) bp.rightMargin = dp(4);
            northRow.addView(b, bp);
        }
        styleNorthButton(trueButton, !magneticNorth);
        styleNorthButton(magneticButton, magneticNorth);
        trueButton.setContentDescription(
                "True north, matches the map");
        magneticButton.setContentDescription(
                "Magnetic north, matches a paper compass");
        trueButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setMagneticNorth(false);
                styleNorthButton(trueButton, true);
                styleNorthButton(magneticButton, false);
            }
        });
        magneticButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setMagneticNorth(true);
                styleNorthButton(trueButton, false);
                styleNorthButton(magneticButton, true);
            }
        });
        card.addView(northRow);

        toolsDeclinationText = new TextView(this);
        toolsDeclinationText.setText(declinationText());
        toolsDeclinationText.setTextSize(
                TypedValue.COMPLEX_UNIT_SP, 12.5f);
        toolsDeclinationText.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams declParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        declParams.topMargin = dp(7);
        declParams.leftMargin = dp(4);
        declParams.rightMargin = dp(4);
        card.addView(toolsDeclinationText, declParams);

        // Accuracy row: tap opens the calibration guide.
        TextView chevron = new TextView(this);
        chevron.setText("\u203A");
        chevron.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        chevron.setTextColor(Color.rgb(148, 163, 184));
        TextView[] accuracyRefs = new TextView[2];
        LinearLayout accuracyRow = makeToolsRow("\u25C9",
                COLOR_CHIP_BG, COLOR_ACCENT, "Compass accuracy",
                "", chevron, accuracyRefs);
        toolsAccuracyText = accuracyRefs[1];
        accuracyRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showCalibrationDialog();
            }
        });
        card.addView(accuracyRow);

        // Magnetic field strength (live).
        TextView[] fieldRefs = new TextView[2];
        card.addView(makeToolsRow("\u00B5T", COLOR_CHIP_BG,
                COLOR_ACCENT, "Magnetic field", "", null, fieldRefs));
        toolsFieldText = fieldRefs[1];

        // Sun marker toggle; subtitle carries sunrise/sunset.
        final TextView sunPill = makeTogglePill(sunMarkerOn);
        TextView[] sunRefs = new TextView[2];
        LinearLayout sunRow = makeToolsRow("\u2600",
                Color.rgb(254, 249, 195), Color.rgb(161, 98, 7),
                "Sun marker", "", sunPill, sunRefs);
        toolsSunText = sunRefs[1];
        sunRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sunMarkerOn = !sunMarkerOn;
                SharedPreferences prefs = getSharedPreferences(
                        "compassmap_ui", Context.MODE_PRIVATE);
                prefs.edit().putBoolean("sun_marker", sunMarkerOn)
                        .apply();
                styleTogglePill(sunPill, sunMarkerOn);
                refreshSunQiblaMarkers();
            }
        });
        card.addView(sunRow);

        // Qibla marker toggle.
        final TextView qiblaPill = makeTogglePill(qiblaMarkerOn);
        TextView[] qiblaRefs = new TextView[2];
        LinearLayout qiblaRow = makeToolsRow("\u25C6",
                Color.rgb(220, 252, 231), Color.rgb(22, 101, 52),
                "Qibla marker", "", qiblaPill, qiblaRefs);
        toolsQiblaSubText = qiblaRefs[1];
        qiblaRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                qiblaMarkerOn = !qiblaMarkerOn;
                SharedPreferences prefs = getSharedPreferences(
                        "compassmap_ui", Context.MODE_PRIVATE);
                prefs.edit().putBoolean("qibla_marker", qiblaMarkerOn)
                        .apply();
                styleTogglePill(qiblaPill, qiblaMarkerOn);
                refreshSunQiblaMarkers();
            }
        });
        card.addView(qiblaRow);

        Button calibrate = makeDialogButton("Calibrate",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240),
                COLOR_INK, new View.OnClickListener() {
                    public void onClick(View v) {
                        showCalibrationDialog();
                    }
                });
        Button close = makeDialogButton("Close",
                COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        card.addView(dialogButtonRow(calibrate, close));
        showDialog(dialog, card);
        updateToolsLiveRows();
    }

    // Calibration guide (v1.28): figure-8 instructions with the
    // live accuracy / field readout, so the user can watch it
    // improve. Opened only by the user, never auto-popped.
    private void showCalibrationDialog() {
        final Dialog dialog = createDialog();
        calibDialog = dialog;
        lastCalibStatusText = null;
        LinearLayout card = dialogCard();
        card.addView(dialogHeader("\u25C9", COLOR_CHIP_BG, COLOR_ACCENT,
                "Calibrate compass",
                "Figure-8 motion, away from metal"));

        TextView infinity = new TextView(this);
        infinity.setText("\u221E");
        infinity.setTextSize(TypedValue.COMPLEX_UNIT_SP, 64);
        infinity.setTypeface(Typeface.DEFAULT_BOLD);
        infinity.setTextColor(COLOR_ACCENT);
        infinity.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams infinityParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        infinityParams.topMargin = dp(6);
        card.addView(infinity, infinityParams);

        String[] lines = new String[]{
                "Hold the phone and wave it in a figure-8 (\u221E), "
                        + "turning it over as you go, a few times.",
                "Rotate it around every axis: tilt, roll and spin "
                        + "so each side faces up in turn.",
                "Keep away from metal, magnets, speakers and "
                        + "magnetic phone cases while you do it.",
                "Stop when the accuracy below reads High and the "
                        + "dot on the compass dial is green."};
        for (int i = 0; i < lines.length; i++) {
            TextView line = new TextView(this);
            line.setText("\u2022  " + lines[i]);
            line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            line.setTextColor(COLOR_INK);
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lineParams.topMargin = dp(11);
            card.addView(line, lineParams);
        }

        calibStatusText = new TextView(this);
        calibStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        calibStatusText.setTypeface(Typeface.DEFAULT_BOLD);
        calibStatusText.setGravity(Gravity.CENTER);
        calibStatusText.setPadding(dp(12), dp(10), dp(12), dp(10));
        calibStatusText.setBackground(roundedBg(
                Color.rgb(248, 250, 252), 14, COLOR_STROKE));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(16);
        card.addView(calibStatusText, statusParams);

        Button close = makeDialogButton("Done",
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
        updateToolsLiveRows();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void copyToClipboard(String label, String text) {
        try {
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) getSystemService(
                            Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(
                        android.content.ClipData.newPlainText(label, text));
            }
        } catch (Throwable ignored) {
            // Clipboard is a nicety, never a crash.
        }
    }

    private void updateScreenButton() {
        if (screenButton == null) return;
        if (keepScreenOnWhileGuiding) {
            screenButton.setText("Screen on");
            screenButton.setTextColor(Color.WHITE);
            screenButton.setBackground(buttonBg(
                    Color.rgb(234, 88, 12), Color.rgb(194, 65, 12), 999));
            screenButton.setContentDescription(
                    "Keep screen on while guiding: on. Tap to turn off.");
        } else {
            screenButton.setText("Screen off");
            screenButton.setTextColor(COLOR_MUTED);
            screenButton.setBackground(buttonBg(Color.WHITE,
                    Color.rgb(255, 237, 213), 999));
            screenButton.setContentDescription(
                    "Keep screen on while guiding: off. Tap to turn on.");
        }
    }

    private void applyKeepScreenOn() {
        try {
            if (guideSpot >= 0 && keepScreenOnWhileGuiding) {
                getWindow().addFlags(
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else {
                getWindow().clearFlags(
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        } catch (Throwable ignored) {
            // Never let a window flag stop guiding.
        }
    }

    // ---------- Map callbacks ----------

    public void onMapDragged() {
        userInteractedWithMap = true;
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
        showDialog(dialog, content, false);
    }

    // keyboard=true for dialogs with a text field: the soft-input
    // mode is set BEFORE show() so the window resizes around the
    // keyboard from the start instead of the footer ending up
    // behind it in landscape (v1.21).
    private void showDialog(final Dialog dialog, final View content,
                            boolean keyboard) {
        // Landscape / small-screen safety: keep the drag handle and
        // the final button row outside a height-capped ScrollView
        // holding everything between them, so buttons stay reachable
        // and sideways dragging has room (width capped at 420dp).
        if (content instanceof LinearLayout
                && content.getTag() == null) {
            LinearLayout card = (LinearLayout) content;
            if (card.getChildCount() >= 3) {
                card.setTag("scroll-wrapped");
                View footer = card.getChildAt(card.getChildCount() - 1);
                boolean footerIsButtons = footer instanceof Button
                        || footer instanceof LinearLayout;
                if (footerIsButtons) {
                    card.removeView(footer);
                    LinearLayout middle = new LinearLayout(this);
                    middle.setOrientation(LinearLayout.VERTICAL);
                    while (card.getChildCount() > 1) {
                        View child = card.getChildAt(1);
                        card.removeView(child);
                        middle.addView(child);
                    }
                    final View contentRef = content;
                    ScrollView scroll = new ScrollView(this) {
                        protected void onMeasure(int widthSpec,
                                                 int heightSpec) {
                            // Cap by the actually visible height
                            // (shrinks when the keyboard opens with
                            // ADJUST_RESIZE), reserving ~137dp for
                            // handle/header/footer/padding so the
                            // button row stays reachable (v1.21).
                            int displayH = windowHeightPx();
                            Rect visible = new Rect();
                            contentRef.getWindowVisibleDisplayFrame(
                                    visible);
                            int avail = displayH - barInsetTop
                                    - barInsetBottom;
                            if (visible.height() > 0
                                    && visible.height() < avail) {
                                avail = visible.height();
                            }
                            int maxH = avail - dp(137);
                            int oldCap = (int) (displayH * 0.8f)
                                    - dp(150);
                            if (maxH > oldCap) maxH = oldCap;
                            if (maxH < dp(48)) maxH = dp(48);
                            int capped = MeasureSpec.makeMeasureSpec(
                                    maxH, MeasureSpec.AT_MOST);
                            super.onMeasure(widthSpec, capped);
                        }
                    };
                    scroll.setVerticalScrollBarEnabled(false);
                    scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
                    scroll.addView(middle, new ScrollView.LayoutParams(
                            ScrollView.LayoutParams.MATCH_PARENT,
                            ScrollView.LayoutParams.WRAP_CONTENT));
                    card.addView(scroll, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));
                    card.addView(footer);
                }
            }
        }
        makeDialogDraggable(dialog, content);
        dialog.setContentView(content);
        if (keyboard && dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                            | WindowManager.LayoutParams
                                    .SOFT_INPUT_ADJUST_RESIZE);
        }
        // Track for rotation re-layout; untrack on dismiss.
        openDialogs.add(dialog);
        openDialogContents.add(content);
        dialog.setOnDismissListener(
                new DialogInterface.OnDismissListener() {
                    public void onDismiss(DialogInterface d) {
                        int i = openDialogs.indexOf(dialog);
                        if (i >= 0) {
                            openDialogs.remove(i);
                            openDialogContents.remove(i);
                        }
                    }
                });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(dialogWidth(),
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
        // Initial placement also respects asymmetric side
        // insets (v1.23 defensive), once content is laid out.
        content.post(new Runnable() {
            public void run() {
                clampDialogPosition(dialog, content,
                        content.getWidth());
            }
        });
    }

    // App-window size, not full display size, so dialogs fit
    // the split-screen pane they live in (v1.22 defensive).
    private int windowWidthPx() {
        if (rootView != null && rootView.getWidth() > 0) {
            return rootView.getWidth();
        }
        return getResources().getDisplayMetrics().widthPixels;
    }

    private int windowHeightPx() {
        if (rootView != null && rootView.getHeight() > 0) {
            return rootView.getHeight();
        }
        return getResources().getDisplayMetrics().heightPixels;
    }

    private int dialogWidth() {
        int screenW = windowWidthPx();
        int width = Math.min(screenW - dp(80), dp(420));
        if (width < dp(240)) width = Math.min(screenW - dp(24), dp(420));
        return width;
    }

    // After rotation, re-apply the width formula and clamp every
    // open dialog inside the visible bounds (v1.21). Posted so
    // the new insets/size are known; clamped again after layout
    // because the content height changes with the new width.
    private void relayoutOpenDialogs() {
        for (int i = 0; i < openDialogs.size(); i++) {
            final Dialog dialog = openDialogs.get(i);
            final View content = openDialogContents.get(i);
            if (dialog.getWindow() == null || !dialog.isShowing()) {
                continue;
            }
            dialog.getWindow().setLayout(dialogWidth(),
                    WindowManager.LayoutParams.WRAP_CONTENT);
            clampDialogPosition(dialog, content, dialogWidth());
            content.post(new Runnable() {
                public void run() {
                    clampDialogPosition(dialog, content,
                            content.getWidth());
                }
            });
        }
    }

    // Window x/y are offsets from screen centre; clamp them so
    // the whole dialog stays inside the visible area inside the
    // system bars / cutout, never behind them (v1.21).
    private void clampDialogPosition(Dialog dialog, View content,
                                     int contentWidth) {
        Window window = dialog.getWindow();
        if (window == null) return;
        int displayW = windowWidthPx();
        int displayH = windowHeightPx();
        int w = contentWidth > 0 ? contentWidth : dialogWidth();
        int h = content.getHeight();
        int maxX = Math.max(0,
                (displayW - barInsetLeft - barInsetRight - w) / 2);
        int maxY = Math.max(0,
                (displayH - barInsetTop - barInsetBottom - h) / 2);
        int shiftX = (barInsetLeft - barInsetRight) / 2;
        int shiftY = (barInsetTop - barInsetBottom) / 2;
        WindowManager.LayoutParams params = window.getAttributes();
        int x = params.x;
        int y = params.y;
        if (x < shiftX - maxX) x = shiftX - maxX;
        if (x > shiftX + maxX) x = shiftX + maxX;
        if (y < shiftY - maxY) y = shiftY - maxY;
        if (y > shiftY + maxY) y = shiftY + maxY;
        if (x != params.x || y != params.y) {
            params.x = x;
            params.y = y;
            window.setAttributes(params);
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
                        // Clamp inside the visible area (system
                        // bars / cutout subtracted), like the
                        // compass bounds (v1.21).
                        int displayW = windowWidthPx();
                        int displayH = windowHeightPx();
                        int maxX = Math.max(0, (displayW - barInsetLeft
                                - barInsetRight - content.getWidth()) / 2);
                        int maxY = Math.max(0, (displayH - barInsetTop
                                - barInsetBottom
                                - content.getHeight()) / 2);
                        int shiftX = (barInsetLeft - barInsetRight) / 2;
                        int shiftY = (barInsetTop - barInsetBottom) / 2;
                        int newX = Math.round(state[2] + dx);
                        int newY = Math.round(state[3] + dy);
                        if (newX < shiftX - maxX) newX = shiftX - maxX;
                        if (newX > shiftX + maxX) newX = shiftX + maxX;
                        if (newY < shiftY - maxY) newY = shiftY - maxY;
                        if (newY > shiftY + maxY) newY = shiftY + maxY;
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
                            params.x = (barInsetLeft
                                    - barInsetRight) / 2;
                            params.y = (barInsetTop
                                    - barInsetBottom) / 2;
                            window.setAttributes(params);
                            clampDialogPosition(dialog, content,
                                    content.getWidth());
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

    // A scrollable list inside a scrollable dialog must not let the
    // outer ScrollView steal its drags.
    private void keepOwnTouches(final ScrollView scroll) {
        scroll.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent event) {
                if (scroll.getParent() != null) {
                    scroll.getParent().requestDisallowInterceptTouchEvent(
                            true);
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
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(COLOR_INK);
        return title;
    }

    private TextView dialogSubtitle(String text) {
        TextView sub = new TextView(this);
        sub.setText(text);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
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
        icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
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
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        b.setAllCaps(false);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(fg);
        b.setPadding(dp(6), 0, dp(6), 0);
        b.setStateListAnimator(null);
        b.setElevation(0);
        b.setBackground(buttonBg(bg, pressed, 14));
        b.setMinHeight(dp(48));
        b.setContentDescription(text.replaceAll("^[^A-Za-z]+", "").trim());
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
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        titleView.setTypeface(
                Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setTextColor(titleColor);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        column.addView(titleView);
        if (subtitle != null) {
            TextView subView = new TextView(this);
            subView.setText(subtitle);
            subView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            subView.setTextColor(COLOR_MUTED);
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            column.addView(subView);
        }
        row.addView(column, columnParams);
        TextView chevron = new TextView(this);
        chevron.setText("\u203A");
        chevron.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        chevron.setTextColor(Color.rgb(148, 163, 184));
        row.addView(chevron);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(9);
        row.setLayoutParams(rowParams);
        row.setFocusable(true);
        row.setContentDescription(subtitle == null
                ? title : title + ". " + subtitle);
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
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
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
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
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
                        final String finalName = name;
                        Spot duplicate = findDuplicateSpot(name, lat, lon);
                        if (duplicate == null) {
                            dialog.dismiss();
                            doSaveSpot(finalName, lat, lon);
                        } else {
                            showDuplicateWarning(duplicate, finalName,
                                    lat, lon, dialog);
                        }
                    }
                });
        card.addView(dialogButtonRow(cancel, save));

        showDialog(dialog, card, true);
        input.requestFocus();
    }

    private void doSaveSpot(String name, double lat, double lon) {
        spots.add(new Spot(name, lat, lon, System.currentTimeMillis()));
        SpotStore.save(this, spots);
        selectedSpot = spots.size() - 1;
        refreshMapSpots();
        toast("Saved: " + name);
    }

    // A spot within 25 m whose name is the same or very similar.
    private Spot findDuplicateSpot(String name, double lat, double lon) {
        for (int i = 0; i < spots.size(); i++) {
            Spot existing = spots.get(i);
            if (distanceMetres(lat, lon, existing.lat, existing.lon) <= 25
                    && namesSimilar(name, existing.name)) {
                return existing;
            }
        }
        return null;
    }

    private boolean namesSimilar(String a, String b) {
        String na = a.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
        String nb = b.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
        if (na.length() == 0 || nb.length() == 0) return false;
        if (na.equals(nb)) return true;
        if (na.length() >= 3 && nb.length() >= 3
                && (na.indexOf(nb) >= 0 || nb.indexOf(na) >= 0)) {
            return true;
        }
        if (na.length() >= 4 && nb.length() >= 4
                && Math.abs(na.length() - nb.length()) <= 2) {
            // Small edit-distance check (names are short).
            int[][] d = new int[na.length() + 1][nb.length() + 1];
            for (int i = 0; i <= na.length(); i++) d[i][0] = i;
            for (int j = 0; j <= nb.length(); j++) d[0][j] = j;
            for (int i = 1; i <= na.length(); i++) {
                for (int j = 1; j <= nb.length(); j++) {
                    int cost = na.charAt(i - 1) == nb.charAt(j - 1) ? 0 : 1;
                    d[i][j] = Math.min(Math.min(d[i - 1][j] + 1,
                            d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
                }
            }
            return d[na.length()][nb.length()] <= 2;
        }
        return false;
    }

    private void showDuplicateWarning(Spot duplicate, final String name,
                                      final double lat, final double lon,
                                      final Dialog saveDialog) {
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();
        card.addView(dialogHeader("\u26A0",
                Color.rgb(254, 243, 199), Color.rgb(146, 64, 14),
                "Similar spot nearby",
                "\u201C" + duplicate.name + "\u201D is already saved "
                        + formatDistance(distanceMetres(lat, lon,
                                duplicate.lat, duplicate.lon))
                        + ". Save another one here?"));
        Button cancel = makeDialogButton("Cancel",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240),
                COLOR_INK, new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        Button saveAnyway = makeDialogButton("Save anyway",
                COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                        if (saveDialog != null) saveDialog.dismiss();
                        doSaveSpot(name, lat, lon);
                    }
                });
        card.addView(dialogButtonRow(cancel, saveAnyway));
        showDialog(dialog, card);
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
                        + "Tap a spot for options; Hide takes its pin "
                        + "off the map."));
        header.addView(titleColumn, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView countPill = makeChip(String.valueOf(spots.size()));
        header.addView(countPill);
        card.addView(header);

        final LinearLayout spotsList = new LinearLayout(this);
        spotsList.setOrientation(LinearLayout.VERTICAL);
        spotsList.setPadding(0, dp(4), 0, dp(2));
        final Button hideAllButton = makeDialogButton("Hide all",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240), COLOR_INK,
                null);
        hideAllButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (spots.isEmpty()) return;
                boolean anyVisible = false;
                for (int i = 0; i < spots.size(); i++) {
                    if (!spots.get(i).hidden) anyVisible = true;
                }
                for (int i = 0; i < spots.size(); i++) {
                    spots.get(i).hidden = anyVisible;
                }
                SpotStore.save(MainActivity.this, spots);
                refreshMapSpots();
                fillSpotsList(dialog, spotsList, hideAllButton);
            }
        });
        if (spots.isEmpty()) {
            hideAllButton.setEnabled(false);
            hideAllButton.setAlpha(0.45f);
        }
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
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams topRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        topRowParams.topMargin = dp(18);
        topRow.setLayoutParams(topRowParams);
        LinearLayout.LayoutParams exportParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        exportParams.rightMargin = dp(5);
        topRow.addView(exportButton, exportParams);
        LinearLayout.LayoutParams importParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        importParams.leftMargin = dp(5);
        importParams.rightMargin = dp(5);
        topRow.addView(importButton, importParams);
        LinearLayout.LayoutParams hideAllParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        hideAllParams.leftMargin = dp(5);
        topRow.addView(hideAllButton, hideAllParams);
        card.addView(topRow);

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
            emptySub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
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
                                confirmIfStale("Save", new Runnable() {
                                    public void run() {
                                        promptSaveSpot(curLat, curLon,
                                                defaultSpotName());
                                    }
                                });
                            } else {
                                toast("No GPS fix yet. Long-press the map "
                                        + "to save a spot there.");
                            }
                        }
                    });
            card.addView(dialogButtonRow(close, saveHere));
        } else {
            fillSpotsList(dialog, spotsList, hideAllButton);
            ScrollView scroll = new ScrollView(this);
            keepOwnTouches(scroll);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.addView(spotsList);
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

    // (Re)build the saved-spots rows (v1.30 hide/show). Rebuilding
    // in place keeps the dialog open; row heights do not change,
    // so the scroll position holds.
    private void fillSpotsList(final Dialog dialog,
                               final LinearLayout list,
                               final Button hideAllButton) {
        list.removeAllViews();
        boolean anyVisible = false;
        for (int i = 0; i < spots.size(); i++) {
            if (!spots.get(i).hidden) anyVisible = true;
        }
        hideAllButton.setText(anyVisible ? "Hide all" : "Show all");
        hideAllButton.setContentDescription(anyVisible
                ? "Hide all spot pins" : "Show all spot pins");
        hideAllButton.setEnabled(!spots.isEmpty());
        hideAllButton.setAlpha(spots.isEmpty() ? 0.45f : 1f);
        int[] order = spotOrderByDistance();
        for (int i = 0; i < order.length; i++) {
            final int index = order[i];
            final Spot spot = spots.get(index);
            String subtitle = String.format(Locale.US, "%.5f, %.5f",
                    spot.lat, spot.lon);
            if (spot.hidden) subtitle += "  \u2022  hidden";
            LinearLayout row = makeActionRow("\u2691",
                    spot.hidden ? Color.rgb(226, 232, 240)
                            : Color.rgb(254, 226, 226),
                    spot.hidden ? Color.rgb(100, 116, 139)
                            : Color.rgb(211, 47, 47),
                    spot.name, subtitle,
                    spot.hidden ? COLOR_MUTED : COLOR_INK);
            if (hasLocation) {
                // Distance pill before the Hide/Show pill.
                TextView dist = makeChip(formatDistanceShort(
                        distanceMetres(curLat, curLon, spot.lat, spot.lon)));
                LinearLayout.LayoutParams distParams =
                        new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT);
                distParams.rightMargin = dp(4);
                row.addView(dist, row.getChildCount() - 1, distParams);
            }
            Button toggle = new Button(this);
            toggle.setText(spot.hidden ? "Show" : "Hide");
            toggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            toggle.setAllCaps(false);
            toggle.setTypeface(Typeface.create("sans-serif-medium",
                    Typeface.NORMAL));
            toggle.setTextColor(spot.hidden ? COLOR_ACCENT_DARK
                    : COLOR_INK);
            toggle.setBackground(buttonBg(
                    spot.hidden ? COLOR_CHIP_BG
                            : Color.rgb(238, 242, 247),
                    Color.rgb(219, 228, 240), 999));
            toggle.setPadding(dp(11), dp(5), dp(11), dp(5));
            toggle.setMinWidth(0);
            toggle.setMinHeight(dp(34));
            toggle.setStateListAnimator(null);
            toggle.setElevation(0);
            toggle.setContentDescription((spot.hidden ? "Show " : "Hide ")
                    + spot.name + " pin");
            toggle.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    spot.hidden = !spot.hidden;
                    SpotStore.save(MainActivity.this, spots);
                    refreshMapSpots();
                    fillSpotsList(dialog, list, hideAllButton);
                }
            });
            LinearLayout.LayoutParams toggleParams =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            toggleParams.rightMargin = dp(2);
            row.addView(toggle, row.getChildCount() - 1, toggleParams);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    dialog.dismiss();
                    showSpotOptions(index);
                }
            });
            list.addView(row);
        }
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
        if (s.hidden) subtitle += "  \u2022  hidden";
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
                shareLocation(s.name, s.lat, s.lon, false);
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
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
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
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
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
        coordsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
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

        showDialog(dialog, card, true);
        input.requestFocus();
    }

    private void showSpotOnMap(int index) {
        Spot s = spots.get(index);
        selectedSpot = index;
        userInteractedWithMap = true;
        followMe = false;
        updateRecenterButton();
        mapView.setCenter(s.lat, s.lon);
        ensureCloseZoom();
        refreshMapSpots();
        toast(s.hidden ? s.name + " (hidden)" : s.name);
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
                        deletedSpot = s;
                        deletedIndex = index;
                        deletedWasGuide = guideSpot == index;
                        deletedWasSelected = selectedSpot == index;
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
                        showUndoBar("Deleted: " + s.name);
                    }
                });
        card.addView(dialogButtonRow(cancel, delete));
        showDialog(dialog, card);
    }

    private void showUndoBar(String text) {
        if (undoBar == null) {
            toast(text);
            return;
        }
        undoText.setText(text);
        undoBar.setVisibility(View.VISIBLE);
        if (mapView != null) mapView.setAttributionLifted(true);
        undoBar.bringToFront();
        bringCompassToFront();
        undoHandler.removeCallbacks(undoHideRunnable);
        undoHandler.postDelayed(undoHideRunnable, 5000);
    }

    private void hideUndoBar() {
        if (undoBar != null) undoBar.setVisibility(View.GONE);
        if (mapView != null) mapView.setAttributionLifted(false);
        deletedSpot = null;
        deletedIndex = -1;
        deletedWasGuide = false;
        deletedWasSelected = false;
    }

    private void undoDeleteSpot() {
        if (deletedSpot == null) {
            hideUndoBar();
            return;
        }
        Spot spot = deletedSpot;
        int index = deletedIndex;
        boolean wasGuide = deletedWasGuide;
        boolean wasSelected = deletedWasSelected;
        undoHandler.removeCallbacks(undoHideRunnable);
        hideUndoBar();
        if (index < 0) index = 0;
        if (index > spots.size()) index = spots.size();
        spots.add(index, spot);
        if (selectedSpot >= index) selectedSpot++;
        if (guideSpot >= index) guideSpot++;
        if (wasSelected) selectedSpot = index;
        if (wasGuide) {
            guideSpot = index;
            followMe = true;
            updateRecenterButton();
        }
        SpotStore.save(this, spots);
        refreshMapSpots();
        updateGuide();
        toast("Restored: " + spot.name);
    }

    private void refreshMapSpots() {
        mapView.setSpots(spots, selectedSpot);
    }

    // ---------- Guide to a spot ----------

    private void startGuide(final int index) {
        if (index < 0 || index >= spots.size()) return;
        if (hasLocation) {
            confirmIfStale("Guide", new Runnable() {
                public void run() {
                    startGuideConfirmed(index);
                }
            });
        } else {
            startGuideConfirmed(index);
        }
    }

    private void startGuideConfirmed(int index) {
        if (index < 0 || index >= spots.size()) return;
        guideArrivedVibrated = false;
        guideSpot = index;
        selectedSpot = index;
        followMe = true;
        updateRecenterButton();
        refreshMapSpots();
        updateGuide();
        refreshLocationRate();
        toast("Guiding to " + spots.get(index).name
                + ". Tap the orange bar to stop.");
    }

    private void stopGuide() {
        guideArrivedVibrated = false;
        guideSpot = -1;
        updateGuide(); // also clears FLAG_KEEP_SCREEN_ON
        refreshLocationRate();
        toast("Guide off.");
    }

    private void updateGuide() {
        if (guideSpot < 0 || guideSpot >= spots.size()) {
            guideSpot = -1;
            lastGuideText = null;
            if (guideBar != null
                    && guideBar.getVisibility() != View.GONE) {
                guideBar.setVisibility(View.GONE);
                postRepositionDefaultCompass();
            }
            bringCompassToFront();
            applyKeepScreenOn();
            compassView.setGuideBearing(0, false);
            mapView.setGuideTarget(0, 0, false);
            return;
        }
        Spot s = spots.get(guideSpot);
        mapView.setGuideTarget(s.lat, s.lon, true);
        if (guideBar != null
                && guideBar.getVisibility() != View.VISIBLE) {
            guideBar.setVisibility(View.VISIBLE);
            postRepositionDefaultCompass();
        }
        bringCompassToFront();
        applyKeepScreenOn();
        if (!hasLocation) {
            String waiting = "Guide: " + s.name + "|Waiting for GPS\u2026";
            if (!waiting.equals(lastGuideText)) {
                lastGuideText = waiting;
                guideText.setText("Guide: " + s.name);
                guideDetailText.setText("Waiting for GPS\u2026");
            }
            compassView.setGuideBearing(0, false);
            return;
        }
        double dist = distanceMetres(curLat, curLon, s.lat, s.lon);
        if (dist > 25) guideArrivedVibrated = false; // re-arm arrival
        float bearing = bearingDegrees(curLat, curLon, s.lat, s.lon);
        // Marker in the displayed north frame (v1.28): in
        // magnetic mode both marker and dial shift by the
        // declination, so the marker still sits at the spot's
        // direction relative to the phone and meets the top
        // index when you face the spot. Turn text below uses
        // true bearing - true heading, identical either way.
        compassView.setGuideBearing(displayBearing(bearing), true);
        String arrow = "\u2191";
        String turn = "";
        if (dist < 15) {
            turn = " \u00B7 you are there";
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
                turn = " \u00B7 straight";
            } else if (rel > 0) {
                turn = " \u00B7 right " + Math.round(rel) + "\u00B0";
            } else {
                turn = " \u00B7 left " + Math.round(-rel) + "\u00B0";
            }
        }
        // Short form + 3-line cap (v1.23): longest form
        // "arrow 12.3 km . 359degT . right 179deg . warn compass"
        // is ~43 chars, so the turn tail always fits. Bearing
        // number is in the displayed north frame (v1.28).
        String detail = arrow + " " + formatDistanceShort(dist)
                + " \u00B7 " + Math.round(displayBearing(bearing))
                + "\u00B0" + (magneticNorth ? "M" : "T") + turn
                + (headingUnreliable ? " \u00B7 \u26A0 compass" : "");
        String text = s.name + "|" + detail;
        if (!text.equals(lastGuideText)) {
            lastGuideText = text;
            guideText.setText(s.name);
            guideDetailText.setText(detail);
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

    private void shareLocation(String name, double lat, double lon,
                               boolean isCurrent) {
        String coords = String.format(Locale.US, "%.6f, %.6f", lat, lon);
        String link = String.format(Locale.US,
                "https://maps.google.com/?q=%.6f,%.6f", lat, lon);
        String text = name + "\n" + coords;
        if (isCurrent) {
            StringBuilder detail = new StringBuilder();
            if (lastFixAccuracy > 0) {
                detail.append("\u00B1").append(Math.round(lastFixAccuracy))
                        .append(" m");
            }
            if (detail.length() > 0) detail.append(", ");
            if (lastKnownOnly) detail.append("last known, ");
            detail.append(lastFixTime > 0
                    ? formatAge(lastFixTime) : "age unknown");
            text += " (" + detail.toString() + ")";
        }
        text += "\n" + link;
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

    private boolean isApproximateOnly() {
        if (Build.VERSION.SDK_INT < 23) return false;
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(
                        Manifest.permission.ACCESS_COARSE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED;
    }

    private void showPermissionDeniedDialog() {
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();
        card.addView(dialogHeader("\u25CE",
                Color.rgb(254, 226, 226), Color.rgb(153, 27, 27),
                "Location permission off",
                "Compass Map cannot show your position without it. "
                        + "The map, spots and Go still work. "
                        + "You can allow it in Settings."));
        Button cancel = makeDialogButton("Cancel",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240),
                COLOR_INK, new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        Button settings = makeDialogButton("Open Settings",
                COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                        try {
                            Intent intent = new Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + getPackageName()));
                            startActivity(intent);
                        } catch (Exception e) {
                            toast("Open Settings, Apps, Compass Map, "
                                    + "Permissions.");
                        }
                    }
                });
        card.addView(dialogButtonRow(cancel, settings));
        showDialog(dialog, card);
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
                showPermissionDeniedDialog();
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
        locationUpdatesActive = true;
        boolean fast = followMe || guideSpot >= 0;
        boolean wantNetwork = !hasGoodGpsFix
                || (lastGpsFixTime > 0
                        && System.currentTimeMillis() - lastGpsFixTime
                                > 60000);
        registerLocationProviders(fast, wantNetwork);
        checkGpsEnabled();
    }

    // Re-register only when the desired rate / provider set changes.
    private void refreshLocationRate() {
        if (!locationUpdatesActive || locationManager == null
                || !hasLocationPermission()) {
            return;
        }
        boolean fast = followMe || guideSpot >= 0;
        boolean wantNetwork = !hasGoodGpsFix
                || (lastGpsFixTime > 0
                        && System.currentTimeMillis() - lastGpsFixTime
                                > 60000);
        if (fast == currentFastRate && wantNetwork == networkRegistered) {
            return;
        }
        registerLocationProviders(fast, wantNetwork);
    }

    private void registerLocationProviders(boolean fast,
                                           boolean includeNetwork) {
        if (locationManager == null) return;
        currentFastRate = fast;
        networkRegistered = includeNetwork;
        try {
            locationManager.removeUpdates(this);
        } catch (Exception e) {
            // ignore
        }
        // Register unconditionally, even if a provider is currently
        // disabled, so onProviderEnabled fires when it is turned on.
        // Battery: 1 s / 1 m while following or guiding, otherwise
        // 5 s / 10 m; network only until GPS is good (see below).
        try {
            locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    fast ? 1000 : 5000, fast ? 1 : 10, this);
        } catch (SecurityException e) {
            // e.g. approximate-only permission
        } catch (IllegalArgumentException e) {
            // No GPS provider on this device.
        } catch (Exception e) {
            // Network provider below may still work.
        }
        if (includeNetwork) {
            try {
                locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER,
                        fast ? 2000 : 5000, fast ? 5 : 10, this);
            } catch (SecurityException e) {
                // ignore
            } catch (IllegalArgumentException e) {
                // No network provider on this device.
            } catch (Exception e) {
                // ignore
            }
        }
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
        // A last-known fix must never overwrite a fresh one.
        if (isLastKnown && hasLocation && !lastKnownOnly) return;
        lastLocation = location;
        long fixTime = location.getTime();
        if (fixTime <= 0) fixTime = System.currentTimeMillis();
        lastFixTime = fixTime; // fix time, not receipt time
        lastKnownOnly = isLastKnown;
        lastFixAccuracy = location.hasAccuracy()
                ? location.getAccuracy() : 0;
        long ageMs = System.currentTimeMillis() - fixTime;
        locationStale = isLastKnown || ageMs > 30000;
        hasLocation = true;
        curLat = location.getLatitude();
        curLon = location.getLongitude();
        // Declination changes slowly: recompute only after ~10 km.
        if (!hasDeclinationPoint
                || distanceMetres(declinationLat, declinationLon,
                        curLat, curLon) >= 10000) {
            try {
                float altitude = location.hasAltitude()
                        ? (float) location.getAltitude() : 0f;
                declination = new GeomagneticField((float) curLat,
                        (float) curLon, altitude,
                        System.currentTimeMillis()).getDeclination();
                declinationLat = curLat;
                declinationLon = curLon;
                hasDeclinationPoint = true;
            } catch (Exception e) {
                // Keep the previous declination value.
            }
        }
        float accuracy = lastFixAccuracy;
        mapView.setCurrentLocation(curLat, curLon, accuracy);
        mapView.setLocationStale(locationStale);

        // Good GPS fix: drop the network provider to save battery.
        // It is re-registered if GPS goes stale (checkStaleFix).
        if (!isLastKnown
                && LocationManager.GPS_PROVIDER.equals(
                        location.getProvider())) {
            lastGpsFixTime = fixTime;
            if (accuracy > 0 && accuracy <= 30 && !hasGoodGpsFix) {
                hasGoodGpsFix = true;
                refreshLocationRate();
            }
        }

        if (firstFix && !isLastKnown) {
            firstFix = false;
            if (!userInteractedWithMap) {
                followMe = true;
                mapView.setCenter(curLat, curLon);
                mapView.setZoom(17);
            } else {
                // User already panned/zoomed: show the dot only.
                followMe = false;
            }
            updateRecenterButton();
        } else if (isLastKnown) {
            if (!userInteractedWithMap) {
                mapView.setCenter(curLat, curLon);
                ensureCloseZoom();
            }
        } else if (followMe) {
            mapView.setCenter(curLat, curLon);
        }

        infoText.setText(String.format(Locale.US, "%.6f, %.6f",
                curLat, curLon));
        StringBuilder sb = new StringBuilder();
        if (accuracy > 0) {
            sb.append("\u00B1").append(Math.round(accuracy)).append(" m");
        }
        // Altitude + speed always shown (v1.28), dash when the
        // fix does not carry them, so the readout shape is
        // stable. Same single detail line: no card growth.
        if (sb.length() > 0) sb.append("  \u2022  ");
        if (location.hasAltitude()) {
            sb.append("alt ").append(Math.round(location.getAltitude()))
                    .append(" m");
        } else {
            sb.append("alt \u2014 m");
        }
        sb.append("  \u2022  ");
        if (location.hasSpeed()) {
            sb.append(String.format(Locale.US, "%.1f km/h",
                    location.getSpeed() * 3.6f));
        } else {
            sb.append("\u2014 km/h");
        }
        if (isApproximateOnly()) {
            if (sb.length() > 0) sb.append("  \u2022  ");
            sb.append("approximate location");
        } else if (location.getProvider() != null) {
            if (sb.length() > 0) sb.append("  \u2022  ");
            sb.append(location.getProvider());
        }
        if (isLastKnown || ageMs > 60000) {
            if (sb.length() > 0) sb.append("  \u2022  ");
            if (isLastKnown) sb.append("last known, ");
            sb.append(formatAge(fixTime));
        }
        detailText.setText(sb.length() > 0 ? sb.toString()
                : (isLastKnown ? "Last known location"
                        : "Location fix received"));
        if (isApproximateOnly()) {
            setGpsStatus("\u25CF Approximate",
                    Color.rgb(254, 243, 199), Color.rgb(146, 64, 14));
        } else if (isLastKnown) {
            setGpsStatus("\u25CF Last known",
                    Color.rgb(254, 243, 199), Color.rgb(146, 64, 14));
        } else if (locationStale) {
            setGpsStatus("\u25CF Last fix " + formatAge(fixTime),
                    Color.rgb(254, 243, 199), Color.rgb(146, 64, 14));
        } else {
            setGpsStatus("\u25CF Fixed",
                    Color.rgb(220, 252, 231), Color.rgb(22, 101, 52));
        }
        // Declination may have just become known: dial frame,
        // sun/Qibla markers and any open tools rows follow.
        updateHeadingDisplay();
        refreshSunQiblaMarkers();
        updateToolsLiveRows();
        updateGuide();
    }

    // Warn before Save / Share / Guide on an old or last-known fix.
    private void confirmIfStale(String action, final Runnable proceed) {
        boolean stale = hasLocation && (lastKnownOnly
                || (lastFixTime > 0
                        && System.currentTimeMillis() - lastFixTime
                                > 120000));
        if (!stale) {
            proceed.run();
            return;
        }
        final Dialog dialog = createDialog();
        LinearLayout card = dialogCard();
        String age = lastFixTime > 0 ? formatAge(lastFixTime) : "unknown";
        card.addView(dialogHeader("\u26A0",
                Color.rgb(254, 243, 199), Color.rgb(146, 64, 14),
                "Position may be outdated",
                "Position may be outdated (" + age
                        + (lastKnownOnly ? ", last known" : "")
                        + "). Continue?"));
        Button cancel = makeDialogButton("Cancel",
                Color.rgb(238, 242, 247), Color.rgb(219, 228, 240),
                COLOR_INK, new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        Button cont = makeDialogButton(action + " anyway",
                COLOR_ACCENT, COLOR_ACCENT_DARK, Color.WHITE,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        dialog.dismiss();
                        proceed.run();
                    }
                });
        card.addView(dialogButtonRow(cancel, cont));
        showDialog(dialog, card);
    }

    public void onProviderDisabled(String provider) {
        if (LocationManager.GPS_PROVIDER.equals(provider)) {
            toast("GPS turned off.");
        }
    }

    public void onProviderEnabled(String provider) {
        // Providers are registered unconditionally, so this fires
        // when one is turned on; re-register to pick it up at the
        // current rate straight away.
        if (hasLocationPermission()) {
            locationUpdatesActive = true;
            registerLocationProviders(followMe || guideSpot >= 0,
                    !hasGoodGpsFix);
        }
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
        int type = event.sensor.getType();
        if (type == Sensor.TYPE_ROTATION_VECTOR) {
            // Fused orientation from the system. values[4], when
            // present, is the estimated heading accuracy in radians
            // (-1 = unknown); a large value means unreliable.
            if (event.values.length >= 5) {
                float est = event.values[4];
                boolean wasBad = headingAccuracyRad > 0.5f;
                headingAccuracyRad = est;
                if ((est > 0.5f) != wasBad) refreshCompassAccuracy();
            }
            SensorManager.getRotationMatrixFromVector(
                    rotationMatrix, event.values);
        } else if (type == Sensor.TYPE_ACCELEROMETER) {
            if (!hasGravity) {
                // Seed with the first sample: no startup swing from 0.
                System.arraycopy(event.values, 0, gravity, 0, 3);
            } else {
                lowPass(event.values, gravity);
            }
            hasGravity = true;
            if (!hasGeomagnetic) return;
            if (!SensorManager.getRotationMatrix(rotationMatrix,
                    inclinationMatrix, gravity, geomagnetic)) {
                return; // e.g. phone in free fall / interference
            }
        } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            // Field strength for the tools dialog (v1.28), from
            // the raw sample: Earth's field is ~25-65 uT, far
            // outside that means interference nearby.
            float fx = event.values[0];
            float fy = event.values[1];
            float fz = event.values[2];
            fieldStrengthUt = (float) Math.sqrt(
                    fx * fx + fy * fy + fz * fz);
            hasFieldStrength = true;
            updateToolsLiveRows();
            if (rotationSensor != null) {
                // Rotation vector drives the heading; the raw
                // magnetometer is registered only for field
                // strength + accuracy (v1.28).
                return;
            }
            if (!hasGeomagnetic) {
                System.arraycopy(event.values, 0, geomagnetic, 0, 3);
            } else {
                lowPass(event.values, geomagnetic);
            }
            hasGeomagnetic = true;
            if (!hasGravity) return;
            if (!SensorManager.getRotationMatrix(rotationMatrix,
                    inclinationMatrix, gravity, geomagnetic)) {
                return;
            }
        } else {
            return;
        }

        // Remap for the current screen rotation (landscape etc.) so
        // azimuth is the direction the top of the screen faces.
        int displayRotation = Surface.ROTATION_0;
        WindowManager wm = (WindowManager) getSystemService(
                Context.WINDOW_SERVICE);
        if (wm != null) {
            displayRotation = wm.getDefaultDisplay().getRotation();
        }
        int axisX = SensorManager.AXIS_X;
        int axisY = SensorManager.AXIS_Y;
        if (displayRotation == Surface.ROTATION_90) {
            axisX = SensorManager.AXIS_Y;
            axisY = SensorManager.AXIS_MINUS_X;
        } else if (displayRotation == Surface.ROTATION_180) {
            axisX = SensorManager.AXIS_MINUS_X;
            axisY = SensorManager.AXIS_MINUS_Y;
        } else if (displayRotation == Surface.ROTATION_270) {
            axisX = SensorManager.AXIS_MINUS_Y;
            axisY = SensorManager.AXIS_X;
        }
        if (!SensorManager.remapCoordinateSystem(
                rotationMatrix, axisX, axisY, remappedMatrix)) {
            return;
        }
        SensorManager.getOrientation(remappedMatrix, orientationValues);
        float azimuth = (float) Math.toDegrees(orientationValues[0]);
        azimuth = (azimuth + 360) % 360;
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

        // Map cone always true-north (the map is true-oriented);
        // dial + chip follow the selected north frame (v1.28).
        mapView.setHeading(heading);
        updateHeadingDisplay();
        if (guideSpot >= 0) updateGuide();
    }

    // True bearing/heading -> displayed frame. Magnetic mode
    // subtracts declination, so dial, guide marker, sun and
    // Qibla markers all shift together and marker-minus-heading
    // (where to turn) is identical in both modes.
    private float displayBearing(float trueDegrees) {
        float d = magneticNorth
                ? trueDegrees - declination : trueDegrees;
        d = d % 360f;
        if (d < 0) d += 360f;
        return d;
    }

    private void updateHeadingDisplay() {
        if (compassView == null || compassText == null) return;
        float shown = displayBearing(heading);
        compassView.setHeading(shown);
        String headingText = headingUnreliable
                ? "Heading unreliable"
                : "Heading " + Math.round(shown) + "\u00B0"
                        + (magneticNorth ? "M " : "T ")
                        + cardinal(shown);
        if (!headingText.equals(lastHeadingText)) {
            lastHeadingText = headingText;
            compassText.setText(headingText);
            if (headingText.length() != lastHeadingTextLen) {
                lastHeadingTextLen = headingText.length();
                if (rootView != null) {
                    rootView.post(new Runnable() {
                        public void run() {
                            layoutOverlays();
                        }
                    });
                }
            }
        }
    }

    private void setHeadingUnreliable(boolean unreliable) {
        if (unreliable == headingUnreliable) return;
        headingUnreliable = unreliable;
        lastHeadingText = null; // force the chip text to refresh
        updateHeadingDisplay();
        if (guideSpot >= 0) {
            lastGuideText = null;
            updateGuide();
        }
    }

    // Accuracy state for the dial dot + tools dialog (v1.28):
    // worst known sensor status; a large rotation-vector heading
    // accuracy estimate forces unreliable. -1 = unknown yet.
    private int compassAccuracyState() {
        int state = -1;
        if (magneticAccuracy >= 0) state = magneticAccuracy;
        if (rotationAccuracy >= 0) {
            state = state < 0 ? rotationAccuracy
                    : Math.min(state, rotationAccuracy);
        }
        if (headingAccuracyRad > 0.5f) state = 0;
        return state;
    }

    private String accuracyLabel(int state) {
        if (state >= 3) return "High";
        if (state == 2) return "Medium";
        if (state == 1) return "Low";
        if (state == 0) return "Unreliable";
        return "Unknown";
    }

    // Recompute reliability + accuracy dot after any accuracy
    // input changes (v1.28).
    private void refreshCompassAccuracy() {
        boolean unreliable = headingAccuracyRad > 0.5f
                || magneticAccuracy
                        == SensorManager.SENSOR_STATUS_UNRELIABLE
                || rotationAccuracy
                        == SensorManager.SENSOR_STATUS_UNRELIABLE;
        if (compassView != null) {
            compassView.setAccuracyState(compassAccuracyState());
        }
        setHeadingUnreliable(unreliable);
        updateToolsLiveRows();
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
        int type = sensor.getType();
        if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            magneticAccuracy = accuracy;
        } else if (type == Sensor.TYPE_ROTATION_VECTOR) {
            rotationAccuracy = accuracy;
        } else {
            return;
        }
        refreshCompassAccuracy();
    }

    // Amber status + dimmed blue dot when the fix (by its own
    // timestamp) ages out, including a last-known-only position.
    private void checkStaleFix() {
        // Sun marker follows the clock (v1.28); this runs every
        // 15 s, far faster than the sun visibly moves.
        refreshSunQiblaMarkers();
        // GPS stale for over a minute: bring the network provider
        // back until the next good GPS fix.
        if (hasGoodGpsFix && lastGpsFixTime > 0
                && System.currentTimeMillis() - lastGpsFixTime > 60000) {
            hasGoodGpsFix = false;
            refreshLocationRate();
        }
        if (!hasLocation || lastFixTime <= 0) return;
        long age = System.currentTimeMillis() - lastFixTime;
        if (age > 30000 || lastKnownOnly) {
            locationStale = true;
            mapView.setLocationStale(true);
            if (isApproximateOnly()) {
                setGpsStatus("\u25CF Approximate",
                        Color.rgb(254, 243, 199), Color.rgb(146, 64, 14));
            } else {
                setGpsStatus("\u25CF Last fix " + formatAge(lastFixTime),
                        Color.rgb(254, 243, 199), Color.rgb(146, 64, 14));
            }
        }
    }

    // ---------- Lifecycle ----------

    protected void onResume() {
        super.onResume();
        try {
            if (sensorManager != null) {
                if (rotationSensor != null) {
                    sensorManager.registerListener(this, rotationSensor,
                            SensorManager.SENSOR_DELAY_UI);
                } else if (accelSensor != null) {
                    sensorManager.registerListener(this, accelSensor,
                            SensorManager.SENSOR_DELAY_UI);
                }
                // Magnetometer always (v1.28): field strength +
                // accuracy for the tools dialog even when the
                // rotation vector drives the heading.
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
        refreshSunQiblaMarkers(); // sun has moved while paused
        if (undoBar != null && undoBar.getVisibility() == View.VISIBLE) {
            undoHandler.removeCallbacks(undoHideRunnable);
            undoHandler.postDelayed(undoHideRunnable, 5000);
        }
    }

    protected void onPause() {
        staleHandler.removeCallbacks(staleRunnable);
        super.onPause();
        if (sensorManager != null) sensorManager.unregisterListener(this);
        locationUpdatesActive = false;
        if (locationManager != null) {
            try {
                locationManager.removeUpdates(this);
            } catch (Exception e) {
                // ignore
            }
        }
        undoHandler.removeCallbacks(undoHideRunnable);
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
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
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
                        noteIfSwapped();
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
                        noteIfSwapped();
                        userInteractedWithMap = true;
                        followMe = false;
                        updateRecenterButton();
                        mapView.setCenter(ll[0], ll[1]);
                        ensureCloseZoom();
                        toast(String.format(Locale.US, "%.6f, %.6f",
                                ll[0], ll[1]));
                    }
                });
        card.addView(dialogButtonRow(cancel, show));

        showDialog(dialog, card, true);
        input.requestFocus();
    }

    private void noteIfSwapped() {
        if (lastParseSwapped) {
            toast("Coordinates looked swapped (lon, lat) - corrected.");
        }
    }

    // Accepts "lat, lon", "geo:lat,lon", "geo:0,0?q=lat,lon" and
    // maps links. A Google !3d<lat>!4d<lon> pin beats the @ viewport
    // centre, and q= beats the geo:0,0 placeholder. Lat/lon given
    // swapped (lat out of range, swapped pair valid) is corrected
    // and flagged in lastParseSwapped so the caller can say so.
    private double[] parseCoordinates(String text) {
        lastParseSwapped = false;
        if (text == null) return null;
        String cleaned = text.replace("%2C", ",").replace("%2c", ",");
        String num = "(-?\\d+(?:\\.\\d+)?)";
        String[] patterns = new String[]{
                "!3d" + num + "!4d" + num,
                "!4d" + num + "!3d" + num, // groups are lon, lat here
                "(?:[?&]q=|^q=)\\s*" + num + "\\s*,\\s*" + num,
                "geo:\\s*" + num + "\\s*,\\s*" + num,
                "@" + num + "\\s*,\\s*" + num,
                num + "\\s*,\\s*" + num};
        for (int i = 0; i < patterns.length; i++) {
            Matcher m = Pattern.compile(patterns[i]).matcher(cleaned);
            if (!m.find()) continue;
            try {
                double first = Double.parseDouble(m.group(1));
                double second = Double.parseDouble(m.group(2));
                double lat = i == 1 ? second : first;
                double lon = i == 1 ? first : second;
                if (lat >= -90 && lat <= 90
                        && lon >= -180 && lon <= 180) {
                    return new double[]{lat, lon};
                }
                if (lon >= -90 && lon <= 90
                        && lat >= -180 && lat <= 180) {
                    lastParseSwapped = true;
                    return new double[]{lon, lat};
                }
                // Not usable: try the next pattern (e.g. a geo:0,0
                // placeholder or a place-name q= before real coords).
            } catch (NumberFormatException e) {
                // try next pattern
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
                if (spot.hidden) o.put("hidden", true);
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

    private void readSpotsImport(final Uri uri) {
        toast("Importing spots...");
        final ArrayList<Spot> existingSnapshot =
                new ArrayList<Spot>(spots);
        Thread thread = new Thread(new Runnable() {
            public void run() {
                final ArrayList<Spot> candidates =
                        new ArrayList<Spot>();
                int skippedCount = 0;
                String error = null;
                InputStream in = null;
                try {
                    in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new Exception("no input stream");
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    int total = 0;
                    while ((n = in.read(buf)) != -1) {
                        total += n;
                        if (total > 2 * 1024 * 1024) {
                            throw new Exception("file too large");
                        }
                        baos.write(buf, 0, n);
                    }
                    JSONArray arr = new JSONArray(baos.toString("UTF-8"));
                    for (int i = 0; i < arr.length(); i++) {
                        if (existingSnapshot.size() + candidates.size()
                                >= 500) {
                            skippedCount++;
                            continue;
                        }
                        try {
                            JSONObject o = arr.getJSONObject(i);
                            String name = o.optString("name", "Spot").trim();
                            if (name.length() == 0) name = "Spot";
                            if (name.length() > 40) {
                                name = name.substring(0, 40);
                            }
                            double lat = o.optDouble("lat", Double.NaN);
                            double lon = o.optDouble("lon", Double.NaN);
                            if (Double.isNaN(lat) || Double.isNaN(lon)
                                    || lat < -90 || lat > 90
                                    || lon < -180 || lon > 180) {
                                skippedCount++;
                                continue;
                            }
                            if (isImportDuplicate(name, lat, lon,
                                    existingSnapshot)
                                    || isImportDuplicate(name, lat, lon,
                                            candidates)) {
                                skippedCount++;
                                continue;
                            }
                            Spot candidate = new Spot(name, lat, lon,
                                    o.optLong("time",
                                            System.currentTimeMillis()));
                            candidate.hidden =
                                    o.optBoolean("hidden", false);
                            candidates.add(candidate);
                        } catch (Exception e) {
                            skippedCount++;
                        }
                    }
                } catch (Exception e) {
                    error = "file too large".equals(e.getMessage())
                            ? "Import failed: file over 2 MB."
                            : "Import failed: not a spots file.";
                } finally {
                    if (in != null) {
                        try { in.close(); } catch (Exception e) { }
                    }
                }
                final int skippedFinal = skippedCount;
                final String errorFinal = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (errorFinal != null) {
                            toast(errorFinal);
                            return;
                        }
                        int added = 0;
                        int skipped = skippedFinal;
                        Spot firstImported = null;
                        for (int i = 0; i < candidates.size(); i++) {
                            Spot candidate = candidates.get(i);
                            if (spots.size() >= 500
                                    || isImportDuplicate(candidate.name,
                                            candidate.lat, candidate.lon,
                                            spots)) {
                                skipped++;
                                continue;
                            }
                            spots.add(candidate);
                            if (firstImported == null) {
                                firstImported = candidate;
                                selectedSpot = spots.size() - 1;
                            }
                            added++;
                        }
                        if (added > 0 && firstImported != null) {
                            SpotStore.save(MainActivity.this, spots);
                            refreshMapSpots();
                            userInteractedWithMap = true;
                            followMe = false;
                            updateRecenterButton();
                            mapView.setCenter(firstImported.lat,
                                    firstImported.lon);
                            ensureCloseZoom();
                            toast("Imported " + added + " spot(s), skipped "
                                    + skipped + ". Showing "
                                    + firstImported.name + ".");
                        } else {
                            toast("Imported 0 spot(s), skipped "
                                    + skipped + ".");
                        }
                    }
                });
            }
        });
        thread.start();
    }

    // Import dedupe: within 10 m of an existing spot whatever the
    // name, or the same name within 100 m.
    private boolean isImportDuplicate(String name, double lat, double lon,
                                      ArrayList<Spot> against) {
        for (int i = 0; i < against.size(); i++) {
            Spot existing = against.get(i);
            double dist = distanceMetres(lat, lon,
                    existing.lat, existing.lon);
            if (dist <= 10) return true;
            if (dist <= 100
                    && existing.name.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

}
