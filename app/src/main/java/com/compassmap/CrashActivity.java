package com.compassmap;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

// Shows the stack trace saved by CompassApp after a crash, in the same
// floating-card style as the rest of the app, so the user can screenshot
// or copy the exact error instead of the app just closing.
//
// Every exit path (Relaunch, Close, Back) marks the saved crash
// consumed via CompassApp.clearSavedCrash() before leaving, so
// MainActivity never shows the same crash again as a dialog.
// Rotation does not consume it: the trace is re-read from
// savedInstanceState / intent / prefs in onCreate.
public class CrashActivity extends Activity {

    private static final int COLOR_INK = Color.rgb(23, 32, 42);
    private static final int COLOR_MUTED = Color.rgb(100, 116, 139);
    private static final int COLOR_ACCENT = Color.rgb(20, 99, 216);
    private static final int COLOR_ACCENT_DARK = Color.rgb(13, 71, 161);
    private static final int COLOR_STROKE = Color.rgb(226, 232, 240);
    private static final int COLOR_SECONDARY = Color.rgb(238, 242, 247);
    private static final int COLOR_SECONDARY_PRESSED =
            Color.rgb(219, 228, 240);

    private String trace = "";

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        trace = resolveTrace(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(15, 23, 42));
        root.setPadding(dp(16), dp(24), dp(16), dp(16));
        applyWindowInsets(root);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg(Color.WHITE, 22, COLOR_STROKE));
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        card.setElevation(dp(8));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = new TextView(this);
        badge.setText("\u26A0");
        badge.setTextSize(17);
        badge.setTextColor(Color.rgb(153, 27, 27));
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundedBg(Color.rgb(254, 226, 226), 999, 0));
        badge.setContentDescription("Warning");
        header.addView(badge, new LinearLayout.LayoutParams(dp(40), dp(40)));

        TextView title = new TextView(this);
        title.setText("Compass Map stopped");
        title.setTextSize(19);
        title.setTypeface(Typeface.create("sans-serif-medium",
                Typeface.NORMAL));
        title.setTextColor(COLOR_INK);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.leftMargin = dp(12);
        header.addView(title, titleParams);
        card.addView(header);

        TextView subtitle = new TextView(this);
        subtitle.setText("Please screenshot this screen, or tap Copy and "
                + "send the text, so the exact error can be fixed.");
        subtitle.setTextSize(13.5f);
        subtitle.setTextColor(COLOR_MUTED);
        LinearLayout.LayoutParams subtitleParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        subtitleParams.topMargin = dp(10);
        card.addView(subtitle, subtitleParams);

        TextView traceView = new TextView(this);
        traceView.setText(trace);
        traceView.setTextSize(11);
        traceView.setTypeface(Typeface.MONOSPACE);
        traceView.setTextColor(Color.rgb(51, 65, 85));
        traceView.setTextIsSelectable(true);
        traceView.setContentDescription("Crash error details");
        traceView.setPadding(dp(12), dp(12), dp(12), dp(12));
        traceView.setBackground(
                roundedBg(Color.rgb(248, 250, 252), 14, COLOR_STROKE));

        ScrollView scroll = new ScrollView(this);
        // An id lets Android save/restore the scroll position
        // across rotation.
        scroll.setId(View.generateViewId());
        scroll.addView(traceView);
        LinearLayout.LayoutParams scrollParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.topMargin = dp(14);
        card.addView(scroll, scrollParams);

        Button relaunch = makeButton("Relaunch Compass Map", true);
        relaunch.setContentDescription(
                "Relaunch Compass Map and dismiss this crash report");
        relaunch.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                relaunchApp();
            }
        });
        LinearLayout.LayoutParams relaunchParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        relaunchParams.topMargin = dp(16);
        card.addView(relaunch, relaunchParams);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        rowParams.topMargin = dp(10);
        row.setLayoutParams(rowParams);

        Button copy = makeButton("Copy error", false);
        copy.setContentDescription("Copy the crash error text");
        copy.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                ClipboardManager clipboard = (ClipboardManager)
                        getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(
                            ClipData.newPlainText("Compass Map crash", trace));
                    Toast.makeText(CrashActivity.this, "Error copied",
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        copyParams.rightMargin = dp(5);
        row.addView(copy, copyParams);

        Button close = makeButton("Close", false);
        close.setContentDescription(
                "Close this crash report without relaunching");
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                CompassApp.clearSavedCrash(CrashActivity.this);
                finish();
            }
        });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        closeParams.leftMargin = dp(5);
        row.addView(close, closeParams);
        card.addView(row);

        root.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        root.requestApplyInsets();
        applyDarkBarAppearance();
    }

    // Dark root background needs LIGHT (white) system-bar icons;
    // the light theme would otherwise draw dark icons on dark
    // (v1.21). Guarded: cosmetic only, never block the report.
    private void applyDarkBarAppearance() {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                int flags = getWindow().getDecorView()
                        .getSystemUiVisibility();
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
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
                controller.setSystemBarsAppearance(0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController
                                        .APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        } catch (Throwable ignored) {
            // Cosmetic only.
        }
    }

    // Trace lookup order: rotation state first (it is exactly what
    // was on screen), then the launching intent, then the saved
    // unconsumed crash in prefs (e.g. relaunched from Recents after
    // the process was killed, when the intent extra may be gone).
    private String resolveTrace(Bundle savedInstanceState) {
        String found = null;
        if (savedInstanceState != null) {
            found = savedInstanceState.getString(CompassApp.EXTRA_TRACE);
        }
        if (found == null || found.length() == 0) {
            Intent intent = getIntent();
            if (intent != null) {
                found = intent.getStringExtra(CompassApp.EXTRA_TRACE);
            }
        }
        if (found == null || found.length() == 0) {
            found = CompassApp.getUnconsumedCrashTrace(this);
        }
        if (found == null || found.length() == 0) {
            found = "No crash details were saved.";
        }
        return found;
    }

    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(CompassApp.EXTRA_TRACE, trace);
    }

    public void onBackPressed() {
        // Back is an exit like Close: consume the saved crash so it
        // is not shown again as a dialog on the next launch.
        CompassApp.clearSavedCrash(this);
        super.onBackPressed();
    }

    protected void onDestroy() {
        // Backstop for any other finishing path. Rotation is not
        // finishing, so the trace survives it unconsumed.
        if (isFinishing()) {
            CompassApp.clearSavedCrash(this);
        }
        super.onDestroy();
    }

    private void relaunchApp() {
        // Clear BEFORE starting MainActivity: it checks for a saved
        // crash in onCreate, and must not find this one again.
        CompassApp.clearSavedCrash(this);
        try {
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
        } catch (Throwable ignored) {
            // If relaunch fails, still close the crash screen; the
            // user can open the app from the launcher.
        }
        finish();
    }

    // Edge-to-edge safe: pad the root by the system bars (and display
    // cutout) on top of the normal margins, so the card never sits
    // under the status or navigation bar.
    private void applyWindowInsets(final View root) {
        final int baseLeft = dp(16);
        final int baseTop = dp(24);
        final int baseRight = dp(16);
        final int baseBottom = dp(16);
        root.setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
                    public WindowInsets onApplyWindowInsets(View view,
                                                            WindowInsets insets) {
                        int left = baseLeft;
                        int top = baseTop;
                        int right = baseRight;
                        int bottom = baseBottom;
                        if (Build.VERSION.SDK_INT >= 30) {
                            Insets bars = insets.getInsets(
                                    WindowInsets.Type.systemBars()
                                            | WindowInsets.Type
                                                    .displayCutout());
                            left += bars.left;
                            top += bars.top;
                            right += bars.right;
                            bottom += bars.bottom;
                        } else {
                            left += insets.getSystemWindowInsetLeft();
                            top += insets.getSystemWindowInsetTop();
                            right += insets.getSystemWindowInsetRight();
                            bottom += insets.getSystemWindowInsetBottom();
                        }
                        if (view.getPaddingLeft() != left
                                || view.getPaddingTop() != top
                                || view.getPaddingRight() != right
                                || view.getPaddingBottom() != bottom) {
                            view.setPadding(left, top, right, bottom);
                        }
                        return insets;
                    }
                });
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable roundedBg(int color, float radiusDp,
                                       int strokeColor) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(color);
        bg.setCornerRadius(dp((int) radiusDp));
        if (strokeColor != 0) bg.setStroke(dp(1), strokeColor);
        return bg;
    }

    private StateListDrawable buttonBg(int normal, int pressed) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed},
                roundedBg(pressed, 14, 0));
        states.addState(new int[]{}, roundedBg(normal, 14, 0));
        return states;
    }

    private Button makeButton(String text, boolean primary) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(14.5f);
        button.setAllCaps(false);
        button.setTypeface(Typeface.create("sans-serif-medium",
                Typeface.NORMAL));
        button.setTextColor(primary ? Color.WHITE : COLOR_INK);
        button.setPadding(dp(6), 0, dp(6), 0);
        // 48dp minimum touch target (rows are 52dp tall).
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setBackground(primary
                ? buttonBg(COLOR_ACCENT, COLOR_ACCENT_DARK)
                : buttonBg(COLOR_SECONDARY, COLOR_SECONDARY_PRESSED));
        button.setGravity(Gravity.CENTER);
        return button;
    }
}
