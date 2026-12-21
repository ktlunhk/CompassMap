package com.compassmap;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Process;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;

// Installed before any activity starts. If the app ever crashes, the
// stack trace is saved and shown on a readable screen (CrashActivity)
// instead of the app silently opening and closing, so the user can
// screenshot the exact error. Plain Java, no AndroidX, no lambdas.
public class CompassApp extends Application {

    public static final String CRASH_PREFS = "compassmap_crash";
    public static final String CRASH_KEY = "last_crash";
    public static final String EXTRA_TRACE = "crash_trace";

    private static boolean handlingCrash = false;

    public void onCreate() {
        super.onCreate();
        final Context appContext = getApplicationContext();
        Thread.setDefaultUncaughtExceptionHandler(
                new Thread.UncaughtExceptionHandler() {
                    public void uncaughtException(Thread thread,
                                                  Throwable error) {
                        if (handlingCrash) {
                            Process.killProcess(Process.myPid());
                            return;
                        }
                        handlingCrash = true;
                        String trace = traceToString(thread, error);
                        try {
                            SharedPreferences prefs =
                                    appContext.getSharedPreferences(
                                            CRASH_PREFS, Context.MODE_PRIVATE);
                            // commit(), not apply(): the process is about
                            // to die and the trace must survive.
                            prefs.edit().putString(CRASH_KEY, trace).commit();
                        } catch (Throwable ignored) {
                            // Saving must never mask the original crash.
                        }
                        try {
                            File out = new File(appContext.getFilesDir(),
                                    "last_crash.txt");
                            FileOutputStream stream =
                                    new FileOutputStream(out);
                            stream.write(trace.getBytes("UTF-8"));
                            stream.close();
                        } catch (Throwable ignored) {
                            // Same as above.
                        }
                        // Do not loop if the crash screen itself crashed.
                        if (trace.indexOf("CrashActivity") < 0) {
                            try {
                                Intent intent = new Intent(appContext,
                                        CrashActivity.class);
                                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                        | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                                intent.putExtra(EXTRA_TRACE, trace);
                                appContext.startActivity(intent);
                            } catch (Throwable ignored) {
                                // Background-start restrictions can block
                                // this; MainActivity shows the saved trace
                                // on the next launch instead.
                            }
                        }
                        Process.killProcess(Process.myPid());
                    }
                });
    }

    private static String traceToString(Thread thread, Throwable error) {
        StringWriter writer = new StringWriter();
        PrintWriter printer = new PrintWriter(writer);
        printer.println("Compass Map crash report");
        printer.println("Thread: " + thread.getName());
        printer.println("Android SDK: " + android.os.Build.VERSION.SDK_INT
                + " (" + android.os.Build.VERSION.RELEASE + ")");
        printer.println("Device: " + android.os.Build.MANUFACTURER + " "
                + android.os.Build.MODEL);
        printer.println();
        error.printStackTrace(printer);
        printer.flush();
        String trace = writer.toString();
        if (trace.length() > 12000) {
            trace = trace.substring(0, 12000) + "\n... (truncated)";
        }
        return trace;
    }
}
