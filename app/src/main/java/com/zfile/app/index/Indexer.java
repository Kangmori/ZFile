package com.zfile.app.index;

import android.database.sqlite.SQLiteDatabase;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.zfile.app.App;
import com.zfile.app.Prefs;
import com.zfile.app.shell.Privilege;
import com.zfile.app.shell.Shell;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Builds {@link FileIndex}.
 *
 * <p>Work is split into directory chunks so no single {@code find} result has to be held
 * in memory at once: on a large phone the whole tree easily exceeds tens of megabytes of
 * text. Each chunk is parsed, inserted and thrown away.
 *
 * <p>Everything runs on one background thread at low priority, commits every 2000 rows,
 * and stops the moment the caller cancels — the app must never be the reason the device
 * feels slow.
 */
public final class Indexer {

    public interface Progress {
        void onProgress(int dirs, int files);

        void onDone(int dirs, int files, boolean cancelled);
    }

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final int ROWS_PER_COMMIT = 2000;
    private static final int MAX_ROWS = 1_500_000;

    private static volatile FileIndex LAST;

    private Indexer() {
    }

    /** True when a build is running right now. */
    public static boolean isRunning() {
        return RUNNING.get();
    }

    public static long indexedAt() {
        return Prefs.getInt(Prefs.KEY_INDEX_AT, 0) * 1000L;
    }

    static FileIndex index() {
        FileIndex i = LAST;
        return i != null ? i : FileIndex.get();
    }

    /**
     * Kick off a first build when there is nothing indexed yet. Quiet: no UI, and it
     * gives up silently if something else already started.
     */
    public static void maybeAutoBuild() {
        try {
            boolean complete = indexedAt() > 0 && FileIndex.get().count() > 0;
            if (RUNNING.get() || complete) {
                return;
            }
            if (!Prefs.getBool(Prefs.KEY_INDEX_AUTO, true)) {
                return;
            }
            build(null, null);
        } catch (Throwable t) {
            App.diag("index auto build skipped: " + t);
        }
    }

    // ------------------------------------------------------------------ build

