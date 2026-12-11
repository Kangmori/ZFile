package com.zfile.app.shell;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import com.zfile.app.App;
import com.zfile.app.Prefs;

/**
 * Decides whether *some* Shizuku service exists on this device, regardless of
 * the package name it is shipped under. The official Shizuku app, Sui and
 * every fork are accepted; the binder is what actually matters.
 */
public final class ShizukuBinderState {

    public static final String OVERRIDE_KEY = "shizuku_pkg";

    private static final String[] CANDIDATES = {
            "moe.shizuku.privileged.api",
            "moe.shizuku.sui",
            "moe.shizuku.api",
            "moe.shizuku.manager",
            "rikka.shizuku",
            "com.shizuku.api",
    };

    private static Boolean cached;

    private ShizukuBinderState() {
    }

    public static void invalidate() {
        cached = null;
    }

    public static String hitPackage() {
        Context c = App.ctx();
        if (c == null) {
            return null;
        }
        PackageManager pm = c.getPackageManager();
        String override = Prefs.getString(OVERRIDE_KEY, "");
        if (!override.isEmpty() && installed(pm, override)) {
            return override;
        }
        for (String pkg : CANDIDATES) {
            if (installed(pm, pkg)) {
                return pkg;
            }
        }
        return null;
    }

    public static boolean installed() {
        if (cached == null) {
            cached = hitPackage() != null;
            App.diag("shizuku manager package=" + hitPackage());
        }
        return cached;
    }

    private static boolean installed(PackageManager pm, String pkg) {
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, 0);
            return pi != null;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
