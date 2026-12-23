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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Builds and refreshes {@link FileIndex}.
 *
 * <p>Two operations, deliberately different:
 * <ul>
 *   <li><b>rebuild</b> — empties the table, then walks everything. Fastest to a clean
 *       state, but the index is unusable while it runs.</li>
 *   <li><b>rescan</b> — walks everything and upserts, keeping the previous rows readable
 *       the whole time; rows that were not seen during the walk carry an older generation
 *       and are deleted at the end. Same walk cost, no downtime, and it removes files that
 *       disappeared while the app was closed.</li>
 * </ul>
 *
 * <p>Work is split per directory so no single {@code find} result is held in memory.
 */
public final class Indexer {

    public interface Progress {
        void onProgress(int dirs, int files);

        void onDone(int dirs, int files, boolean cancelled);
    }

    public enum Mode {REBUILD, RESCAN}

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final int ROWS_PER_COMMIT = 2000;
    private static final int MAX_ROWS = 1_500_000;

    private static volatile FileIndex LAST;
    private static volatile int lastDirs;
    private static volatile int lastFiles;

    private Indexer() {
    }

    public static boolean isRunning() {
        return RUNNING.get();
    }

    public static int runningDirs() {
        return lastDirs;
    }

    /** Rows the UI may show; never touches the database. */
    public static long rows() {
        return FileIndex.cachedRows();
    }

    public static int runningFiles() {
        return lastFiles;
    }

    /** Epoch millis of the last completed build, or 0. */
    public static long indexedAt() {
        return Prefs.getInt(Prefs.KEY_INDEX_AT, 0) * 1000L;
    }

    /** Milliseconds since the last finished build, or 0 when there is none. */
    public static long ageMillis() {
        long at = Prefs.getInt(Prefs.KEY_INDEX_AT, 0) * 1000L;
        return at == 0 ? 0 : System.currentTimeMillis() - at;
    }

    public static boolean isComplete() {
        return Prefs.getInt(Prefs.KEY_INDEX_AT, 0) > 0 && index().count() > 0;
    }

    static FileIndex index() {
        FileIndex i = LAST;
        return i != null ? i : FileIndex.get();
    }

    // ------------------------------------------------------------------ build

    public static void rebuild(AtomicBoolean cancel, Progress cb) {
        start(Mode.REBUILD, cancel, cb);
    }

    public static void rescan(AtomicBoolean cancel, Progress cb) {
        start(Mode.RESCAN, cancel, cb);
    }

