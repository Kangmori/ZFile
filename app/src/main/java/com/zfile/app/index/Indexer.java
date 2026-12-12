package com.zfile.app.index;

import android.database.sqlite.SQLiteDatabase;
import android.os.Environment;
import android.os.SystemClock;

import com.zfile.app.App;
import com.zfile.app.Prefs;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One full walk of shared storage, written into {@link FileIndex}.
 *
 * <p>Runs on its own thread, batches rows into transactions, and honours a cancel token
 * between directories so the UI can abort instantly.
 */
public final class Indexer {

    public interface Progress {
        /** @param dirs directories visited, @param files rows written */
        void onProgress(int dirs, int files);

        void onDone(int dirs, int files, boolean cancelled);
    }

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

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
            int dirs = 0;
            int files = 0;
            boolean cancelled = false;
            SQLiteDatabase db = null;
            try {
                FileIndex index = FileIndex.get();
                db = index.getWritableDatabase();
                index.clear();
                db.beginTransaction();

                ArrayDeque<File> queue = new ArrayDeque<>();
                List<File> roots = roots();
                queue.addAll(roots);

                long lastReport = 0;
                int sinceFlush = 0;

                while (!queue.isEmpty()) {
                    if (cancel != null && cancel.get()) {
                        cancelled = true;
                        break;
                    }
                    File dir = queue.poll();
                    File[] kids = dir.listFiles();
                    if (kids == null) {
                        continue;
                    }
                    dirs++;
                    for (File k : kids) {
                        if (cancel != null && cancel.get()) {
                            cancelled = true;
                            break;
                        }
                        index.put(db, k);
                        files++;
                        sinceFlush++;
                        if (k.isDirectory() && !k.getName().equals(".thumbnails")) {
                            queue.add(k);
                        }
                        if (sinceFlush >= 2000) {
                            db.setTransactionSuccessful();
                            db.endTransaction();
                            db.beginTransaction();
                            sinceFlush = 0;
                            long now = SystemClock.uptimeMillis();
                            if (now - lastReport > 200 && cb != null) {
                                lastReport = now;
                                cb.onProgress(dirs, files);
                            }
                        }
                    }
                }

                db.setTransactionSuccessful();
                db.endTransaction();

                if (!cancelled) {
                    Prefs.putInt(Prefs.KEY_INDEX_AT, (int) (System.currentTimeMillis() / 1000L));
                }
                App.diag("index built: dirs=" + dirs + " files=" + files + " cancelled=" + cancelled);
            } catch (Throwable t) {
                App.diag("index build failed: " + t);
            } finally {
                try {
                    if (db != null && db.inTransaction()) {
                        db.setTransactionSuccessful();
                        db.endTransaction();
                    }
                } catch (Throwable ignored) {
                }
                RUNNING.set(false);
                if (cb != null) {
                    final int d = dirs;
                    final int f = files;
                    final boolean c = cancelled;
                    new android.os.Handler(android.os.Looper.getMainLooper())
                            .post(() -> cb.onDone(d, f, c));
                }
            }
        }, "zfile-index").start();
    }

    private static List<File> roots() {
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
}
