package com.compassmap;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// A small slippy-map view with no external library:
//  - OpenStreetMap tiles (needs internet the first time an area is viewed,
//    tiles are then cached on disk in the app cache folder)
//  - one-finger drag to pan, pinch to zoom, double-tap to zoom in
//  - long-press to drop a spot, tap a pin to open it
//  - blue dot + accuracy circle + heading cone for the current location
// Plain Java: plain Java, no lambdas.
public class MapView extends View {

    // NOTE (v1.17): the cacheArea bulk-download feature and its
    // CacheCallback interface were removed to comply with the OSM
    // tile usage policy (no bulk / offline-area downloading). Tiles
    // are fetched only for the area actually being viewed.
    public interface MapListener {
        void onMapDragged();
        void onLongPress(double lat, double lon);
        void onSpotTapped(int index);
    }

    private static final double MIN_ZOOM = 3.0;
    private static final double MAX_ZOOM = 19.0;
    private static final double MAX_LAT = 85.05112878;

    private MapListener listener;

    // Map centre + fractional zoom. Default: Hong Kong, until GPS fixes.
    private double centerLat = 22.3193;
    private double centerLon = 114.1694;
    private double zoom = 16.0;
    // Tiles are drawn this many times larger than 1:1, so street and
    // building names on the tiles are bigger and easier to read.
    // (Normal zoom keeps tile label size constant; this does not.)
    private float labelScale = 1.6f;

    // Current location (blue dot).
    private boolean hasCurrent = false;
    private double curLat = 0;
    private double curLon = 0;
    private float curAccuracy = 0; // metres
    private boolean locationStale = false;
    private float heading = 0;
    private boolean hasHeading = false;

    private ArrayList<Spot> spots = new ArrayList<Spot>();
    // Shown saved tracks + the live recording (v1.32), drawn
    // after the night wash with the pins so they stay bright.
    private ArrayList<Track> tracks = new ArrayList<Track>();
    private Track recordingTrack = null;
    private int selectedIndex = -1;
    private boolean hasGuide = false;
    private double guideLat = 0;
    private double guideLon = 0;
    // Screen positions of pins from the last draw, for tap hit-testing.
    private float[] pinX = new float[0];
    private float[] pinY = new float[0];
    private boolean[] pinOnScreen = new boolean[0];

    private LruCache<String, Bitmap> tileCache;
    // In-flight / queued tile keys mapped to the viewport generation
    // that queued them, so a finishing stale task never clears the
    // pending entry of a newer task for the same tile.
    private final HashMap<String, Integer> pending =
            new HashMap<String, Integer>();
    // Bumped when the viewport moves significantly (see
    // checkViewportGeneration) and on detach. Queued tasks from an
    // older generation drop out without downloading.
    private volatile int tileGeneration = 0;
    private double genCenterLat = 22.3193;
    private double genCenterLon = 114.1694;
    private double genZoom = 16.0;
    // Tiles that failed to load, with failure time, so offline use does
    // not retry the same download on every redraw.
    private final HashMap<String, Long> failedTiles =
            new HashMap<String, Long>();
    private static final long TILE_RETRY_MS = 30000;
    private static final long TILE_MAX_AGE_MS = 14L * 24 * 3600 * 1000;
    private static final long TILE_CACHE_MAX_BYTES = 100L * 1024 * 1024;
    // A real 256x256 OSM tile is far below this; anything bigger is
    // not a tile (error page, captive portal, ...) and is rejected.
    private static final int MAX_TILE_BYTES = 512 * 1024;
    private static final String USER_AGENT =
            "CompassMap/1.34 (+https://github.com/ktlunhk/CompassMap;"
                    + " contact ktlunhk@gmail.com)";
    private float lastDrawnHeading = -999f;
    // Vertical shift of the map centre from the view centre, set by
    // MainActivity in short-height (landscape) layouts so the blue
    // dot sits in the visible gap between the top card and the
    // bottom bar instead of under the top card (v1.21). Every
    // projection path uses centerScreenY(), so pan / pinch /
    // long-press / pin taps stay consistent with what is drawn.
    private float centerOffsetY = 0;
    // Attribution pill position (v1.33): bottom offset in dp
    // from the map's bottom edge plus side. MainActivity's
    // pill-stack layout lifts it above the undo/REC pills
    // when they show, or parks it bottom-right in tight
    // layouts so it never slides under the top card.
    private int attributionBottomDp = 80;
    private boolean attributionRight = false;
    // Night/red theme (v1.31): tiles are dimmed under a dark-red
    // wash drawn after the tile loop but before pins / guide /
    // blue dot, so markers stay full-brightness at night.
    private boolean nightTheme = false;
    private ExecutorService executor;
    private File tileDir;

    private Paint tilePaint;
    private Paint placeholderPaint;
    private Paint placeholderLinePaint;
    private Paint bluePaint;
    private Paint whitePaint;
    private Paint accuracyPaint;
    private Paint accuracyRingPaint;
    private Paint conePaint;
    private Paint pinPaint;
    private Paint pinRingPaint;
    private Paint labelPaint;
    private Paint labelHaloPaint;
    private Paint attributionPaint;
    private Paint attributionBgPaint;
    private Paint shadowPaint;
    private Paint guideCasingPaint;
    private Paint crosshairPaint;
    private Paint guideLinePaint;
    private Paint trackPaint;
    private Paint trackCasingPaint;
    private Paint recordingPaint;
    // Reused heading-cone path (reset each draw, no per-frame alloc).
    private final Path conePath = new Path();

    private ScaleGestureDetector scaleDetector;
    private GestureDetector gestureDetector;
    private float lastX = 0;
    private float lastY = 0;
    private boolean dragging = false;
    private boolean dragNotified = false;
    private float downX = 0;
    private float downY = 0;

    public MapView(Context ctx) {
        super(ctx);
        init(ctx);
    }