    /** Builds only when the device has never been indexed; never touches a good index. */
    public static void maybeAutoBuild() {
        try {
            if (RUNNING.get() || Prefs.getInt(Prefs.KEY_INDEX_AT, 0) > 0) {
                return;
            }
            if (FileIndex.get().count() > 0) {
                return;                       // half-finished: leave it, the UI flags it
            }
            if (!Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true)) {
                return;
            }
            start(Mode.REBUILD, null, null);
        } catch (Throwable t) {
            App.diag("index auto build skipped: " + t);
        }
    }

    /**
     * Refreshes a stale index in the background. Runs at most once per launch and only
     * when the build is older than the configured interval.
     */
    public static void maybeAutoRefresh() {
        try {
            if (RUNNING.get() || !Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true)) {
                return;
            }
            int minutes = Prefs.getInt(Prefs.KEY_INDEX_INTERVAL_MIN, 1440);
            if (minutes <= 0) {
                return;
            }
            long at = Prefs.getInt(Prefs.KEY_INDEX_AT, 0) * 1000L;
            if (at <= 0 || FileIndex.get().count() == 0) {
                return;
            }
            if (System.currentTimeMillis() - at < minutes * 60_000L) {
                return;
            }
            App.diag("index: auto refresh, age=" + ((System.currentTimeMillis() - at) / 60000)
                    + "min");
            start(Mode.RESCAN, null, null);
        } catch (Throwable t) {
            App.diag("index auto refresh skipped: " + t);
        }
    }
    private static void start(final Mode mode, final AtomicBoolean cancel, final Progress cb) {
        if (!RUNNING.compareAndSet(false, true)) {
            return;
        }
        new Thread(() -> {
            android.os.Process.setThreadPriority(
                    android.os.Process.THREAD_PRIORITY_BACKGROUND);
            final int[] tally = new int[]{0, 0};
            boolean cancelled = false;
            long startedAt = System.currentTimeMillis();
            long gen = startedAt;
            try {
                LAST = FileIndex.get();
                if (mode == Mode.REBUILD) {
                    Prefs.putInt(Prefs.KEY_INDEX_AT, 0);
                    LAST.clear();
                }
                boolean all = Prefs.getBool(Prefs.KEY_INDEX_ALL, true);
                App.diag("index: " + mode + " start, mode=" + (all ? "all" : "common")
                        + " privileged=" + Privilege.isAvailable());
                cancelled = run(cancel, tally, cb, all, gen);
                if (!cancelled) {
                    int removed = index().sweep(index().getWritableDatabase(), gen);
                    App.diag("index: swept " + removed + " stale rows");
                }
            } catch (Throwable t) {
                App.diag("index build failed: " + t);
                cancelled = true;
            } finally {
                RUNNING.set(false);
                lastDirs = tally[0];
                lastFiles = tally[1];
                if (!cancelled) {
                    Prefs.putInt(Prefs.KEY_INDEX_AT,
                            (int) (System.currentTimeMillis() / 1000L));
                }
                long rows = index().count();
                long bytes = index().sizeBytes();
                FileIndex.setCached(rows, bytes);
                Prefs.putInt(Prefs.KEY_INDEX_ROWS, (int) Math.min(rows, Integer.MAX_VALUE));
                Prefs.putInt(Prefs.KEY_INDEX_KB, (int) (bytes / 1024));
                long secs = (System.currentTimeMillis() - startedAt) / 1000L;
                App.diag("index: done dirs=" + tally[0] + " files=" + tally[1]
                        + " cancelled=" + cancelled + " secs=" + secs
                        + " rows=" + rows
                        + " db=" + bytes / 1024 + "KB");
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

    private static boolean run(AtomicBoolean cancel, int[] tally, Progress cb,
                               boolean all, long gen) {
        if (Privilege.isAvailable() && findByShell(cancel, tally, cb, all, gen)) {
            return cancel != null && cancel.get();
        }
        return walkByJava(cancel, tally, cb, all, gen);
    }

    // ------------------------------------------------------------------ shell

    static List<String> chunks() {
        Set<String> out = new LinkedHashSet<>();
        for (File root : roots()) {
            File[] kids = root.listFiles();
            if (kids == null) {
                for (String k : listByShell(root.getAbsolutePath())) {
                    addChunk(out, new File(k));
                }
                continue;
            }
            for (File k : kids) {
                addChunk(out, k);
            }
        }
        return new ArrayList<>(out);
    }

    private static void addChunk(Set<String> out, File f) {
        if ("Android".equals(f.getName())) {
            for (String sub : new String[]{"data", "obb", "media"}) {
                File s = new File(f, sub);
                List<String> pkgs = listByShell(s.getAbsolutePath());
                if (pkgs.isEmpty()) {
                    out.add(s.getAbsolutePath());
                } else {
                    out.addAll(pkgs);
                }
            }
            return;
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
            if (!n.isEmpty()) {
                out.add(dir + "/" + n);
            }
        }
        return out;
    }

    /**
     * Groups chunks so one shell process covers several directories. Spawning a process
     * per package folder used to mean ~200 spawns, which is both slow and a CPU spike
     * right when the device should stay responsive.
     */
    private static List<List<String>> chunkGroups() {
        List<List<String>> groups = new ArrayList<>();
        List<String> current = new ArrayList<>();
        for (String chunk : chunks()) {
            current.add(chunk);
            if (current.size() >= 12) {
                groups.add(current);
                current = new ArrayList<>();
            }
        }
        if (!current.isEmpty()) {
            groups.add(current);
        }
        return groups;
    }

    private static boolean findByShell(AtomicBoolean cancel, int[] tally, Progress cb,
                                       boolean all, long gen) {
        SQLiteDatabase db = index().getWritableDatabase();
        int sinceFlush = 0;
        long lastReport = 0;
        db.beginTransaction();
        try {
            for (List<String> group : chunkGroups()) {
                if (cancel != null && cancel.get()) {
                    return true;
                }
                if (tally[0] + tally[1] > MAX_ROWS) {
                    break;
                }
                StringBuilder cmd = new StringBuilder();
                for (String chunk : group) {
                    String q = Shell.quote(chunk);
                    cmd.append("find ").append(q)
                            .append(" -type d -printf 'D|0|0|%p\\n' 2>/dev/null;");
                    cmd.append("find ").append(q)
                            .append(" -type f -printf 'F|%s|%T@|%p\\n' 2>/dev/null;");
                }
                Shell.Result r = Privilege.run(cmd.toString());
                if (r == null || r.output == null) {
                    continue;
                }
                String[] lines = r.output.split("\n");
                r = null;
                for (String line : lines) {
                    if (cancel != null && cancel.get()) {
                        return true;
                    }
                    if (ingest(db, line, tally, all, gen)) {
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
                        // let the storage and the CPU breathe between batches
                        try {
                            Thread.sleep(6);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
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
            return true;
        } catch (Throwable t) {
            App.diag("index shell failed: " + t);
            return false;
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
        lastDirs = tally[0];
        lastFiles = tally[1];
        FileIndex.setCached(tally[0] + tally[1], FileIndex.cachedBytes());
        if (cb == null) {
            return;
        }
        final int d = tally[0];
        final int f = tally[1];
        new Handler(Looper.getMainLooper()).post(() -> cb.onProgress(d, f));
    }

    private static boolean ingest(SQLiteDatabase db, String line, int[] tally,
                                  boolean all, long gen) {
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
        index().put(db, path, name, dir, size, mtime, gen);
        if (dir) {
            tally[0]++;
        } else {
            tally[1]++;
        }
        return true;
    }

    // ------------------------------------------------------------------- java

    private static boolean walkByJava(AtomicBoolean cancel, int[] tally, Progress cb,
                                      boolean all, long gen) {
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
                    index().put(db, k, gen);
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
        Prefs.putInt(Prefs.KEY_INDEX_ROWS, 0);
        Prefs.putInt(Prefs.KEY_INDEX_KB, 0);
        FileIndex.setCached(0, 0);
        lastDirs = 0;
        lastFiles = 0;
    }

    /** Keep a single path in sync after an in-app file operation. */
    public static void updatePath(String path) {
        if (path == null || !Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true)) {
            return;
        }
        try {
            File f = new File(path);
            if (!f.exists()) {
                FileIndex.get().remove(path);
                return;
            }
            FileIndex.get().put(FileIndex.get().getWritableDatabase(), f, genNow());
        } catch (Throwable t) {
            App.diag("index update failed: " + t);
        }
    }

    public static void forgetTree(String path) {
        if (path == null || !Prefs.getBool(Prefs.KEY_INDEX_ENABLED, true)) {
            return;
        }
        try {
            FileIndex.get().removeTree(path);
        } catch (Throwable t) {
            App.diag("index forget failed: " + t);
        }
    }

    private static long genNow() {
        return Prefs.getInt(Prefs.KEY_INDEX_AT, 0) * 1000L;
    }
}
