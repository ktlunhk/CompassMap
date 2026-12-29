package com.compassmap;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Process;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.concurrent.atomic.AtomicBoolean;

// Installed before any activity starts. If the app ever crashes, the
// stack trace is saved and shown on a readable screen (CrashActivity)
// instead of the app silently opening and closing, so the user can
// screenshot the exact error. After saving, the crash is handed to
// the previous default handler (the system one), so Android still
// records it as a crash (Play vitals / metrics count it) and the
// process dies the normal way. Plain Java, no AndroidX, no lambdas.
//
// Saved-crash contract (used by CrashActivity and MainActivity):
//   prefs file  CRASH_PREFS          ("compassmap_crash")
//   trace       CRASH_KEY            ("last_crash", String)
//   consumed    CRASH_CONSUMED_KEY   ("last_crash_consumed", boolean)
// A fresh crash stores the trace with consumed=false. Whoever shows
// the trace to the user (CrashActivity on Close / Back / Relaunch,
// or MainActivity's saved-crash dialog) must call clearSavedCrash(),
// which removes the trace and marks it consumed, so the same crash
// is never shown twice. getUnconsumedCrashTrace() returns the trace
// only while it is still unconsumed. SharedPreferences is the single
// source of truth: v1.16 also wrote last_crash.txt but nothing read
// it, so v1.17 stops writing it and deletes any stale copy.
public class CompassApp extends Application {

    public static final String CRASH_PREFS = "compassmap_crash";
    public static final String CRASH_KEY = "last_crash";
    public static final String CRASH_CONSUMED_KEY = "last_crash_consumed";
    public static final String EXTRA_TRACE = "crash_trace";

    private static final String LEGACY_CRASH_FILE = "last_crash.txt";

    // Guards against recursion: a crash inside the crash handler (or
    // a second thread crashing while the first is being handled)
    // must go straight to the previous handler / process death, not
    // loop through saving and launching again.
    private static final AtomicBoolean handlingCrash =
            new AtomicBoolean(false);

    public void onCreate() {
        super.onCreate();
        final Context appContext = getApplicationContext();
        deleteLegacyCrashFile(appContext);
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(
                new Thread.UncaughtExceptionHandler() {
                    public void uncaughtException(Thread thread,
                                                  Throwable error) {
                        if (!handlingCrash.compareAndSet(false, true)) {
                            chainOrKill(previous, this, thread, error);
                            return;
                        }
                        try {
                            String trace = traceToString(thread, error);
                            saveCrash(appContext, trace);
                            // Do not loop if the crash screen itself
                            // crashed; the saved trace is still shown
                            // by MainActivity on the next launch.
                            if (trace.indexOf("CrashActivity") < 0) {
                                launchCrashScreen(appContext, trace);
                            }
                        } catch (Throwable ignored) {
                            // A failure inside the handler must never
                            // mask the original crash or stop the
                            // chaining below.
                        }
                        chainOrKill(previous, this, thread, error);
                    }
                });
    }

    // Returns the saved trace if a crash is waiting to be shown, or
    // "" if there is none or it was already consumed.
    public static String getUnconsumedCrashTrace(Context context) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(
                    CRASH_PREFS, Context.MODE_PRIVATE);
            if (prefs.getBoolean(CRASH_CONSUMED_KEY, false)) return "";
            String trace = prefs.getString(CRASH_KEY, "");
            return trace == null ? "" : trace;
        } catch (Throwable ignored) {
            return "";
        }
    }

    // Marks the saved crash as shown: removes the trace, sets the
    // consumed flag and deletes the legacy last_crash.txt, so no
    // later launch shows the same crash again. Safe to call when
    // there is no saved crash, and from any exit path.
    public static void clearSavedCrash(Context context) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(
                    CRASH_PREFS, Context.MODE_PRIVATE);
            // commit(), not apply(): callers are often finishing or
            // relaunching, and the flag must survive process death.
            prefs.edit().remove(CRASH_KEY)
                    .putBoolean(CRASH_CONSUMED_KEY, true).commit();
        } catch (Throwable ignored) {
            // Clearing must never crash the exit path.
        }
        deleteLegacyCrashFile(context);
    }

    private static void saveCrash(Context context, String trace) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(
                    CRASH_PREFS, Context.MODE_PRIVATE);
            // commit(), not apply(): the process is about to die and
            // the trace must survive.
            prefs.edit().putString(CRASH_KEY, trace)
                    .putBoolean(CRASH_CONSUMED_KEY, false).commit();
        } catch (Throwable ignored) {
            // Saving must never mask the original crash.
        }
    }

    private static void launchCrashScreen(Context context, String trace) {
        try {
            Intent intent = new Intent(context, CrashActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            intent.putExtra(EXTRA_TRACE, trace);
            context.startActivity(intent);
            // Give the system a moment to take the intent before the
            // previous handler kills this process; without the pause
            // the launch can be lost in the race with process death.
            // If it is lost anyway, MainActivity shows the saved
            // trace on the next launch.
            try {
                Thread.sleep(150);
            } catch (Throwable ignored) {
                // Interrupted: chaining still proceeds.
            }
        } catch (Throwable ignored) {
            // Background-start restrictions can block this;
            // MainActivity shows the saved trace on the next launch.
        }
    }

    // Hands the crash to the handler that was installed before ours
    // (normally the system handler, which reports the crash and
    // kills the process). If there is none, if it is somehow this
    // handler, if it throws, or if it returns without killing the
    // process, kill the process ourselves so a crashed app never
    // lingers half-dead.
    private static void chainOrKill(
            Thread.UncaughtExceptionHandler previous,
            Thread.UncaughtExceptionHandler self,
            Thread thread, Throwable error) {
        if (previous != null && previous != self) {
            try {
                previous.uncaughtException(thread, error);
            } catch (Throwable ignored) {
                // Fall through to killing the process.
            }
        }
        try {
            Process.killProcess(Process.myPid());
        } catch (Throwable ignored) {
            // Nothing sensible left to try.
        }
        System.exit(10);
    }

    private static void deleteLegacyCrashFile(Context context) {
        try {
            File stale = new File(context.getFilesDir(),
                    LEGACY_CRASH_FILE);
            if (stale.exists()) stale.delete();
        } catch (Throwable ignored) {
            // A leftover file is harmless; nothing reads it.
        }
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
