package com.compassmap;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

// Round compass dial (v1.2 polish): white face, slate ticks, red north,
// intercardinal letters, degree pill at the bottom. The ticks, letters
// and red needle all rotate together by -heading (v1.25), so the needle
// swings to point to true north as the phone turns and the N letter
// travels with it (facing east, needle and N point left). Letters are
// counter-rotated to stay upright; the top index mark and degree pill
// stay fixed. (v1.24 rotated the needle alone against a fixed dial, so
// facing east the needle pointed at the W letter; before that the dial
// rotated and the needle stayed fixed pointing up, which read as a
// stuck needle.) Heading is fed in from MainActivity, already in the
// selected north frame (true or magnetic, v1.28): the degree pill
// labels it degT or degM, and the guide / sun / Qibla rim markers are
// fed in the same frame so marker-minus-heading stays correct in
// both modes. A small fixed dot at the upper-left rim shows sensor
// accuracy (green/amber/orange/red, grey = unknown).
public class CompassView extends View {
    private float heading = 0f; // degrees, 0 = north, clockwise
    private boolean hasHeading = false;
    private boolean magneticNorth = false;
    private float guideBearing = 0f; // bearing to guided spot
    private boolean hasGuide = false;
    private float sunBearing = 0f; // bearing to the sun
    private boolean hasSun = false;
    private float qiblaBearing = 0f; // bearing to the Kaaba
    private boolean hasQibla = false;
    private float targetBearing = 0f; // locked target bearing (v1.31)
    private boolean hasTarget = false;
    private boolean nightTheme = false;
    // SensorManager SENSOR_STATUS_* values; -1 = unknown yet.
    private int accuracyState = -1;
    // Heading at last invalidate, for the >=1 degree redraw throttle.
    private float lastDrawnHeading = -999f;

    // Reused every draw instead of allocating: needle/tail paths and
    // FontMetrics holders (refreshed via Paint.getFontMetrics(fm)).
    private final Path needlePath = new Path();
    private final Path tailPath = new Path();
    private final Path indexPath = new Path();
    private final Path targetPath = new Path();
    private final Paint.FontMetrics pillFontMetrics = new Paint.FontMetrics();
    private final Paint.FontMetrics letterFontMetrics = new Paint.FontMetrics();

    private Paint bgPaint;
    private Paint ringPaint;
    private Paint innerRingPaint;
    private Paint tickPaint;
    private Paint tickMajorPaint;
    private Paint textPaint;
    private Paint mutedPaint;
    private Paint northPaint;
    private Paint needlePaint;
    private Paint needleTailPaint;
    private Paint hubPaint;
    private Paint hubRingPaint;
    private Paint pillPaint;
    private Paint pillTextPaint;
    private Paint guidePaint;
    private Paint guideRingPaint;
    private Paint shadowPaint;
    private Paint indexPaint;
    private Paint sunPaint;
    private Paint qiblaPaint;
    private Paint accuracyPaint;
    private Paint targetPaint;

    public CompassView(Context ctx) {
        super(ctx);
        init();
    }

