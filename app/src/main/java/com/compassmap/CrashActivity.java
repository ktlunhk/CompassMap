package com.compassmap;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

// Shows the stack trace saved by CompassApp after a crash, in the same
// floating-card style as the rest of the app, so the user can screenshot
// or copy the exact error instead of the app just closing.
public class CrashActivity extends Activity {

    private String trace = "";

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        trace = getIntent().getStringExtra(CompassApp.EXTRA_TRACE);
        if (trace == null || trace.length() == 0) {
            SharedPreferences prefs = getSharedPreferences(
                    CompassApp.CRASH_PREFS, Context.MODE_PRIVATE);
            trace = prefs.getString(CompassApp.CRASH_KEY, "");
        }
        if (trace == null || trace.length() == 0) {
            trace = "No crash details were saved.";
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(15, 23, 42));
        root.setPadding(dp(16), dp(24), dp(16), dp(16));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg(Color.WHITE, 22));
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        card.setElevation(dp(8));

        TextView title = new TextView(this);
        title.setText("Compass Map stopped");
        title.setTextSize(19);
        title.setTypeface(Typeface.create("sans-serif-medium",
                Typeface.NORMAL));
        title.setTextColor(Color.rgb(23, 32, 42));
        card.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Please screenshot this screen, or tap Copy and "
                + "send the text, so the exact error can be fixed.");
        subtitle.setTextSize(13.5f);
        subtitle.setTextColor(Color.rgb(100, 116, 139));
        LinearLayout.LayoutParams subtitleParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        subtitleParams.topMargin = dp(6);
        card.addView(subtitle, subtitleParams);

        TextView traceView = new TextView(this);
        traceView.setText(trace);
        traceView.setTextSize(11);
        traceView.setTypeface(Typeface.MONOSPACE);
        traceView.setTextColor(Color.rgb(51, 65, 85));
        traceView.setTextIsSelectable(true);
        traceView.setPadding(dp(12), dp(12), dp(12), dp(12));
        traceView.setBackground(roundedBg(Color.rgb(248, 250, 252), 14));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(traceView);
        LinearLayout.LayoutParams scrollParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.topMargin = dp(14);
        card.addView(scroll, scrollParams);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        rowParams.topMargin = dp(16);
        row.setLayoutParams(rowParams);

        Button copy = makeButton("Copy error", false);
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

        Button close = makeButton("Close", true);
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                SharedPreferences prefs = getSharedPreferences(
                        CompassApp.CRASH_PREFS, Context.MODE_PRIVATE);
                prefs.edit().remove(CompassApp.CRASH_KEY).apply();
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
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable roundedBg(int color, float radiusDp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(color);
        bg.setCornerRadius(dp((int) radiusDp));
        return bg;
    }

    private Button makeButton(String text, boolean primary) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(14.5f);
        button.setAllCaps(false);
        button.setTypeface(Typeface.create("sans-serif-medium",
                Typeface.NORMAL));
        button.setTextColor(primary ? Color.WHITE
                : Color.rgb(23, 32, 42));
        button.setPadding(dp(6), 0, dp(6), 0);
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setBackground(roundedBg(
                primary ? Color.rgb(20, 99, 216)
                        : Color.rgb(238, 242, 247), 14));
        button.setGravity(Gravity.CENTER);
        return button;
    }
}
