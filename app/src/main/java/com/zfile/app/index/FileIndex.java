package com.zfile.app.index;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.zfile.app.App;
import com.zfile.app.FileItem;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Local filename index.
 *
 * <p>A single flat table, keyed by path, with a lower-cased name column that carries an
 * index. Queries are {@code LIKE '%q%'}, which cannot use the index, but scanning a few
 * hundred thousand short rows inside SQLite is still an order of magnitude cheaper than
 * touching the filesystem.
 */
public final class FileIndex extends SQLiteOpenHelper {

    private static final String DB = "fileindex.db";
    private static final int VERSION = 1;

    private static FileIndex instance;

    public static synchronized FileIndex get() {
        if (instance == null) {
            instance = new FileIndex(App.ctx());
        }
        return instance;
    }

    private FileIndex(Context c) {
        super(c, DB, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE t (path TEXT PRIMARY KEY, name TEXT, lname TEXT,"
                + " dir INTEGER, size INTEGER, mtime INTEGER)");
        db.execSQL("CREATE INDEX i_lname ON t(lname)");
        db.execSQL("CREATE INDEX i_parent ON t(path)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS t");
        onCreate(db);
    }

    // ------------------------------------------------------------------ write

    /** Insert or replace one row; call inside {@link #begin()} / {@link #end()}. */
    public void put(SQLiteDatabase db, File f) {
        ContentValues cv = new ContentValues(6);
        String name = f.getName();
        cv.put("path", f.getAbsolutePath());
        cv.put("name", name);
        cv.put("lname", name.toLowerCase(Locale.ROOT));
        cv.put("dir", f.isDirectory() ? 1 : 0);
        cv.put("size", f.isDirectory() ? 0 : f.length());
        cv.put("mtime", f.lastModified());
        db.insertWithOnConflict("t", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Insert or replace one row from already-known values. */
    public void put(SQLiteDatabase db, String path, String name, boolean dir,
                    long size, long mtime) {
        ContentValues cv = new ContentValues(6);
        cv.put("path", path);
        cv.put("name", name);
        cv.put("lname", name.toLowerCase(Locale.ROOT));
        cv.put("dir", dir ? 1 : 0);
        cv.put("size", size);
        cv.put("mtime", mtime);
        db.insertWithOnConflict("t", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void remove(String path) {
        try {
            getWritableDatabase().delete("t", "path=?", new String[]{path});
        } catch (Throwable ignored) {
        }
    }

    public void clear() {
        try {
            getWritableDatabase().delete("t", null, null);
        } catch (Throwable ignored) {
        }
    }

    public long count() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT count(*) FROM t", null)) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** On-disk size of the database, or 0 when it cannot be measured. */
    public long sizeBytes() {
        try {
            return new java.io.File(getReadableDatabase().getPath()).length();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Remove a path and everything below it. */
    public void removeTree(String path) {
        try {
            getWritableDatabase().delete("t", "path=? OR path LIKE ?",
                    new String[]{path, path + "/%"});
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------- read

    public List<FileItem> search(String query, int limit) {
        List<FileItem> out = new ArrayList<>();
        String like = "%" + query.toLowerCase(Locale.ROOT) + "%";
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT path,name,dir,size,mtime FROM t WHERE lname LIKE ? "
                        + "ORDER BY dir DESC, name LIMIT " + limit, new String[]{like})) {
            while (c.moveToNext()) {
                out.add(new FileItem(c.getString(0), c.getString(1), c.getInt(2) == 1,
                        c.getLong(3), c.getLong(4), c.getString(1).startsWith(".")));
            }
        } catch (Throwable t) {
            App.diag("index search failed: " + t);
        }
        return out;
    }
}