    public CompassView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init();
    }

    private void init() {
        bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bgPaint.setColor(Color.argb(244, 255, 255, 255));
        bgPaint.setStyle(Paint.Style.FILL);

        ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ringPaint.setColor(Color.rgb(226, 232, 240));
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(1));

        innerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        innerRingPaint.setColor(Color.rgb(238, 242, 247));
        innerRingPaint.setStyle(Paint.Style.STROKE);
        innerRingPaint.setStrokeWidth(dp(1));

        tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        tickPaint.setColor(Color.rgb(148, 163, 184));
        tickPaint.setStrokeWidth(dp(1.2f));
        tickPaint.setStrokeCap(Paint.Cap.ROUND);

        tickMajorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        tickMajorPaint.setColor(Color.rgb(71, 85, 105));
        tickMajorPaint.setStrokeWidth(dp(2));
        tickMajorPaint.setStrokeCap(Paint.Cap.ROUND);

        textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.rgb(23, 32, 42));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);
        textPaint.setTextSize(dp(14));

        mutedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        mutedPaint.setColor(Color.rgb(100, 116, 139));
        mutedPaint.setTextAlign(Paint.Align.CENTER);
        mutedPaint.setFakeBoldText(true);
        mutedPaint.setTextSize(dp(9));

        northPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        northPaint.setColor(Color.rgb(211, 47, 47));
        northPaint.setTextAlign(Paint.Align.CENTER);
        northPaint.setFakeBoldText(true);
        northPaint.setTextSize(dp(16));

        needlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        needlePaint.setColor(Color.rgb(211, 47, 47));
        needlePaint.setStyle(Paint.Style.FILL);

        needleTailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        needleTailPaint.setColor(Color.rgb(148, 163, 184));
        needleTailPaint.setStyle(Paint.Style.FILL);

        hubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        hubPaint.setColor(Color.WHITE);
        hubPaint.setStyle(Paint.Style.FILL);

        hubRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        hubRingPaint.setColor(Color.rgb(71, 85, 105));
        hubRingPaint.setStyle(Paint.Style.STROKE);
        hubRingPaint.setStrokeWidth(dp(1.5f));

        pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        pillPaint.setColor(Color.rgb(15, 23, 42));
        pillPaint.setStyle(Paint.Style.FILL);

        pillTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        pillTextPaint.setColor(Color.WHITE);
        pillTextPaint.setTextAlign(Paint.Align.CENTER);
        pillTextPaint.setFakeBoldText(true);
        pillTextPaint.setTextSize(dp(11));

        guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        guidePaint.setColor(Color.rgb(245, 124, 0));
        guidePaint.setStyle(Paint.Style.FILL);

        guideRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        guideRingPaint.setColor(Color.WHITE);
        guideRingPaint.setStyle(Paint.Style.FILL);

        indexPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        indexPaint.setColor(Color.rgb(71, 85, 105));
        indexPaint.setStyle(Paint.Style.FILL);

        shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadowPaint.setColor(Color.argb(60, 0, 0, 0));
        shadowPaint.setStyle(Paint.Style.FILL);

        // Rim markers (v1.28): sun = yellow, Qibla = green. Both
        // smaller than the orange guide marker and drawn under it,
        // so guiding always wins when markers overlap.
        sunPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        sunPaint.setColor(Color.rgb(234, 179, 8));
        sunPaint.setStyle(Paint.Style.FILL);

        qiblaPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        qiblaPaint.setColor(Color.rgb(22, 163, 74));
        qiblaPaint.setStyle(Paint.Style.FILL);

        accuracyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        accuracyPaint.setColor(Color.rgb(148, 163, 184));
        accuracyPaint.setStyle(Paint.Style.FILL);

        // Target bearing marker (v1.31): magenta triangle on the
        // rim, distinct from sun yellow / Qibla green / guide
        // orange / accuracy dot.
        targetPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        targetPaint.setColor(Color.rgb(192, 38, 211));
        targetPaint.setStyle(Paint.Style.FILL);
    }

    // Night/red dial palette (v1.31). Off restores the exact
    // day colours set in init().
    public void setNightTheme(boolean night) {
        if (nightTheme == night) return;
        nightTheme = night;
        if (night) {
            bgPaint.setColor(Color.argb(244, 26, 6, 6));
            ringPaint.setColor(Color.rgb(90, 31, 26));
            innerRingPaint.setColor(Color.rgb(58, 19, 15));
            tickPaint.setColor(Color.rgb(168, 90, 78));
            tickMajorPaint.setColor(Color.rgb(255, 138, 117));
            textPaint.setColor(Color.rgb(255, 180, 162));
            mutedPaint.setColor(Color.rgb(196, 106, 90));
            northPaint.setColor(Color.rgb(255, 59, 48));
            needlePaint.setColor(Color.rgb(255, 59, 48));
            needleTailPaint.setColor(Color.rgb(122, 58, 50));
            hubPaint.setColor(Color.rgb(42, 13, 11));
            hubRingPaint.setColor(Color.rgb(255, 138, 117));
            pillPaint.setColor(Color.rgb(67, 23, 19));
            pillTextPaint.setColor(Color.rgb(255, 217, 210));
            guideRingPaint.setColor(Color.rgb(255, 233, 228));
            indexPaint.setColor(Color.rgb(255, 138, 117));
        } else {
            bgPaint.setColor(Color.argb(244, 255, 255, 255));
            ringPaint.setColor(Color.rgb(226, 232, 240));
            innerRingPaint.setColor(Color.rgb(238, 242, 247));
            tickPaint.setColor(Color.rgb(148, 163, 184));
            tickMajorPaint.setColor(Color.rgb(71, 85, 105));
            textPaint.setColor(Color.rgb(23, 32, 42));
            mutedPaint.setColor(Color.rgb(100, 116, 139));
            northPaint.setColor(Color.rgb(211, 47, 47));
            needlePaint.setColor(Color.rgb(211, 47, 47));
            needleTailPaint.setColor(Color.rgb(148, 163, 184));
            hubPaint.setColor(Color.WHITE);
            hubRingPaint.setColor(Color.rgb(71, 85, 105));
            pillPaint.setColor(Color.rgb(15, 23, 42));
            pillTextPaint.setColor(Color.WHITE);
            guideRingPaint.setColor(Color.WHITE);
            indexPaint.setColor(Color.rgb(71, 85, 105));
        }
        invalidate();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private static float normalize360(float degrees) {
        float d = degrees % 360f;
        if (d < 0f) d += 360f;
        return d;
    }

    // Smallest absolute difference between two headings, wrap-aware.
    private static float headingDiff(float a, float b) {
        float diff = Math.abs(normalize360(a) - normalize360(b));
        return diff > 180f ? 360f - diff : diff;
    }

    public void setHeading(float degrees) {
        heading = normalize360(degrees);
        boolean first = !hasHeading;
        hasHeading = true;
        // Throttle: sensor updates arrive far faster than the dial can
        // visibly change. Redraw only on a >=1 degree move (wrap-aware);
        // the stored heading still tracks the latest value, and a guide
        // bearing change invalidates via setGuideBearing below.
        if (first || headingDiff(heading, lastDrawnHeading) >= 1.0f) {
            lastDrawnHeading = heading;
            invalidate();
        }
    }

    // Orange marker on the rim showing where the guided spot lies
    // relative to the way the phone is facing (drawn at
    // guideBearing - heading, so a spot due north sits at the N
    // letter wherever the rotating dial has carried it). Turn until
    // it sits at the top index mark.
    public void setGuideBearing(float degrees, boolean active) {
        float normalized = normalize360(degrees);
        if (hasGuide == active
                && headingDiff(guideBearing, normalized) < 0.5f) return;
        guideBearing = normalized;
        hasGuide = active;
        lastDrawnHeading = heading;
        invalidate();
    }

    // True/magnetic label for the degree pill (v1.28). The heading
    // value itself is converted by MainActivity.
    public void setMagneticNorth(boolean magnetic) {
        if (magneticNorth == magnetic) return;
        magneticNorth = magnetic;
        invalidate();
    }

    // Yellow sun marker on the rim (v1.28), bearing already in
    // the current north frame like the guide marker.
    public void setSunBearing(float degrees, boolean active) {
        float normalized = normalize360(degrees);
        if (hasSun == active
                && headingDiff(sunBearing, normalized) < 0.5f) return;
        sunBearing = normalized;
        hasSun = active;
        lastDrawnHeading = heading;
        invalidate();
    }

    // Green Qibla marker on the rim (v1.28), same frame rule.
    public void setQiblaBearing(float degrees, boolean active) {
        float normalized = normalize360(degrees);
        if (hasQibla == active
                && headingDiff(qiblaBearing, normalized) < 0.5f) return;
        qiblaBearing = normalized;
        hasQibla = active;
        lastDrawnHeading = heading;
        invalidate();
    }

    // Magenta target-bearing triangle (v1.31), bearing already
    // in the current north frame like the guide marker, so it
    // meets the top index when the phone faces the target in
    // both true and magnetic modes.
    public void setTargetBearing(float degrees, boolean active) {
        float normalized = normalize360(degrees);
        if (hasTarget == active
                && headingDiff(targetBearing, normalized) < 0.5f) {
            return;
        }
        targetBearing = normalized;
        hasTarget = active;
        lastDrawnHeading = heading;
        invalidate();
    }

    // Sensor accuracy dot (v1.28): SensorManager status values
    // 3 high / 2 medium / 1 low / 0 unreliable, -1 unknown.
    public void setAccuracyState(int state) {
        if (accuracyState == state) return;
        accuracyState = state;
        invalidate();
    }

    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        // Draw in 108dp design space, scaled to the actual view
        // size, so a shrunk dial (60-84dp in narrow/short split
        // panes, v1.23) keeps its letters, needle and degree
        // pill proportional instead of clipping.
        float scale = Math.min(getWidth(), getHeight()) / dp(108);
        canvas.save();
        canvas.translate(getWidth() / 2f, getHeight() / 2f);
        canvas.scale(scale, scale);
        canvas.translate(-dp(54), -dp(54));
        float cx = dp(54);
        float cy = dp(54);
        float r = dp(52);

        canvas.drawCircle(cx, cy, r, bgPaint);
        canvas.drawCircle(cx, cy, r - dp(0.5f), ringPaint);
        canvas.drawCircle(cx, cy, r - dp(34), innerRingPaint);

        // Rotating dial: ticks + cardinal / intercardinal letters +
        // needle all turn together by -heading, so the red needle
        // points to true north and the N letter travels with it.
        // Facing east (heading 90) north is to the left, so needle
        // and N point left; facing south (180) they point down;
        // facing west (270) they point right.
        canvas.save();
        canvas.rotate(-heading, cx, cy);
        for (int deg = 0; deg < 360; deg += 15) {
            boolean major = (deg % 90 == 0);
            boolean medium = (deg % 45 == 0);
            double rad = Math.toRadians(deg);
            float inner = major ? r - dp(13) : (medium ? r - dp(10) : r - dp(7));
            float x1 = cx + (float) (Math.sin(rad) * inner);
            float y1 = cy - (float) (Math.cos(rad) * inner);
            float x2 = cx + (float) (Math.sin(rad) * (r - dp(4)));
            float y2 = cy - (float) (Math.cos(rad) * (r - dp(4)));
            canvas.drawLine(x1, y1, x2, y2, major ? tickMajorPaint : tickPaint);
        }
        float lr = r - dp(27);
        drawLetter(canvas, "N", cx, cy - lr, northPaint);
        drawLetter(canvas, "E", cx + lr, cy, textPaint);
        drawLetter(canvas, "S", cx, cy + lr, textPaint);
        drawLetter(canvas, "W", cx - lr, cy, textPaint);
        double d45 = lr * 0.7071;
        drawLetter(canvas, "NE", cx + (float) d45, cy - (float) d45, mutedPaint);
        drawLetter(canvas, "SE", cx + (float) d45, cy + (float) d45, mutedPaint);
        drawLetter(canvas, "SW", cx - (float) d45, cy + (float) d45, mutedPaint);
        drawLetter(canvas, "NW", cx - (float) d45, cy - (float) d45, mutedPaint);

        // Needle + tail, inside the same -heading rotation as the
        // ticks and letters: red end points to true north, under
        // the N letter.
        needlePath.reset();
        needlePath.moveTo(cx, cy - r + dp(32));
        needlePath.lineTo(cx - dp(5.5f), cy);
        needlePath.lineTo(cx + dp(5.5f), cy);
        needlePath.close();
        canvas.drawPath(needlePath, needlePaint);

        tailPath.reset();
        tailPath.moveTo(cx, cy + r - dp(32));
        tailPath.lineTo(cx - dp(5.5f), cy);
        tailPath.lineTo(cx + dp(5.5f), cy);
        tailPath.close();
        canvas.drawPath(tailPath, needleTailPaint);
        canvas.restore();

        // Small fixed index mark at the top of the rim: the direction
        // the phone faces (top of the screen), so the rotating dial
        // can be read against it. Drawn after the rotation restore,
        // so it never moves.
        indexPath.reset();
        indexPath.moveTo(cx, cy - r + dp(9));
        indexPath.lineTo(cx - dp(4.5f), cy - r + dp(1.5f));
        indexPath.lineTo(cx + dp(4.5f), cy - r + dp(1.5f));
        indexPath.close();
        canvas.drawPath(indexPath, indexPaint);

        // Sensor accuracy dot, fixed at the upper-left rim
        // (v1.28): green high, amber medium, orange low, red
        // unreliable, grey unknown. Drawn before the travelling
        // markers so they pass over it.
        int accuracyColor;
        if (accuracyState >= 3) {
            accuracyColor = Color.rgb(22, 163, 74);
        } else if (accuracyState == 2) {
            accuracyColor = Color.rgb(217, 119, 6);
        } else if (accuracyState == 1) {
            accuracyColor = Color.rgb(234, 88, 12);
        } else if (accuracyState == 0) {
            accuracyColor = Color.rgb(211, 47, 47);
        } else {
            accuracyColor = Color.rgb(148, 163, 184);
        }
        accuracyPaint.setColor(accuracyColor);
        float accOff = (r - dp(9)) * 0.7071f;
        canvas.drawCircle(cx - accOff, cy - accOff, dp(4.5f),
                guideRingPaint);
        canvas.drawCircle(cx - accOff, cy - accOff, dp(3.2f),
                accuracyPaint);

        // Sun (yellow) and Qibla (green) rim markers (v1.28),
        // smaller than the guide marker and under it.
        if (hasSun) {
            double rel = Math.toRadians(sunBearing - heading);
            float sx = cx + (float) (Math.sin(rel) * (r - dp(9)));
            float sy = cy - (float) (Math.cos(rel) * (r - dp(9)));
            canvas.drawCircle(sx, sy, dp(5), guideRingPaint);
            canvas.drawCircle(sx, sy, dp(3.6f), sunPaint);
        }
        if (hasQibla) {
            double rel = Math.toRadians(qiblaBearing - heading);
            float qx = cx + (float) (Math.sin(rel) * (r - dp(9)));
            float qy = cy - (float) (Math.cos(rel) * (r - dp(9)));
            canvas.drawCircle(qx, qy, dp(5), guideRingPaint);
            canvas.drawCircle(qx, qy, dp(3.6f), qiblaPaint);
        }

        if (hasTarget) {
            // Triangle pointing outward at the rim (v1.31),
            // under the guide marker so guiding wins overlaps.
            double rel = Math.toRadians(targetBearing - heading);
            float sin = (float) Math.sin(rel);
            float cos = (float) Math.cos(rel);
            float tipX = cx + sin * (r - dp(2));
            float tipY = cy - cos * (r - dp(2));
            float baseX = cx + sin * (r - dp(13));
            float baseY = cy - cos * (r - dp(13));
            // Tangent direction for the triangle base corners.
            float tanX = cos;
            float tanY = sin;
            targetPath.reset();
            targetPath.moveTo(tipX, tipY);
            targetPath.lineTo(baseX - tanX * dp(5.5f),
                    baseY - tanY * dp(5.5f));
            targetPath.lineTo(baseX + tanX * dp(5.5f),
                    baseY + tanY * dp(5.5f));
            targetPath.close();
            canvas.drawPath(targetPath, guideRingPaint);
            // Slightly smaller magenta triangle inside the ring
            // colour outline drawn above.
            float inTipX = cx + sin * (r - dp(4));
            float inTipY = cy - cos * (r - dp(4));
            float inBaseX = cx + sin * (r - dp(12));
            float inBaseY = cy - cos * (r - dp(12));
            targetPath.reset();
            targetPath.moveTo(inTipX, inTipY);
            targetPath.lineTo(inBaseX - tanX * dp(4),
                    inBaseY - tanY * dp(4));
            targetPath.lineTo(inBaseX + tanX * dp(4),
                    inBaseY + tanY * dp(4));
            targetPath.close();
            canvas.drawPath(targetPath, targetPaint);
        }

        if (hasGuide) {
            double rel = Math.toRadians(guideBearing - heading);
            float gx = cx + (float) (Math.sin(rel) * (r - dp(9)));
            float gy = cy - (float) (Math.cos(rel) * (r - dp(9)));
            canvas.drawCircle(gx, gy + dp(1), dp(7), shadowPaint);
            canvas.drawCircle(gx, gy, dp(7), guideRingPaint);
            canvas.drawCircle(gx, gy, dp(5), guidePaint);
        }

        canvas.drawCircle(cx, cy, dp(5), hubPaint);
        canvas.drawCircle(cx, cy, dp(5), hubRingPaint);

        // Degree pill under the centre. % 360 so 359.6 shows 0, never 360.
        // T/M suffix names the north frame (v1.28).
        int shown = ((Math.round(heading) % 360) + 360) % 360;
        String label = hasHeading
                ? (shown + "\u00B0" + (magneticNorth ? "M" : "T"))
                : "--\u00B0";
        float textW = pillTextPaint.measureText(label);
        float pillW = textW + dp(16);
        float pillH = dp(18);
        float pillTop = cy + r - dp(21);
        RectF pill = new RectF(cx - pillW / 2f, pillTop,
                cx + pillW / 2f, pillTop + pillH);
        canvas.drawRoundRect(pill, pillH / 2f, pillH / 2f, pillPaint);
        pillTextPaint.getFontMetrics(pillFontMetrics);
        float baseline = pillTop + pillH / 2f
                - (pillFontMetrics.ascent + pillFontMetrics.descent) / 2f;
        canvas.drawText(label, cx, baseline, pillTextPaint);
        canvas.restore();
    }

    // Letters ride the rotating dial but are counter-rotated by
    // +heading around their own centre so they stay upright and
    // readable at every heading.
    private void drawLetter(Canvas canvas, String s, float x, float y, Paint p) {
        p.getFontMetrics(letterFontMetrics);
        float baseline = y
                - (letterFontMetrics.ascent + letterFontMetrics.descent) / 2f;
        canvas.save();
        canvas.rotate(heading, x, y);
        canvas.drawText(s, x, baseline, p);
        canvas.restore();
    }
}