    public static void build(final AtomicBoolean cancel, final Progress cb) {
        if (!RUNNING.compareAndSet(false, true)) {
            return;
        }
        new Thread(() -> {
            // stay out of the way: background priority keeps the UI and the rest of
            // the device responsive while the tree is walked
            android.os.Process.setThreadPriority(
                    android.os.Process.THREAD_PRIORITY_BACKGROUND);
            final int[] tally = new int[]{0, 0};
            boolean cancelled = false;
            long started = System.currentTimeMillis();
            try {
                LAST = FileIndex.get();
                Prefs.putInt(Prefs.KEY_INDEX_AT, 0);   // in-flight: not complete
                LAST.clear();
                boolean all = Prefs.getBool(Prefs.KEY_INDEX_ALL, true);
                App.diag("index: start, mode=" + (all ? "all" : "common")
                        + " privileged=" + Privilege.isAvailable());
                cancelled = run(cancel, tally, cb, all);
            } catch (Throwable t) {
                App.diag("index build failed: " + t);
            } finally {
                RUNNING.set(false);
                if (!cancelled && tally[0] + tally[1] > 0) {
                    Prefs.putInt(Prefs.KEY_INDEX_AT, (int) (System.currentTimeMillis() / 1000L));
                }
                long secs = (System.currentTimeMillis() - started) / 1000L;
                App.diag("index: done dirs=" + tally[0] + " files=" + tally[1]
                        + " cancelled=" + cancelled + " secs=" + secs
                        + " rows=" + index().count()
                        + " db=" + index().sizeBytes() / 1024 + "KB");
                final int d = tally[0];
                final int f = tally[1];
                final boolean c = cancelled;
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (cb != null) {
                        cb.onDone(d, f, c);
                    }
                });
            }
        }, "zfile-index").start();
    }

    private static boolean run(AtomicBoolean cancel, int[] tally, Progress cb, boolean all) {
        if (Privilege.isAvailable() && findByShell(cancel, tally, cb, all)) {
            return cancel != null && cancel.get();
        }
        return walkByJava(cancel, tally, cb, all);
    }

    // ------------------------------------------------------------------ shell

    /**
     * Chunk roots: first level of every storage root, and for {@code Android} one chunk per
     * package under {@code data} and {@code obb}, so each {@code find} stays small.
     */
    static List<String> chunks() {
        List<String> out = new ArrayList<>();
        for (File root : roots()) {
            File[] kids = root.listFiles();
            if (kids == null) {
                List<String> viaShell = listByShell(root.getAbsolutePath());
                for (String k : viaShell) {
                    addChunk(out, new File(k));
                }
                continue;
            }
            for (File k : kids) {
                addChunk(out, k);
            }
        }
        return out;
    }

    private static void addChunk(List<String> out, File f) {
        if (!f.isDirectory() && !f.exists()) {
            return;
        }
        if ("Android".equals(f.getName())) {
            for (String sub : new String[]{"data", "obb", "media"}) {
                File s = new File(f, sub);
                List<String> pkgs = listByShell(s.getAbsolutePath());
                if (pkgs.isEmpty()) {
                    out.add(s.getAbsolutePath());
                    continue;
                }
                for (String pkg : pkgs) {
                    out.add(pkg);
                }
            }
            return;                       // package chunks already cover it
        }
        out.add(f.getAbsolutePath());
    }

    private static List<String> listByShell(String dir) {
        List<String> out = new ArrayList<>();
        Shell.Result r = Privilege.run("ls -1 " + Shell.quote(dir) + " 2>/dev/null");
        if (r == null || !r.ok() || r.output == null) {
            return out;
        }
        for (String line : r.output.split("\n")) {
            String n = line.trim();
            if (n.isEmpty()) {
                continue;
            }
            out.add(dir + "/" + n);
        }
        return out;
    }

    private static boolean findByShell(AtomicBoolean cancel, int[] tally, Progress cb, boolean all) {
        SQLiteDatabase db = index().getWritableDatabase();
        int sinceFlush = 0;
        long lastReport = 0;
        db.beginTransaction();
        try {
            for (String chunk : chunks()) {
                if (cancel != null && cancel.get()) {
                    return true;
                }
                if (tally[0] + tally[1] > MAX_ROWS) {
                    App.diag("index: row cap reached");
                    break;
                }
                String q = Shell.quote(chunk);
                Shell.Result r = Privilege.run(
                        "find " + q + " -type d -printf 'D|0|0|%p\\n' 2>/dev/null;"
                                + "find " + q + " -type f -printf 'F|%s|%T@|%p\\n' 2>/dev/null;");
                if (r == null || r.output == null) {
                    continue;
                }
                String[] lines = r.output.split("\n");
                r = null;                       // release the raw text as soon as possible
                for (String line : lines) {
                    if (cancel != null && cancel.get()) {
                        return true;
                    }
                    if (ingest(db, line, tally, all)) {
                        sinceFlush++;
                    }
                    if (sinceFlush >= ROWS_PER_COMMIT) {
                        db.setTransactionSuccessful();
                        db.endTransaction();
                        db.beginTransaction();
                        sinceFlush = 0;
                        long now = SystemClock.uptimeMillis();
                        if (now - lastReport > 250) {
                            lastReport = now;
                            report(cb, tally);
                        }
                        if (tally[0] + tally[1] > MAX_ROWS) {
                            break;
                        }
                    }
                }
                lines = null;
                long now = SystemClock.uptimeMillis();
                if (now - lastReport > 400) {
                    lastReport = now;
                    report(cb, tally);
                }
            }
            db.setTransactionSuccessful();
            return false;
        } catch (Throwable t) {
            App.diag("index shell failed: " + t);
            return true;
        } finally {
            try {
                if (db.inTransaction()) {
                    db.endTransaction();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static void report(Progress cb, int[] tally) {
        if (cb == null) {
            return;
        }
        final int d = tally[0];
        final int f = tally[1];
        new Handler(Looper.getMainLooper()).post(() -> cb.onProgress(d, f));
    }

    /** @return true when a row was written */
    private static boolean ingest(SQLiteDatabase db, String line, int[] tally, boolean all) {
        int b1 = line.indexOf('|');
        if (b1 < 0) {
            return false;
        }
        int b2 = line.indexOf('|', b1 + 1);
        int b3 = line.indexOf('|', b2 + 1);
        if (b2 < 0 || b3 < 0) {
            return false;
        }
        String type = line.substring(0, b1);
        boolean dir = "D".equals(type);
        if (!dir && !"F".equals(type)) {
            return false;
        }
        String path = line.substring(b3 + 1);
        if (path.length() < 2) {
            return false;
        }
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.isEmpty() || name.startsWith(".") || path.contains("/.thumbnails/")) {
            return false;
        }
        if (!dir && !all && !CommonExt.interesting(name)) {
            return false;
        }
        long size = 0;
        long mtime = 0;
        try {
            size = Long.parseLong(line.substring(b1 + 1, b2));
            mtime = (long) (Double.parseDouble(line.substring(b2 + 1, b3)) * 1000d);
        } catch (Throwable ignored) {
        }
        index().put(db, path, name, dir, size, mtime);
        if (dir) {
            tally[0]++;
        } else {
            tally[1]++;
        }
        return true;
    }

    // ------------------------------------------------------------------- java

    private static boolean walkByJava(AtomicBoolean cancel, int[] tally, Progress cb, boolean all) {
        SQLiteDatabase db = index().getWritableDatabase();
        int sinceFlush = 0;
        ArrayDeque<File> queue = new ArrayDeque<>(roots());
        db.beginTransaction();
        try {
            while (!queue.isEmpty()) {
                if (cancel != null && cancel.get()) {
                    return true;
                }
                File dir = queue.poll();
                File[] kids = dir.listFiles();
                if (kids == null) {
                    continue;
                }
                for (File k : kids) {
                    String name = k.getName();
                    if (name.startsWith(".")) {
                        continue;
                    }
                    boolean isDir = k.isDirectory();
                    if (!isDir && !all && !CommonExt.interesting(name)) {
                        continue;
                    }
                    index().put(db, k);
                    if (isDir) {
                        tally[0]++;
                        queue.add(k);
                    } else {
                        tally[1]++;
                    }
                    if (++sinceFlush >= ROWS_PER_COMMIT) {
                        db.setTransactionSuccessful();
                        db.endTransaction();
                        db.beginTransaction();
                        sinceFlush = 0;
                        report(cb, tally);
                    }
                }
            }
            db.setTransactionSuccessful();
            return false;
        } catch (Throwable t) {
            App.diag("index java walk failed: " + t);
            return true;
        } finally {
            try {
                if (db.inTransaction()) {
                    db.endTransaction();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ misc

    public static List<File> roots() {
        List<File> out = new ArrayList<>();
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null) {
            out.add(ext);
        }
        try {
            for (File f : App.ctx().getExternalFilesDirs(null)) {
                if (f == null) {
                    continue;
                }
                File p = f;
                while (p != null && !"Android".equals(p.getName())) {
                    p = p.getParentFile();
                }
                if (p != null) {
                    p = p.getParentFile();
                }
                if (p != null && p.isDirectory() && !out.contains(p)) {
                    out.add(p);
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** Drop every row and the database file itself. */
    public static void deleteIndex() {
        try {
            FileIndex.get().close();
        } catch (Throwable ignored) {
        }
        LAST = null;
        try {
            App.ctx().deleteDatabase("fileindex.db");
        } catch (Throwable t) {
            App.diag("delete index: " + t);
        }
        Prefs.putInt(Prefs.KEY_INDEX_AT, 0);
    }

    // ------------------------------------------------------------- incremental

    /** Keep a single path in sync after an in-app file operation. */
    public static void updatePath(String path) {
        if (path == null) {
            return;
        }
        File f = new File(path);
        try {
            SQLiteDatabase db = index().getWritableDatabase();
            if (!f.exists()) {
                index().remove(path);
                return;
            }
            index().put(db, path, f.getName(), f.isDirectory(), f.length(), f.lastModified());
        } catch (Throwable t) {
            App.diag("index update failed: " + t);
        }
    }

    /** Remove a tree (and its rows) after a delete. */
    public static void forgetTree(String path) {
        if (path == null) {
            return;
        }
        try {
            index().removeTree(path);
        } catch (Throwable t) {
            App.diag("index forget failed: " + t);
        }
    }
}
