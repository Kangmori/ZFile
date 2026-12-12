package com.zfile.app.index;

import android.database.sqlite.SQLiteDatabase;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.zfile.app.App;
import com.zfile.app.Prefs;
import com.zfile.app.shell.Privilege;
import com.zfile.app.shell.Shell;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Builds {@link FileIndex}.
 *
 * <p>The walk prefers a single privileged {@code find} over the whole tree: one native
 * process enumerates everything the shell can see, including {@code Android/data} and
 * {@code Android/obb}, which plain {@code java.io} cannot open on modern Android. Only
 * files whose extension is in {@link CommonExt} are kept, plus every directory so a hit
 * can be walked to.
 *
 * <p>Without privilege it falls back to a {@code java.io} walk of the reachable tree.
 */
public final class Indexer {

    public interface Progress {
        void onProgress(int dirs, int files);

        void onDone(int dirs, int files, boolean cancelled);
    }

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final int MAX_ROWS = 400_000;

    private Indexer() {
    }

    public static boolean isRunning() {
        return RUNNING.get();
    }

    public static long indexedAt() {
        return Prefs.getInt(Prefs.KEY_INDEX_AT, 0) * 1000L;
    }

    public static void build(final AtomicBoolean cancel, final Progress cb) {
        if (!RUNNING.compareAndSet(false, true)) {
            return;
        }
        new Thread(() -> {
            int[] tally = new int[]{0, 0};
            boolean cancelled = false;
            try {
                cancelled = run(cancel, tally, cb);
            } catch (Throwable t) {
                App.diag("index build failed: " + t);
            } finally {
                RUNNING.set(false);
                if (cb != null) {
                    final int d = tally[0];
                    final int f = tally[1];
                    final boolean c = cancelled;
                    new Handler(Looper.getMainLooper())
                            .post(() -> cb.onDone(d, f, c));
                }
            }
        }, "zfile-index").start();
    }

    private static boolean run(AtomicBoolean cancel, int[] tally, Progress cb) {
        FileIndex index = FileIndex.get();
        index.clear();
        LAST = index;

        boolean privileged = Privilege.isAvailable();
        App.diag("index: roots=" + roots() + " privileged=" + privileged);

        if (privileged && findByShell(cancel, tally, cb)) {
            Prefs.putInt(Prefs.KEY_INDEX_AT, (int) (System.currentTimeMillis() / 1000L));
            App.diag("index done (shell): dirs=" + tally[0] + " files=" + tally[1]);
            return false;
        }
        boolean cancelled = walkByJava(cancel, tally, cb);
        if (!cancelled) {
            Prefs.putInt(Prefs.KEY_INDEX_AT, (int) (System.currentTimeMillis() / 1000L));
        }
        App.diag("index done (java): dirs=" + tally[0] + " files=" + tally[1]
                + " cancelled=" + cancelled);
        return cancelled;
    }

    // ------------------------------------------------------------------ shell

    private static boolean findByShell(AtomicBoolean cancel, int[] tally, Progress cb) {
        // toybox find rejects %y, so directories and files are listed separately;
        // both runs only use specifiers that are supported there.
        StringBuilder cmd = new StringBuilder();
        for (File r : roots()) {
            String p = Shell.quote(r.getAbsolutePath());
            cmd.append("find ").append(p)
                    .append(" -type d -printf 'D|0|0|%p\\n' 2>/dev/null;");
            cmd.append("find ").append(p)
                    .append(" -type f -printf 'F|%s|%T@|%p\\n' 2>/dev/null;");
        }
        Shell.Result r = Privilege.run(cmd.toString());
        if (r == null || r.output == null || r.output.isEmpty()) {
            App.diag("index: find produced nothing");
            return false;
        }

        SQLiteDatabase db = index().getWritableDatabase();
        db.beginTransaction();
        int sinceFlush = 0;
        long lastReport = 0;
        try {
            for (String line : r.output.split("\n")) {
                if (cancel != null && cancel.get()) {
                    return true;
                }
                int b1 = line.indexOf('|');
                int b2 = line.indexOf('|', b1 + 1);
                int b3 = line.indexOf('|', b2 + 1);
                if (b1 < 0 || b2 < 0 || b3 < 0) {
                    continue;
                }
                String type = line.substring(0, b1);
                boolean dir = "D".equals(type);
                if (!dir && !"F".equals(type)) {
                    continue;
                }
                String path = line.substring(b3 + 1);
                if (path.length() < 2) {
                    continue;
                }
                String name = path.substring(path.lastIndexOf('/') + 1);
                if (!dir && !CommonExt.interesting(name)) {
                    continue;
                }
                if (name.startsWith(".") || path.contains("/.thumbnails/")) {
                    continue;
                }
                long size = 0;
                long mtime = 0;
                try {
                    size = Long.parseLong(line.substring(b1 + 1, b2));
                    double sec = Double.parseDouble(line.substring(b2 + 1, b3));
                    mtime = (long) (sec * 1000d);
                } catch (Throwable ignored) {
                }
                index().put(db, path, name, dir, size, mtime);
                if (dir) {
                    tally[0]++;
                } else {
                    tally[1]++;
                }
                if (++sinceFlush >= 2000) {
                    db.setTransactionSuccessful();
                    db.endTransaction();
                    db.beginTransaction();
                    sinceFlush = 0;
                    long now = SystemClock.uptimeMillis();
                    if (now - lastReport > 200 && cb != null) {
                        lastReport = now;
                        final int d = tally[0];
                        final int f = tally[1];
                        new Handler(Looper.getMainLooper()).post(() -> cb.onProgress(d, f));
                    }
                    if (tally[0] + tally[1] > MAX_ROWS) {
                        break;
                    }
                }
            }
            db.setTransactionSuccessful();
            return true;
        } catch (Throwable t) {
            App.diag("index shell parse failed: " + t);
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

    // ------------------------------------------------------------------- java

    private static boolean walkByJava(AtomicBoolean cancel, int[] tally, Progress cb) {
        SQLiteDatabase db = index().getWritableDatabase();
        db.beginTransaction();
        int sinceFlush = 0;
        ArrayDeque<File> queue = new ArrayDeque<>(roots());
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
                    if (!isDir && !CommonExt.interesting(name)) {
                        continue;
                    }
                    index().put(db, k);
                    if (isDir) {
                        tally[0]++;
                        queue.add(k);
                    } else {
                        tally[1]++;
                    }
                    if (++sinceFlush >= 2000) {
                        db.setTransactionSuccessful();
                        db.endTransaction();
                        db.beginTransaction();
                        sinceFlush = 0;
                        if (cancel != null && cancel.get()) {
                            return true;
                        }
                    }
                }
            }
            db.setTransactionSuccessful();
            return false;
        } catch (Throwable t) {
            App.diag("index java walk failed: " + t);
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

    private static FileIndex LAST;

    private static FileIndex index() {
        return LAST != null ? LAST : FileIndex.get();
    }

    /** Storage roots this device exposes to the app. */
    public static List<File> roots() {
        List<File> out = new ArrayList<>();
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null && ext.isDirectory()) {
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
        try {
            App.ctx().deleteDatabase("fileindex.db");
        } catch (Throwable t) {
            Log.w("ZFile", "delete index: " + t);
        }
        Prefs.putInt(Prefs.KEY_INDEX_AT, 0);
    }

    public static String describeName(String path) {
        if (path == null) {
            return "";
        }
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
