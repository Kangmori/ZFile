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
 * <p>One flat table keyed by path plus a lower-cased name column. Each row also carries a
 * generation stamp: a rescan writes the current generation into every row it touches and
 * deletes whatever still holds an older one, which removes stale entries without ever
 * emptying the table (so the index stays queryable while a refresh runs).
 */
public final class FileIndex extends SQLiteOpenHelper {

    private static final String DB = "fileindex.db";
    private static final int VERSION = 2;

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
                + " dir INTEGER, size INTEGER, mtime INTEGER, gen INTEGER)");
        db.execSQL("CREATE INDEX i_lname ON t(lname)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS t");
        onCreate(db);
    }

    // ------------------------------------------------------------------ write

    public void put(SQLiteDatabase db, String path, String name, boolean dir,
                    long size, long mtime, long gen) {
        ContentValues cv = new ContentValues(7);
        cv.put("path", path);
        cv.put("name", name);
        cv.put("lname", name.toLowerCase(Locale.ROOT));
        cv.put("dir", dir ? 1 : 0);
        cv.put("size", size);
        cv.put("mtime", mtime);
        cv.put("gen", gen);
        db.insertWithOnConflict("t", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void put(SQLiteDatabase db, File f, long gen) {
        put(db, f.getAbsolutePath(), f.getName(), f.isDirectory(),
                f.isDirectory() ? 0 : f.length(), f.lastModified(), gen);
    }

    /** Drop every row whose generation is behind the one just written. */
    public int sweep(SQLiteDatabase db, long gen) {
        return db.delete("t", "gen IS NULL OR gen<>?", new String[]{String.valueOf(gen)});
    }

    public void remove(String path) {
        try {
            getWritableDatabase().delete("t", "path=?", new String[]{path});
        } catch (Throwable ignored) {
        }
    }

    public void removeTree(String path) {
        try {
            getWritableDatabase().delete("t", "path=? OR path LIKE ?",
                    new String[]{path, path + "/%"});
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

    public long sizeBytes() {
        try {
            return new File(getReadableDatabase().getPath()).length();
        } catch (Throwable t) {
            return 0;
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
