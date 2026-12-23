package com.zfile.app.index;

import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import com.zfile.app.App;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Keeps the index fresh for the folders people actually touch.
 *
 * <p>A recursive {@code FileObserver} is not an option: inotify watch descriptors are a
 * per-process kernel resource (a few thousand at best, far fewer on some ROMs) and a
 * phone tree needs hundreds of thousands. Instead this watches the storage roots, their
 * first level, and the package folders under {@code Android/data} that are most likely to
 * receive downloads, capped at {@link #MAX_WATCHES} watchers total.
 *
 * <p>Events are collected for a short window and applied in one batch on a background
 * thread, so a bulk operation (extracting an archive, syncing a folder) cannot turn into
 * thousands of individual SQLite writes. Anything beyond {@link #MAX_BURST} paths in one
 * window is dropped and the user can rebuild from settings.
 */
public final class IndexWatcher {

    private static final String TAG = "ZFile";
    private static final int MAX_WATCHES = 120;
    private static final int MAX_BURST = 400;
    private static final long DEBOUNCE_MS = 900L;

    private static final List<FileObserver> WATCHERS = new ArrayList<>();
    private static final Set<String> PENDING = new LinkedHashSet<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile boolean started;
    private static volatile boolean overflowed;

    private IndexWatcher() {
    }

    private static final Runnable FLUSH = () -> {
        final List<String> batch;
        synchronized (PENDING) {
            if (PENDING.isEmpty()) {
                return;
            }
            batch = new ArrayList<>(PENDING);
            PENDING.clear();
        }
        if (overflowed) {
            overflowed = false;
            App.diag("index watcher: burst dropped, rebuild advised");
            return;
        }
        com.zfile.app.shell.Privilege.pool().execute(() -> {
            for (String p : batch) {
                try {
                    Indexer.updatePath(p);
                } catch (Throwable t) {
                    Log.w(TAG, "watcher update failed: " + t);
                }
            }
        });
    };

    public static synchronized void start() {
        if (started) {
            return;
        }
        started = true;
        try {
            List<String> targets = targets();
            for (String dir : targets) {
                if (WATCHERS.size() >= MAX_WATCHES) {
                    break;
                }
                FileObserver o = new FileObserver(new File(dir), FileObserver.CREATE
                        | FileObserver.DELETE | FileObserver.MOVED_TO | FileObserver.MOVED_FROM
                        | FileObserver.CLOSE_WRITE) {
                    @Override
                    public void onEvent(int event, @Nullable String path) {
                        if (path == null) {
                            return;
                        }
                        enqueue(dir + "/" + path);
                    }
                };
                o.startWatching();
                WATCHERS.add(o);
            }
            App.diag("index watcher: " + WATCHERS.size() + " directories");
        } catch (Throwable t) {
            App.diag("index watcher failed: " + t);
        }
    }

    private static void enqueue(String path) {
        if (!com.zfile.app.Prefs.getBool(com.zfile.app.Prefs.KEY_INDEX_ENABLED, true)
                || Indexer.isRunning()) {
            return;           // switched off, or the running build is a better source of truth
        }
        synchronized (PENDING) {
            if (PENDING.size() >= MAX_BURST) {
                overflowed = true;
                PENDING.clear();
                return;
            }
            PENDING.add(path);
        }
        MAIN.removeCallbacks(FLUSH);
        MAIN.postDelayed(FLUSH, DEBOUNCE_MS);
    }

    /** Directories worth watching, most useful first. */
    private static List<String> targets() {
        Set<String> out = new LinkedHashSet<>();
        List<File> roots = Indexer.roots();
        for (File r : roots) {
            out.add(r.getAbsolutePath());
        }
        String[] hot = {"Download", "Documents", "DCIM", "Movies", "Music", "Pictures",
                "Recordings", "tencent", "Telegram", "Pictures/Screenshots"};
        for (File r : roots) {
            for (String h : hot) {
                File d = new File(r, h);
                if (d.isDirectory()) {
                    out.add(d.getAbsolutePath());
                }
            }
        }
        // package folders that commonly receive downloads
        for (File r : roots) {
            File data = new File(r, "Android/data");
            File[] pkgs = data.listFiles();
            if (pkgs == null) {
                continue;
            }
            for (File p : pkgs) {
                String n = p.getName();
                if (n.contains("telegram") || n.contains("xunlei") || n.contains("download")
                        || n.contains("chrome") || n.contains("browser") || n.contains("quark")
                        || n.contains("alicloud") || n.contains("baidu") || n.contains("tencent")
                        || n.contains("thunder") || n.contains("edge")) {
                    out.add(p.getAbsolutePath());
                }
            }
        }
        return new ArrayList<>(out);
    }

    public static synchronized void stop() {
        for (FileObserver o : WATCHERS) {
            try {
                o.stopWatching();
            } catch (Throwable ignored) {
            }
        }
        WATCHERS.clear();
        MAIN.removeCallbacks(FLUSH);
        synchronized (PENDING) {
            PENDING.clear();
        }
        overflowed = false;
        started = false;
    }
}
