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
// intercardinal letters, degree pill at the bottom. The dial rotates so
// the current heading is at the top. Heading is fed in from MainActivity.
public class CompassView extends View {
    private float heading = 0f; // degrees, 0 = north, clockwise
    private boolean hasHeading = false;
    private float guideBearing = 0f; // absolute bearing to guided spot
    private boolean hasGuide = false;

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

        mutedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        mutedPaint.setColor(Color.rgb(100, 116, 139));
        mutedPaint.setTextAlign(Paint.Align.CENTER);
        mutedPaint.setFakeBoldText(true);

        northPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        northPaint.setColor(Color.rgb(211, 47, 47));
        northPaint.setTextAlign(Paint.Align.CENTER);
        northPaint.setFakeBoldText(true);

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

        shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadowPaint.setColor(Color.argb(60, 0, 0, 0));
        shadowPaint.setStyle(Paint.Style.FILL);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setHeading(float degrees) {
        heading = degrees;
        hasHeading = true;
        invalidate();
    }

    // Orange marker on the rim showing where the guided spot lies
    // relative to the way the phone is facing. Walk so it sits at the top.
    public void setGuideBearing(float degrees, boolean active) {
        if (hasGuide == active
                && Math.abs(guideBearing - degrees) < 0.5f) return;
        guideBearing = degrees;
        hasGuide = active;
        invalidate();
    }

    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float r = Math.min(cx, cy) - dp(2);

        canvas.drawCircle(cx, cy, r, bgPaint);
        canvas.drawCircle(cx, cy, r - dp(0.5f), ringPaint);
        canvas.drawCircle(cx, cy, r - dp(34), innerRingPaint);

        // Rotating dial: ticks + cardinal / intercardinal letters.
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
        northPaint.setTextSize(dp(16));
        textPaint.setTextSize(dp(14));
        mutedPaint.setTextSize(dp(9));
        drawLetter(canvas, "N", cx, cy - lr, northPaint);
        drawLetter(canvas, "E", cx + lr, cy, textPaint);
        drawLetter(canvas, "S", cx, cy + lr, textPaint);
        drawLetter(canvas, "W", cx - lr, cy, textPaint);
        double d45 = lr * 0.7071;
        drawLetter(canvas, "NE", cx + (float) d45, cy - (float) d45, mutedPaint);
        drawLetter(canvas, "SE", cx + (float) d45, cy + (float) d45, mutedPaint);
        drawLetter(canvas, "SW", cx - (float) d45, cy + (float) d45, mutedPaint);
        drawLetter(canvas, "NW", cx - (float) d45, cy - (float) d45, mutedPaint);
        canvas.restore();

        // Fixed needle pointing up (direction the phone faces).
        Path needle = new Path();
        needle.moveTo(cx, cy - r + dp(32));
        needle.lineTo(cx - dp(5.5f), cy);
        needle.lineTo(cx + dp(5.5f), cy);
        needle.close();
        canvas.drawPath(needle, needlePaint);

        Path tail = new Path();
        tail.moveTo(cx, cy + r - dp(32));
        tail.lineTo(cx - dp(5.5f), cy);
        tail.lineTo(cx + dp(5.5f), cy);
        tail.close();
        canvas.drawPath(tail, needleTailPaint);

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

        // Degree pill under the centre.
        String label = hasHeading ? (Math.round(heading) + "\u00B0") : "--\u00B0";
        float textW = pillTextPaint.measureText(label);
        float pillW = textW + dp(16);
        float pillH = dp(18);
        float pillTop = cy + r - dp(21);
        RectF pill = new RectF(cx - pillW / 2f, pillTop,
                cx + pillW / 2f, pillTop + pillH);
        canvas.drawRoundRect(pill, pillH / 2f, pillH / 2f, pillPaint);
        Paint.FontMetrics fm = pillTextPaint.getFontMetrics();
        float baseline = pillTop + pillH / 2f - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(label, cx, baseline, pillTextPaint);
    }

    private void drawLetter(Canvas canvas, String s, float x, float y, Paint p) {
        Paint.FontMetrics fm = p.getFontMetrics();
        float baseline = y - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(s, x, baseline, p);
    }
}