    public MapView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init(ctx);
    }

    private void init(Context ctx) {
        setContentDescription("Map");
        tileDir = new File(ctx.getCacheDir(), "tiles");

        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        int cacheKb = Math.max(4096, maxKb / 8);
        tileCache = new LruCache<String, Bitmap>(cacheKb) {
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
        ensureExecutor().execute(new Runnable() {
            public void run() {
                pruneTileCache();
            }
        });

        tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        placeholderPaint = new Paint();
        placeholderPaint.setColor(Color.rgb(232, 224, 216));
        placeholderLinePaint = new Paint();
        placeholderLinePaint.setColor(Color.rgb(205, 195, 185));
        placeholderLinePaint.setStyle(Paint.Style.STROKE);

        bluePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bluePaint.setColor(Color.rgb(26, 115, 232));
        bluePaint.setStyle(Paint.Style.FILL);

        whitePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        whitePaint.setColor(Color.WHITE);
        whitePaint.setStyle(Paint.Style.FILL);

        accuracyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        accuracyPaint.setColor(Color.argb(36, 26, 115, 232));
        accuracyPaint.setStyle(Paint.Style.FILL);

        accuracyRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        accuracyRingPaint.setColor(Color.argb(120, 26, 115, 232));
        accuracyRingPaint.setStyle(Paint.Style.STROKE);
        accuracyRingPaint.setStrokeWidth(dp(1.5f));

        conePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        conePaint.setColor(Color.argb(70, 26, 115, 232));
        conePaint.setStyle(Paint.Style.FILL);

        pinPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        pinPaint.setColor(Color.rgb(211, 47, 47));
        pinPaint.setStyle(Paint.Style.FILL);

        pinRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        pinRingPaint.setColor(Color.rgb(255, 143, 0));
        pinRingPaint.setStyle(Paint.Style.STROKE);
        pinRingPaint.setStrokeWidth(dp(3));

        labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        labelPaint.setColor(Color.rgb(30, 30, 30));
        labelPaint.setTextSize(dp(13));
        labelPaint.setFakeBoldText(true);

        labelHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        labelHaloPaint.setColor(Color.WHITE);
        labelHaloPaint.setTextSize(dp(13));
        labelHaloPaint.setFakeBoldText(true);
        labelHaloPaint.setStyle(Paint.Style.STROKE);
        labelHaloPaint.setStrokeWidth(dp(3));

        attributionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        attributionPaint.setColor(Color.rgb(71, 85, 105));
        attributionPaint.setTextSize(dp(10));

        attributionBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        attributionBgPaint.setColor(Color.argb(215, 255, 255, 255));
        attributionBgPaint.setStyle(Paint.Style.FILL);

        shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadowPaint.setColor(Color.argb(70, 0, 0, 0));
        shadowPaint.setStyle(Paint.Style.FILL);

        crosshairPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        crosshairPaint.setColor(Color.argb(90, 71, 85, 105));
        crosshairPaint.setStrokeWidth(dp(1.5f));

        guideLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        guideLinePaint.setColor(Color.argb(200, 255, 143, 0));
        guideLinePaint.setStyle(Paint.Style.STROKE);
        guideLinePaint.setStrokeWidth(dp(3.5f));
        guideLinePaint.setStrokeCap(Paint.Cap.ROUND);

        guideCasingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        guideCasingPaint.setColor(Color.argb(190, 255, 255, 255));
        guideCasingPaint.setStyle(Paint.Style.STROKE);
        guideCasingPaint.setStrokeWidth(dp(7));
        guideCasingPaint.setStrokeCap(Paint.Cap.ROUND);

        // Track polylines (v1.32): saved tracks violet, the
        // live recording red, both over a white casing so the
        // line reads on any tile colour, day or night.
        trackCasingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        trackCasingPaint.setColor(Color.argb(200, 255, 255, 255));
        trackCasingPaint.setStyle(Paint.Style.STROKE);
        trackCasingPaint.setStrokeWidth(dp(6.5f));
        trackCasingPaint.setStrokeCap(Paint.Cap.ROUND);
        trackCasingPaint.setStrokeJoin(Paint.Join.ROUND);

        trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        trackPaint.setColor(Color.rgb(124, 58, 237));
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(dp(3.5f));
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setStrokeJoin(Paint.Join.ROUND);

        recordingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        recordingPaint.setColor(Color.rgb(211, 47, 47));
        recordingPaint.setStyle(Paint.Style.STROKE);
        recordingPaint.setStrokeWidth(dp(3.5f));
        recordingPaint.setStrokeCap(Paint.Cap.ROUND);
        recordingPaint.setStrokeJoin(Paint.Join.ROUND);

        scaleDetector = new ScaleGestureDetector(ctx,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    public boolean onScale(ScaleGestureDetector detector) {
                        double delta = Math.log(detector.getScaleFactor()) / Math.log(2.0);
                        zoomAt(detector.getFocusX(), detector.getFocusY(), delta);
                        return true;
                    }
                });

        gestureDetector = new GestureDetector(ctx,
                new GestureDetector.SimpleOnGestureListener() {
                    public boolean onDown(MotionEvent e) {
                        return true;
                    }

                    public boolean onDoubleTap(MotionEvent e) {
                        zoomAt(e.getX(), e.getY(), 1.0);
                        return true;
                    }

                    public void onLongPress(MotionEvent e) {
                        double[] ll = screenToLatLon(e.getX(), e.getY());
                        if (listener != null) listener.onLongPress(ll[0], ll[1]);
                    }

                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        int best = -1;
                        float bestDist = dp(28);
                        for (int i = 0; i < pinOnScreen.length; i++) {
                            if (!pinOnScreen[i]) continue;
                            float dx = e.getX() - pinX[i];
                            float dy = e.getY() - pinY[i];
                            float d = (float) Math.sqrt(dx * dx + dy * dy);
                            if (d < bestDist) {
                                bestDist = d;
                                best = i;
                            }
                        }
                        if (best >= 0 && listener != null) {
                            listener.onSpotTapped(best);
                            return true;
                        }
                        return false;
                    }
                });
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    // The executor is shut down on detach; recreate it on demand so a
    // reattached view can load tiles again.
    private synchronized ExecutorService ensureExecutor() {
        if (executor == null || executor.isShutdown()) {
            executor = Executors.newFixedThreadPool(4);
        }
        return executor;
    }

    // Bump the tile generation when the viewport has moved about a
    // tile or zoomed about a level since the last bump, so queued
    // downloads for the old viewport drop instead of competing with
    // the tiles now on screen. Small follow-mode centre updates do
    // not bump. The invalidate re-queues any still-visible tile whose
    // queued task is about to drop as stale.
    private void checkViewportGeneration() {
        double tileDeg = 360.0 / Math.pow(2.0, Math.round(zoom));
        double dLon = Math.abs(centerLon - genCenterLon);
        if (dLon > 180.0) dLon = 360.0 - dLon;
        if (Math.abs(zoom - genZoom) >= 1.0
                || dLon >= tileDeg
                || Math.abs(centerLat - genCenterLat) >= tileDeg) {
            tileGeneration++;
            genCenterLat = centerLat;
            genCenterLon = centerLon;
            genZoom = zoom;
            invalidate();
        }
    }

    public void setMapListener(MapListener l) {
        listener = l;
    }

    public void setCenter(double lat, double lon) {
        centerLat = clampLat(lat);
        centerLon = wrapLon(lon);
        checkViewportGeneration();
        invalidate();
    }

    public double getCenterLat() {
        return centerLat;
    }

    public double getCenterLon() {
        return centerLon;
    }

    public double getZoom() {
        return zoom;
    }

    public void setZoom(double z) {
        zoom = clampZoom(z);
        checkViewportGeneration();
        invalidate();
    }

    public float getLabelScale() {
        return labelScale;
    }

    public void setLabelScale(float scale) {
        if (scale < 1.0f) scale = 1.0f;
        if (scale > 10.0f) scale = 10.0f; // 1000% text zoom max
        labelScale = scale;
        invalidate();
    }

    public void zoomBy(double delta) {
        zoomAt(getWidth() / 2f, centerScreenY(), delta);
    }

    public void setCenterOffsetY(float offsetY) {
        if (Math.abs(offsetY - centerOffsetY) > 0.5f) {
            centerOffsetY = offsetY;
            invalidate();
        }
    }

    public void setNightTheme(boolean night) {
        if (nightTheme == night) return;
        nightTheme = night;
        if (night) {
            placeholderPaint.setColor(Color.rgb(43, 24, 20));
            placeholderLinePaint.setColor(Color.rgb(74, 38, 30));
            labelPaint.setColor(Color.rgb(255, 180, 162));
            labelHaloPaint.setColor(Color.rgb(26, 5, 5));
            attributionPaint.setColor(Color.rgb(255, 154, 133));
            attributionBgPaint.setColor(Color.argb(215, 35, 8, 6));
            crosshairPaint.setColor(Color.argb(120, 255, 120, 100));
        } else {
            placeholderPaint.setColor(Color.rgb(232, 224, 216));
            placeholderLinePaint.setColor(Color.rgb(205, 195, 185));
            labelPaint.setColor(Color.rgb(30, 30, 30));
            labelHaloPaint.setColor(Color.WHITE);
            attributionPaint.setColor(Color.rgb(71, 85, 105));
            attributionBgPaint.setColor(
                    Color.argb(215, 255, 255, 255));
            crosshairPaint.setColor(Color.argb(90, 71, 85, 105));
        }
        invalidate();
    }

    public void setAttributionPosition(int bottomDp,
                                       boolean rightAligned) {
        if (attributionBottomDp != bottomDp
                || attributionRight != rightAligned) {
            attributionBottomDp = bottomDp;
            attributionRight = rightAligned;
            invalidate();
        }
    }

    // Attribution pill width in px (text + padding), so the
    // pill stack can reserve its slot exactly (v1.34).
    public int attributionWidthPx() {
        return (int) Math.ceil(attributionPaint.measureText(
                "\u00A9 OpenStreetMap contributors"))
                + (int) dp(16);
    }

    // Fit a lat/lon bounds in the visible gap (v1.34;
    // v1.33 used a fixed 170dp vertical allowance, less
    // than the real top-card + bottom-bar occlusion, so a
    // height-limiting track's ends landed under the card /
    // bar). The caller passes the gap rect in view px
    // (below the top card, above the bottom bar, left of
    // the zoom column); the bounds are centred in that gap
    // and zoomed to fit it, capped at 17 so a tiny track
    // does not slam to max zoom. Bounds may cross the
    // antimeridian (maxLon > 180 after unwrapping in the
    // caller); centre longitude wraps back.
    public void fitBounds(double minLat, double maxLat,
                          double minLon, double maxLon,
                          int gapLeft, int gapTop,
                          int gapRight, int gapBottom) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) {
            setCenter((minLat + maxLat) / 2.0,
                    (minLon + maxLon) / 2.0);
            return;
        }
        if (gapRight - gapLeft < dp(80)
                || gapBottom - gapTop < dp(80)) {
            gapLeft = (int) dp(40);
            gapTop = (int) dp(85);
            gapRight = w - (int) dp(40);
            gapBottom = h - (int) dp(85);
        }
        double xSpan = Math.abs(maxLon - minLon) / 360.0;
        double yTop = latToWorldY(maxLat, 0) / worldSize(0);
        double yBottom = latToWorldY(minLat, 0) / worldSize(0);
        double ySpan = Math.abs(yBottom - yTop);
        double availW = (gapRight - gapLeft) / labelScale;
        double availH = (gapBottom - gapTop) / labelScale;
        double zoomX = xSpan > 0
                ? Math.log(availW / (256.0 * xSpan))
                        / Math.log(2.0)
                : 17.0;
        double zoomY = ySpan > 0
                ? Math.log(availH / (256.0 * ySpan))
                        / Math.log(2.0)
                : 17.0;
        double z = Math.min(zoomX, zoomY);
        if (z > 17.0) z = 17.0;
        double zc = clampZoom(z);
        // Shift the geographic centre so the bounds centre
        // lands at the gap centre on screen, not the view
        // centre (which sits under the top card in portrait).
        double cxBounds = lonToWorldX(
                (minLon + maxLon) / 2.0, zc);
        double cyBounds = (yTop + yBottom) / 2.0
                * worldSize(zc);
        double gapCx = (gapLeft + gapRight) / 2.0;
        double gapCy = (gapTop + gapBottom) / 2.0;
        double cx = cxBounds
                - (gapCx - w / 2.0) / labelScale;
        double cy = cyBounds
                - (gapCy - centerScreenY()) / labelScale;
        setCenter(worldYToLat(cy, zc), worldXToLon(cx, zc));
        setZoom(z);
    }

    private float centerScreenY() {
        return getHeight() / 2f + centerOffsetY;
    }

    public void setCurrentLocation(double lat, double lon, float accuracyMetres) {
        hasCurrent = true;
        curLat = lat;
        curLon = lon;
        curAccuracy = accuracyMetres;
        invalidate();
    }

    public void setLocationStale(boolean stale) {
        if (locationStale != stale) {
            locationStale = stale;
            invalidate();
        }
    }

    public void setHeading(float degrees) {
        heading = degrees;
        hasHeading = true;
        if (!hasCurrent) return;
        float diff = degrees - lastDrawnHeading;
        while (diff > 180) diff -= 360;
        while (diff < -180) diff += 360;
        if (Math.abs(diff) >= 1.0f) {
            lastDrawnHeading = degrees;
            invalidate();
        }
    }

    public void setGuideTarget(double lat, double lon, boolean active) {
        if (hasGuide == active && guideLat == lat && guideLon == lon) return;
        guideLat = lat;
        guideLon = lon;
        hasGuide = active;
        invalidate();
    }

    // Shown saved tracks and the in-progress recording (null
    // when not recording). The list is copied; point lists are
    // read live so a growing recording redraws as it extends.
    public void setTracks(ArrayList<Track> shown, Track recording) {
        tracks = shown == null
                ? new ArrayList<Track>() : new ArrayList<Track>(shown);
        recordingTrack = recording;
        invalidate();
    }

    public void setSpots(ArrayList<Spot> list, int selected) {
        spots = list;
        selectedIndex = selected;
        pinX = new float[list.size()];
        pinY = new float[list.size()];
        pinOnScreen = new boolean[list.size()];
        invalidate();
    }

    // ---------- Web Mercator projection ----------

    private double clampLat(double lat) {
        if (lat > MAX_LAT) return MAX_LAT;
        if (lat < -MAX_LAT) return -MAX_LAT;
        return lat;
    }

    private double wrapLon(double lon) {
        while (lon > 180.0) lon -= 360.0;
        while (lon < -180.0) lon += 360.0;
        return lon;
    }

    private double clampZoom(double z) {
        if (z < MIN_ZOOM) return MIN_ZOOM;
        if (z > MAX_ZOOM) return MAX_ZOOM;
        return z;
    }

    private double worldSize(double z) {
        return 256.0 * Math.pow(2.0, z);
    }

    private double lonToWorldX(double lon, double z) {
        return (lon + 180.0) / 360.0 * worldSize(z);
    }

    private double latToWorldY(double lat, double z) {
        double s = Math.sin(Math.toRadians(clampLat(lat)));
        return (0.5 - Math.log((1.0 + s) / (1.0 - s)) / (4.0 * Math.PI)) * worldSize(z);
    }

    private double worldXToLon(double x, double z) {
        return wrapLon(x / worldSize(z) * 360.0 - 180.0);
    }

    private double worldYToLat(double y, double z) {
        double n = Math.PI * (1.0 - 2.0 * y / worldSize(z));
        return clampLat(Math.toDegrees(Math.atan(Math.sinh(n))));
    }

    // Screen point to {lat, lon}. Screen px are scaled by labelScale
    // relative to world px, so divide the offset back out.
    private double[] screenToLatLon(float sx, float sy) {
        double cx = lonToWorldX(centerLon, zoom);
        double cy = latToWorldY(centerLat, zoom);
        double wx = cx + (sx - getWidth() / 2.0) / labelScale;
        double wy = cy + (sy - centerScreenY()) / labelScale;
        return new double[]{worldYToLat(wy, zoom), worldXToLon(wx, zoom)};
    }

    // Lat/lon to screen point at tile zoom tz with tile scale, or null-ish via out array.
    private void latLonToScreen(double lat, double lon, int tz, double scale,
                                double cx, double cy, float[] out) {
        double wx = lonToWorldX(lon, tz);
        double wy = latToWorldY(lat, tz);
        double dx = wx - cx;
        double world = worldSize(tz);
        if (dx > world / 2.0) dx -= world;
        if (dx < -world / 2.0) dx += world;
        out[0] = (float) (dx * scale + getWidth() / 2.0);
        out[1] = (float) ((wy - cy) * scale + centerScreenY());
    }

    private void zoomAt(float sx, float sy, double delta) {
        double[] ll = screenToLatLon(sx, sy);
        zoom = clampZoom(zoom + delta);
        double wx = lonToWorldX(ll[1], zoom);
        double wy = latToWorldY(ll[0], zoom);
        double cx = wx - (sx - getWidth() / 2.0) / labelScale;
        double cy = wy - (sy - centerScreenY()) / labelScale;
        centerLon = worldXToLon(cx, zoom);
        centerLat = worldYToLat(cy, zoom);
        checkViewportGeneration();
        invalidate();
    }

    // ---------- Drawing ----------

    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;

        canvas.drawColor(nightTheme
                ? Color.rgb(43, 24, 20) : Color.rgb(232, 224, 216));

        int tz = (int) Math.round(zoom);
        if (tz < 0) tz = 0;
        if (tz > 19) tz = 19;
        double scale = Math.pow(2.0, zoom - tz) * labelScale;
        double tileSize = 256.0 * scale;
        double cx = lonToWorldX(centerLon, tz);
        double cy = latToWorldY(centerLat, tz);
        int tilesPerSide = 1 << tz;

        double leftWorld = cx - w / (2.0 * scale);
        double rightWorld = cx + w / (2.0 * scale);
        double topWorld = cy - centerScreenY() / scale;
        double bottomWorld = cy + (h - centerScreenY()) / scale;

        int txStart = (int) Math.floor(leftWorld / 256.0);
        int txEnd = (int) Math.floor(rightWorld / 256.0);
        int tyStart = (int) Math.floor(topWorld / 256.0);
        int tyEnd = (int) Math.floor(bottomWorld / 256.0);
        if (tyStart < 0) tyStart = 0;
        if (tyEnd > tilesPerSide - 1) tyEnd = tilesPerSide - 1;

        RectF dest = new RectF();
        for (int tx = txStart; tx <= txEnd; tx++) {
            int wrappedX = ((tx % tilesPerSide) + tilesPerSide) % tilesPerSide;
            for (int ty = tyStart; ty <= tyEnd; ty++) {
                float left = (float) ((tx * 256.0 - cx) * scale + w / 2.0);
                float top = (float) ((ty * 256.0 - cy) * scale
                        + centerScreenY());
                // +1 px overlap avoids hairline gaps between tiles.
                dest.set(left, top, left + (float) tileSize + 1, top + (float) tileSize + 1);
                Bitmap bmp = getTile(tz, wrappedX, ty);
                if (bmp != null) {
                    canvas.drawBitmap(bmp, null, dest, tilePaint);
                } else if (tz > 0 && drawParentTile(canvas, tz, wrappedX, ty, dest)) {
                    // Lower-zoom parent quadrant shown while the exact
                    // tile loads (or offline): blurry beats blank.
                } else {
                    canvas.drawRect(dest, placeholderPaint);
                    canvas.drawRect(dest, placeholderLinePaint);
                }
            }
        }

        if (nightTheme) {
            // Dark-red wash over the tiles only (v1.31): pins,
            // guide line, blue dot and attribution draw after
            // this at full brightness.
            Paint wash = new Paint();
            wash.setColor(Color.argb(158, 42, 2, 2));
            canvas.drawRect(0, 0, w, h, wash);
        }

        float[] pt = new float[2];

        // Track polylines (v1.32), under the pins and guide
        // line but over the night wash.
        for (int i = 0; i < tracks.size(); i++) {
            drawTrack(canvas, tracks.get(i), tz, scale, cx, cy,
                    trackPaint);
        }
        if (recordingTrack != null) {
            drawTrack(canvas, recordingTrack, tz, scale, cx, cy,
                    recordingPaint);
        }

        // Saved spot pins. Hidden spots (v1.30) draw no pin or
        // label and take no taps, except the guided spot: guiding
        // must never target an invisible pin.
        for (int i = 0; i < spots.size(); i++) {
            Spot s = spots.get(i);
            boolean guided = hasGuide && s.lat == guideLat
                    && s.lon == guideLon;
            if (s.hidden && !guided) {
                if (i < pinOnScreen.length) pinOnScreen[i] = false;
                continue;
            }
            latLonToScreen(s.lat, s.lon, tz, scale, cx, cy, pt);
            boolean on = pt[0] >= -dp(40) && pt[0] <= w + dp(40)
                    && pt[1] >= -dp(40) && pt[1] <= h + dp(40);
            if (i < pinOnScreen.length) {
                pinX[i] = pt[0];
                pinY[i] = pt[1] - dp(10);
                pinOnScreen[i] = on;
            }
            if (!on) continue;
            drawPin(canvas, pt[0], pt[1], i == selectedIndex,
                    s.color);
            if (zoom >= 12 || i == selectedIndex) {
                String label = s.name;
                if (label.length() > 18) {
                    label = label.substring(0, 17) + "\u2026";
                }
                // Flip the label to the left of the pin near the
                // right edge / zoom column so the name is never
                // clipped or under the zoom card, and drop it
                // below the pin near the map top (v1.22).
                float labelW = labelPaint.measureText(label);
                float lx = pt[0] + dp(12);
                if (lx + labelW > w - dp(84)) {
                    lx = pt[0] - dp(12) - labelW;
                }
                if (lx < dp(4)) lx = dp(4);
                if (lx + labelW > w - dp(4)) {
                    lx = w - dp(4) - labelW;
                }
                float ly = pt[1] - dp(12);
                if (ly < dp(16)) ly = pt[1] + dp(24);
                if (ly > h - dp(8)) ly = h - dp(8);
                canvas.drawText(label, lx, ly, labelHaloPaint);
                canvas.drawText(label, lx, ly, labelPaint);
            }
        }

        // Guide line from the blue dot to the guided spot.
        if (hasCurrent && hasGuide) {
            float[] from = new float[2];
            float[] to = new float[2];
            latLonToScreen(curLat, curLon, tz, scale, cx, cy, from);
            latLonToScreen(guideLat, guideLon, tz, scale, cx, cy, to);
            canvas.drawLine(from[0], from[1], to[0], to[1], guideCasingPaint);
            canvas.drawLine(from[0], from[1], to[0], to[1], guideLinePaint);
        }

        // Current location: accuracy circle, heading cone, blue dot.
        if (hasCurrent) {
            // Alpha trace: blue dot 255 fresh / 110 stale (opaque
            // paint), accuracy fill 36/18, ring 120/60, cone 70/35.
            // Translucent paints are never restored to 255.
            bluePaint.setAlpha(locationStale ? 110 : 255);
            accuracyPaint.setAlpha(locationStale ? 18 : 36);
            accuracyRingPaint.setAlpha(locationStale ? 60 : 120);
            conePaint.setAlpha(locationStale ? 35 : 70);
            latLonToScreen(curLat, curLon, tz, scale, cx, cy, pt);
            if (curAccuracy > 0) {
                double metresPerPixel = 156543.03392
                        * Math.cos(Math.toRadians(curLat)) / Math.pow(2.0, zoom);
                float radius = (float) (curAccuracy / metresPerPixel * labelScale);
                if (radius > dp(10)) {
                    canvas.drawCircle(pt[0], pt[1], radius, accuracyPaint);
                    canvas.drawCircle(pt[0], pt[1], radius, accuracyRingPaint);
                }
            }
            if (hasHeading) {
                conePath.reset();
                conePath.moveTo(pt[0], pt[1]);
                double a1 = Math.toRadians(heading - 28);
                double a2 = Math.toRadians(heading + 28);
                float len = dp(34);
                conePath.lineTo(pt[0] + (float) (Math.sin(a1) * len),
                        pt[1] - (float) (Math.cos(a1) * len));
                conePath.lineTo(pt[0] + (float) (Math.sin(a2) * len),
                        pt[1] - (float) (Math.cos(a2) * len));
                conePath.close();
                canvas.drawPath(conePath, conePaint);
            }
            canvas.drawCircle(pt[0], pt[1] + dp(1.5f), dp(9), shadowPaint);
            canvas.drawCircle(pt[0], pt[1], dp(9), whitePaint);
            canvas.drawCircle(pt[0], pt[1], dp(6.5f), bluePaint);
            bluePaint.setAlpha(255);
            accuracyPaint.setAlpha(36);
            accuracyRingPaint.setAlpha(120);
            conePaint.setAlpha(70);
        }

        // Small centre crosshair.
        float ccx = w / 2f;
        float ccy = centerScreenY();
        canvas.drawLine(ccx - dp(8), ccy, ccx + dp(8), ccy, crosshairPaint);
        canvas.drawLine(ccx, ccy - dp(8), ccx, ccy + dp(8), crosshairPaint);

        // Required OpenStreetMap attribution, as a pill above
        // the bottom bar. Position comes from MainActivity's
        // pill-stack layout (v1.33): normally bottom-left at
        // h-100..h-80, lifted above the undo/REC pills while
        // they show, bottom-right in tight layouts.
        String attribution = "\u00A9 OpenStreetMap contributors";
        float attrW = attributionPaint.measureText(attribution);
        float attrBottom = dp(attributionBottomDp);
        float attrLeft = attributionRight
                ? w - dp(12) - attrW - dp(16) : dp(12);
        RectF attrPill = new RectF(attrLeft,
                h - attrBottom - dp(20),
                attrLeft + attrW + dp(16), h - attrBottom);
        canvas.drawRoundRect(attrPill, dp(10), dp(10), attributionBgPaint);
        canvas.drawText(attribution, attrLeft + dp(8),
                h - attrBottom - dp(6), attributionPaint);
    }

    // One track polyline with a white casing and start/end
    // dots per segment (v1.33: no line crosses a segment
    // break). Long tracks are decimated to ~4000 drawn points
    // and near-duplicate screen points skipped, so a 50k-point
    // import still draws in one frame budget; decimation
    // always visits segment boundaries.
    private void drawTrack(Canvas canvas, Track track, int tz,
                           double scale, double cx, double cy,
                           Paint paint) {
        if (track == null || track.points.size() < 2) return;
        int n = track.points.size();
        int step = n > 4000 ? (n + 3999) / 4000 : 1;
        Path path = new Path();
        float[] pt = new float[2];
        float lastX = 0;
        float lastY = 0;
        boolean started = false;
        java.util.ArrayList<float[]> dots =
                new java.util.ArrayList<float[]>();
        int i = 0;
        while (i < n) {
            Track.Point p = track.points.get(i);
            if (Track.validLatLon(p.lat, p.lon)) {
                latLonToScreen(p.lat, p.lon, tz, scale, cx, cy, pt);
                if (!started || p.segmentStart) {
                    if (started) {
                        dots.add(new float[]{lastX, lastY});
                    }
                    path.moveTo(pt[0], pt[1]);
                    dots.add(new float[]{pt[0], pt[1]});
                    started = true;
                    lastX = pt[0];
                    lastY = pt[1];
                } else {
                    float dx = pt[0] - lastX;
                    float dy = pt[1] - lastY;
                    boolean dup = dx * dx + dy * dy < 4f;
                    if (!dup || i == n - 1
                            || track.points.get(i + 1).segmentStart) {
                        path.lineTo(pt[0], pt[1]);
                        lastX = pt[0];
                        lastY = pt[1];
                    }
                }
            }
            if (i == n - 1) break;
            int next = Math.min(n - 1, i + step);
            for (int j = i + 1; j <= next; j++) {
                if (track.points.get(j).segmentStart) {
                    next = j - 1 > i ? j - 1 : j;
                    break;
                }
            }
            i = next;
        }
        if (!started) return;
        dots.add(new float[]{lastX, lastY});
        canvas.drawPath(path, trackCasingPaint);
        canvas.drawPath(path, paint);
        for (int d = 0; d < dots.size(); d++) {
            float[] dot = dots.get(d);
            canvas.drawCircle(dot[0], dot[1], dp(4.5f), whitePaint);
            canvas.drawCircle(dot[0], dot[1], dp(3f), paint);
        }
    }

    private void drawPin(Canvas canvas, float x, float y,
                         boolean selected, int colorIndex) {
        // Per-spot pin colour (v1.31); 0 = original red.
        pinPaint.setColor(Spot.PIN_COLORS[Spot.clampColor(colorIndex)]);
        canvas.drawOval(new RectF(x - dp(7), y - dp(3), x + dp(7), y + dp(3)),
                shadowPaint);
        if (selected) {
            canvas.drawCircle(x, y - dp(14), dp(15), pinRingPaint);
        }
        Path tail = new Path();
        tail.moveTo(x - dp(6), y - dp(8));
        tail.lineTo(x + dp(6), y - dp(8));
        tail.lineTo(x, y);
        tail.close();
        canvas.drawPath(tail, pinPaint);
        canvas.drawCircle(x, y - dp(14), dp(10), whitePaint);
        canvas.drawCircle(x, y - dp(14), dp(8), pinPaint);
        canvas.drawCircle(x, y - dp(14), dp(3), whitePaint);
    }

    // ---------- Tiles ----------

    private Bitmap getTile(final int z, final int x, final int y) {
        final String key = z + "/" + x + "/" + y;
        Bitmap bmp = tileCache.get(key);
        if (bmp != null) return bmp;
        synchronized (failedTiles) {
            Long failedAt = failedTiles.get(key);
            if (failedAt != null
                    && System.currentTimeMillis() - failedAt.longValue()
                            < TILE_RETRY_MS) {
                return null; // recently failed: do not hammer the network
            }
        }
        final int generation = tileGeneration;
        synchronized (pending) {
            if (pending.containsKey(key)) return null;
            pending.put(key, Integer.valueOf(generation));
        }
        try {
            ensureExecutor().execute(new Runnable() {
                public void run() {
                    try {
                        if (generation != tileGeneration) {
                            // Viewport moved on while queued: drop
                            // without downloading. Redraw so the tile
                            // re-queues if it is still on screen.
                            postInvalidate();
                            return;
                        }
                        Bitmap loaded = loadTile(z, x, y);
                        if (loaded != null) {
                            synchronized (failedTiles) {
                                failedTiles.remove(key);
                            }
                            tileCache.put(key, loaded);
                            postInvalidate();
                        } else {
                            recordTileFailure(key);
                        }
                    } catch (Exception e) {
                        // Offline / tile error: back off before retrying.
                        recordTileFailure(key);
                    } finally {
                        synchronized (pending) {
                            // Only clear our own entry: a newer task
                            // for the same tile may have replaced it.
                            Integer current = pending.get(key);
                            if (current != null
                                    && current.intValue() == generation) {
                                pending.remove(key);
                            }
                        }
                    }
                }
            });
        } catch (RuntimeException e) {
            synchronized (pending) {
                Integer current = pending.get(key);
                if (current != null && current.intValue() == generation) {
                    pending.remove(key);
                }
            }
        }
        return null;
    }

    private static boolean isValidTile(Bitmap bmp) {
        return bmp != null && bmp.getWidth() == 256 && bmp.getHeight() == 256;
    }

    private Bitmap decodeTileFile(File file) {
        Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
        return isValidTile(bmp) ? bmp : null;
    }

    // Sidecar "<tile>.png.meta": line 1 = ETag, line 2 = Last-Modified,
    // either may be empty. Lets a refresh be a conditional request
    // (304 = keep the cached file) instead of a full re-download.
    private String[] readTileMeta(File metaFile) {
        String[] meta = new String[]{null, null};
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(metaFile));
            String etag = reader.readLine();
            String lastModified = reader.readLine();
            if (etag != null && etag.length() > 0) meta[0] = etag;
            if (lastModified != null && lastModified.length() > 0) {
                meta[1] = lastModified;
            }
        } catch (Exception e) {
            // No / unreadable sidecar: unconditional request.
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Exception e) {
                    // Ignore.
                }
            }
        }
        return meta;
    }

    private void writeTileMeta(File metaFile, String etag,
                               String lastModified) {
        FileWriter writer = null;
        try {
            writer = new FileWriter(metaFile);
            writer.write(etag == null ? "" : etag);
            writer.write("\n");
            writer.write(lastModified == null ? "" : lastModified);
            writer.write("\n");
        } catch (Exception e) {
            // Validators are an optimisation only.
        } finally {
            if (writer != null) {
                try {
                    writer.close();
                } catch (Exception e) {
                    // Ignore.
                }
            }
        }
    }

    private Bitmap loadTile(int z, int x, int y) throws Exception {
        if (!tileDir.exists()) tileDir.mkdirs();
        File file = new File(tileDir, z + "_" + x + "_" + y + ".png");
        File metaFile = new File(tileDir, file.getName() + ".meta");
        boolean haveFile = file.exists() && file.length() > 0;
        if (haveFile) {
            long age = System.currentTimeMillis() - file.lastModified();
            if (age < TILE_MAX_AGE_MS) {
                Bitmap bmp = decodeTileFile(file);
                if (bmp != null) return bmp;
                file.delete(); // corrupt / wrong-size cache entry
                metaFile.delete();
                haveFile = false;
            }
        }
        // Stale or missing: (re)download, conditionally when we hold
        // validators for the cached copy.
        String[] meta = haveFile ? readTileMeta(metaFile)
                : new String[]{null, null};
        TileDownload download;
        try {
            download = downloadTile(z, x, y, meta[0], meta[1]);
        } catch (Exception e) {
            // Refresh threw (offline, DNS, timeout): a stale tile
            // beats a blank square.
            if (haveFile) {
                Bitmap stale = decodeTileFile(file);
                if (stale != null) return stale;
            }
            throw e;
        }
        if (download.notModified && haveFile) {
            // 304: cached copy is current; restart its freshness clock.
            file.setLastModified(System.currentTimeMillis());
            Bitmap bmp = decodeTileFile(file);
            if (bmp != null) return bmp;
            file.delete();
            metaFile.delete();
            return null;
        }
        if (download.bytes != null) {
            Bitmap bmp = BitmapFactory.decodeByteArray(
                    download.bytes, 0, download.bytes.length);
            if (isValidTile(bmp)) {
                FileOutputStream fos = new FileOutputStream(file);
                try {
                    fos.write(download.bytes);
                } finally {
                    fos.close();
                }
                writeTileMeta(metaFile, download.etag,
                        download.lastModified);
                return bmp;
            }
            // Undecodable or not 256x256: treat as failure, do not
            // cache it, fall through to the stale copy if any.
        }
        if (haveFile) {
            // Refresh failed (offline / HTTP error / bad body).
            return decodeTileFile(file);
        }
        return null;
    }

    private static class TileDownload {
        byte[] bytes;
        String etag;
        String lastModified;
        boolean notModified;
    }

    private TileDownload downloadTile(int z, int x, int y,
                                      String etag, String lastModified)
            throws Exception {
        TileDownload result = new TileDownload();
        URL url = new URL("https://tile.openstreetmap.org/" + z + "/" + x + "/" + y + ".png");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        if (etag != null) conn.setRequestProperty("If-None-Match", etag);
        if (lastModified != null) {
            conn.setRequestProperty("If-Modified-Since", lastModified);
        }
        InputStream in = null;
        try {
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                result.notModified = true;
                return result;
            }
            if (code != 200) return result;
            if (conn.getContentLength() > MAX_TILE_BYTES) return result;
            result.etag = conn.getHeaderField("ETag");
            result.lastModified = conn.getHeaderField("Last-Modified");
            in = conn.getInputStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (baos.size() + n > MAX_TILE_BYTES) {
                    // Oversized body is not a tile: fail, cache nothing.
                    result.bytes = null;
                    return result;
                }
                baos.write(buf, 0, n);
            }
            result.bytes = baos.toByteArray();
            return result;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception e) {
                    // Ignore.
                }
            }
            conn.disconnect();
        }
    }

    // Keep the on-disk tile cache under the cap, oldest tiles first.
    private void pruneTileCache() {
        try {
            if (!tileDir.exists()) return;
            File[] files = tileDir.listFiles();
            if (files == null) return;
            long total = 0;
            for (int i = 0; i < files.length; i++) total += files[i].length();
            if (total <= TILE_CACHE_MAX_BYTES) return;
            Arrays.sort(files, new Comparator<File>() {
                public int compare(File a, File b) {
                    long diff = a.lastModified() - b.lastModified();
                    if (diff < 0) return -1;
                    if (diff > 0) return 1;
                    return 0;
                }
            });
            long target = TILE_CACHE_MAX_BYTES * 4 / 5;
            for (int i = 0; i < files.length && total > target; i++) {
                long len = files[i].length();
                if (files[i].delete()) {
                    total -= len;
                    // Drop the validator sidecar with its tile.
                    if (files[i].getName().endsWith(".png")) {
                        new File(tileDir,
                                files[i].getName() + ".meta").delete();
                    }
                }
            }
        } catch (Exception e) {
            // Cache housekeeping must never break the map.
        }
    }


    private void recordTileFailure(String key) {
        synchronized (failedTiles) {
            failedTiles.put(key, Long.valueOf(System.currentTimeMillis()));
            if (failedTiles.size() > 512) {
                long cutoff = System.currentTimeMillis() - TILE_RETRY_MS;
                java.util.Iterator<java.util.Map.Entry<String, Long>> it =
                        failedTiles.entrySet().iterator();
                while (it.hasNext()) {
                    if (it.next().getValue().longValue() < cutoff) it.remove();
                }
            }
        }
    }

    // Draw the matching quadrant of the cached parent (z-1) tile.
    private boolean drawParentTile(Canvas canvas, int z, int x, int y,
                                   RectF dest) {
        Bitmap parent = tileCache.get((z - 1) + "/" + (x / 2) + "/" + (y / 2));
        if (parent == null) return false;
        int half = parent.getWidth() / 2;
        int sx = (x % 2) * half;
        int sy = (y % 2) * half;
        Rect src = new Rect(sx, sy, sx + half, sy + half);
        canvas.drawBitmap(parent, src, dest, tilePaint);
        return true;
    }

    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureExecutor();
        invalidate();
    }

    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        // shutdownNow drops queued tasks, whose finally blocks then
        // never run to clear pending. Clear pending here and bump the
        // generation so any still-running task cannot clear a pending
        // entry queued after a later reattach. ensureExecutor()
        // recreates the pool on reattach / next tile request.
        tileGeneration++;
        synchronized (pending) {
            pending.clear();
        }
        synchronized (this) {
            if (executor != null) {
                executor.shutdownNow();
                executor = null;
            }
        }
    }

    // ---------- Touch: drag to pan, pinch / double-tap to zoom ----------

    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            lastX = event.getX();
            lastY = event.getY();
            downX = event.getX();
            downY = event.getY();
            dragging = true;
            dragNotified = false;
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            // Pinch starting: stop one-finger panning.
            dragging = false;
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            // Pinch ending. If one finger remains, resume panning
            // from that finger instead of staying dead until every
            // finger lifts. Pointer count here still includes the
            // finger being lifted.
            if (event.getPointerCount() == 2) {
                int remaining = event.getActionIndex() == 0 ? 1 : 0;
                lastX = event.getX(remaining);
                lastY = event.getY(remaining);
                downX = lastX;
                downY = lastY;
                dragging = true;
            } else {
                dragging = false;
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (dragging && event.getPointerCount() == 1
                    && !scaleDetector.isInProgress()) {
                float dx = event.getX() - lastX;
                float dy = event.getY() - lastY;
                lastX = event.getX();
                lastY = event.getY();
                if (dx != 0 || dy != 0) {
                    double cx = lonToWorldX(centerLon, zoom) - dx / labelScale;
                    double cy = latToWorldY(centerLat, zoom) - dy / labelScale;
                    centerLon = worldXToLon(cx, zoom);
                    centerLat = worldYToLat(cy, zoom);
                    invalidate();
                    float totalDx = event.getX() - downX;
                    float totalDy = event.getY() - downY;
                    if (!dragNotified
                            && totalDx * totalDx + totalDy * totalDy > dp(10) * dp(10)) {
                        dragNotified = true;
                        if (listener != null) listener.onMapDragged();
                    }
                }
            }
        } else if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            dragging = false;
            // Pan/zoom finished: drop queued tiles for the old
            // viewport if it moved significantly.
            checkViewportGeneration();
        }
        return true;
    }
}
