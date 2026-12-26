package com.zfile.app;

import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.util.Log;
import android.util.TypedValue;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class App extends Application {

    private static final String TAG = "ZFile";
    private static App sInstance;

    public static App get() {
        return sInstance;
    }

    public static Context ctx() {
        return sInstance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;

        installCrashLog();
        Prefs.init(this);
        com.zfile.app.index.FileIndex.setCached(
                Prefs.getInt(Prefs.KEY_INDEX_ROWS, 0),
                Prefs.getInt(Prefs.KEY_INDEX_KB, 0) * 1024L);

        applyDynamicColor();
        if (isMainProcess() && Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true)) {
            try {
                com.zfile.app.index.IndexWatcher.start();
            } catch (Throwable t) {
                Log.w(TAG, "watcher: " + t);
            }
        }
        applyTheme();
        applyLanguage();
        diag("app started, sdk=" + Build.VERSION.SDK_INT
                + " allFiles=" + hasAllFilesAccess(this)
                + " abi=" + Build.SUPPORTED_ABIS[0]);
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        sInstance = this;
    }


    /**
     * Keep status/navigation bar icons legible: dark icons on a light surface,
     * light icons on a dark one. Needed because every activity draws edge-to-edge.
     */
    public static void applySystemBarAppearance(android.app.Activity activity) {
        try {
            TypedValue tv = new TypedValue();
            boolean light;
            if (activity.getTheme().resolveAttribute(
                    com.google.android.material.R.attr.isLightTheme, tv, true)) {
                light = tv.data != 0;
            } else {
                light = (activity.getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                        != android.content.res.Configuration.UI_MODE_NIGHT_YES;
            }
            WindowInsetsControllerCompat c =
                    WindowCompat.getInsetsController(activity.getWindow(),
                            activity.getWindow().getDecorView());
            if (c != null) {
                c.setAppearanceLightStatusBars(light);
                c.setAppearanceLightNavigationBars(light);
            }
        } catch (Throwable ignored) {
        }
    }


    /**
     * Bottom inset that keeps content above the navigation bar and, when the keyboard is
     * open, above the keyboard too. Edge-to-edge activities do not get this for free.
     */
    public static int bottomInset(androidx.core.view.WindowInsetsCompat insets) {
        androidx.core.graphics.Insets bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars()
                        | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
        androidx.core.graphics.Insets ime = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.ime());
        return Math.max(bars.bottom, ime.bottom);
    }

    public static boolean hasAllFilesAccess(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return true;
    }


    /** Material You accent colouring, opt-out in settings. */
    void applyDynamicColor() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                com.google.android.material.color.DynamicColorsOptions opts =
                        new com.google.android.material.color.DynamicColorsOptions.Builder()
                                .setPrecondition((activity, theme) ->
                                        Prefs.getBool(Prefs.KEY_DYNAMIC_COLOR, true))
                                .build();
                com.google.android.material.color.DynamicColors
                        .applyToActivitiesIfAvailable(this, opts);
            }
        } catch (Throwable t) {
            Log.w(TAG, "dynamic colour unavailable: " + t);
        }
    }
    void applyTheme() {
        int mode = Prefs.getInt(Prefs.KEY_THEME, 0);
        switch (mode) {
            case 1:
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
                break;
            case 2:
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
                break;
            default:
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                break;
        }
    }

    void applyLanguage() {
        String tag = Prefs.getString(Prefs.KEY_LANG, "");
        if (tag.isEmpty()) {
            return;
        }
        LocaleListCompat want = LocaleListCompat.forLanguageTags(tag);
        if (!want.equals(AppCompatDelegate.getApplicationLocales())) {
            AppCompatDelegate.setApplicationLocales(want);
        }
    }

    public static boolean isMainProcess() {
        if (sInstance == null) {
            return true;
        }
        String pkg = sInstance.getPackageName();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return pkg.equals(Application.getProcessName());
        }
        try (java.io.FileInputStream in = new java.io.FileInputStream("/proc/self/cmdline")) {
            byte[] buf = new byte[256];
            int n = in.read(buf);
            if (n > 0) {
                int len = 0;
                while (len < n && buf[len] != 0) {
                    len++;
                }
                String name = new String(buf, 0, len, java.nio.charset.StandardCharsets.UTF_8).trim();
                return pkg.equals(name);
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    // ------------------------------------------------------------------ diag

    private void installCrashLog() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            String msg = "UNCAUGHT thread=" + t.getName() + "\n" + sw;
            Log.e(TAG, msg);
            try {
                write(msg);
            } catch (Throwable ignored) {
            }
            if (prev != null) {
                prev.uncaughtException(t, e);
            }
        });
    }

    private static final java.util.concurrent.ExecutorService DIAG =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread th = new Thread(r, "zfile-diag");
                th.setDaemon(true);
                th.setPriority(Thread.MIN_PRIORITY);
                return th;
            });
    private static final java.util.concurrent.atomic.AtomicInteger DIAG_PENDING =
            new java.util.concurrent.atomic.AtomicInteger();

    /**
     * Writes one diagnostic line. Never blocks the caller: the file I/O happens on a
     * single low-priority thread, and bursts are dropped rather than queued, because the
     * log must never be the reason the UI stutters.
     */
    public static void diag(String message) {
        Log.i(TAG, message);
        if (DIAG_PENDING.get() > 256) {
            return;
        }
        final String line = message;
        DIAG_PENDING.incrementAndGet();
        try {
            DIAG.execute(() -> {
                try {
                    write(line);
                } catch (Throwable ignored) {
                } finally {
                    DIAG_PENDING.decrementAndGet();
                }
            });
        } catch (Throwable ignored) {
            DIAG_PENDING.decrementAndGet();
        }
    }

    private static void write(String message) throws java.io.IOException {
        File dir = sInstance == null ? null : sInstance.getExternalFilesDir(null);
        if (dir == null) {
            return;
        }
        if (!dir.exists()) {
            dir.mkdirs();
        }
        String stamp = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
                .format(new Date());
        File logFile = new File(dir, "zfile-diag.log");
        if (logFile.length() > 512 * 1024) {
            //noinspection ResultOfMethodCallIgnored
            logFile.delete();
        }
        try (FileOutputStream fos = new FileOutputStream(logFile, true)) {
            fos.write((stamp + " " + message + "\n").getBytes("UTF-8"));
        }
    }}
