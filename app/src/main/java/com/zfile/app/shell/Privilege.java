package com.zfile.app.shell;

import com.zfile.app.App;
import com.zfile.app.Prefs;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Single entry point for privileged access. Probe and command execution always
 * happen off the main thread; nothing here can block the UI.
 */
public final class Privilege {

    public static final int MODE_NONE = 0;
    public static final int MODE_ROOT = 1;
    public static final int MODE_SHIZUKU = 2;

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "zfile-priv");
        t.setDaemon(true);
        return t;
    });

    private static volatile Shell active;
    private static volatile long lastFailAt;

    private Privilege() {
    }

    public static int mode() {
        return Prefs.getInt(Prefs.KEY_PRIVILEGE, MODE_NONE);
    }

    public static void setMode(int mode) {
        Prefs.putInt(Prefs.KEY_PRIVILEGE, mode);
        active = null;
        lastFailAt = 0;
        App.diag("privilege mode set to " + mode);
    }

    public static void reset() {
        active = null;
        lastFailAt = 0;
    }

    /** The shell that is currently known to work, or null. */
    public static Shell shell() {
        return active;
    }

    public interface Callback {
        void onResult(boolean ok, String detail);
    }

    /**
     * Probe the configured backend. Must be called on a worker thread; it runs
     * inline so callers that are already on {@link #pool()} never deadlock.
     */
    private static boolean probeNow() {
        int m = mode();
        boolean ok = false;
        String detail;
        if (m == MODE_ROOT) {
            SuShell su = new SuShell();
            ok = su.probe();
            active = ok ? su : null;
            detail = "root " + (ok ? "ok" : "unavailable");
        } else if (m == MODE_SHIZUKU) {
            ShizukuShell sz = new ShizukuShell();
            ok = sz.probe();
            active = ok ? sz : null;
            detail = "shizuku state=" + ShizukuShell.state() + " v=" + ShizukuShell.version();
        } else {
            active = null;
            detail = "no privilege";
        }
        App.diag("privilege probe: " + detail);
        return ok;
    }

    /** Cheap lazy init used by the fs layer before touching a privileged path. */
    public static synchronized void ensureReady() {
        if (active != null) {
            return;
        }
        if (mode() == MODE_NONE) {
            return;
        }
        if (lastFailAt != 0 && System.currentTimeMillis() - lastFailAt < 5000) {
            return;
        }
        if (!probeNow()) {
            lastFailAt = System.currentTimeMillis();
        }
    }

    /** Probe the configured backend on a worker thread. */
    public static void refresh(Callback cb) {
        POOL.execute(() -> {
            boolean ok = probeNow();
            if (!ok) {
                lastFailAt = System.currentTimeMillis();
            }
            final boolean fok = ok;
            if (cb != null) {
                cb.onResult(fok, ok ? String.valueOf(active == null ? "-" : active.id()) : "-");
            }
        });
    }

    /**
     * Run a shell command. Returns null when no privileged backend is usable,
     * so callers can fall back to plain java.io.
     */
    /** True when a usable privileged backend is active. */
    public static boolean isAvailable() {
        ensureReady();
        return active != null;
    }

    public static Shell.Result run(String command) {
        ensureReady();
        Shell s = active;
        if (s == null) {
            return null;
        }
        Shell.Result r = s.exec(command);
        String flat = r == null ? "" : r.output.replaceAll("[\\r\\n]+", " | ");
        String brief = r == null ? "null"
                : "code=" + r.code + " out="
                + (flat.length() > 200 ? flat.substring(0, 200) + "\u2026" : flat);
        // indexing runs hundreds of find calls; only failures are worth a log line
        if (r == null || !r.ok() || !command.startsWith("find ")) {
            App.diag("priv[" + s.id() + "] " + (command.length() > 200
                    ? command.substring(0, 200) + "\u2026" : command) + " -> " + brief);
        }
        return r;
    }

    public static ExecutorService pool() {
        return POOL;
    }
}
