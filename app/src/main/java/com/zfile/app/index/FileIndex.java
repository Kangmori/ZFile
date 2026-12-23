package com.zfile.app.index;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.zfile.app.App;
import com.zfile.app.FileItem;
import com.zfile.app.Prefs;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Local filename index backed by an FTS4 table.
 *
 * <p>Two tables: {@code t} holds the metadata (path, size, mtime, generation, id) and
 * {@code fts} is a contentless FTS4 index keyed by the same id. Queries go through
 * {@code MATCH}, which is a word/prefix lookup instead of a full table scan; when that
 * produced nothing the caller falls back to {@code LIKE} so odd fragments still work.
 *
 * <p>Tokens are the raw name plus character bigrams of every CJK run — unicode61 treats a
 * run of Han characters as a single token, which would make any mid-name search on a
 * Chinese filename fail. With bigrams, "子维" indexes as its own token.
 */
public final class FileIndex extends SQLiteOpenHelper {

    private static final String DB = "fileindex.db";
    private static final int VERSION = 4;

    private static FileIndex instance;

    // UI-facing copies. Reading count()/sizeBytes() from the main thread while a build
    // is writing would block on the database lock, so the UI only ever reads these.
    private static volatile long cachedRows = -1;
    private static volatile long cachedBytes = -1;

    public static long cachedRows() {
        return cachedRows < 0 ? 0 : cachedRows;
    }

    public static long cachedBytes() {
        return cachedBytes < 0 ? 0 : cachedBytes;
    }

    public static void setCached(long rows, long bytes) {
        cachedRows = rows;
        cachedBytes = bytes;
    }

    public static synchronized FileIndex get() {
        if (instance == null) {
            instance = new FileIndex(App.ctx());
        }
        return instance;
    }

    private FileIndex(Context c) {
        super(c, DB, null, VERSION);
        // WAL keeps readers (the UI asks for the row count) off the writer's locks
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE t (id INTEGER PRIMARY KEY AUTOINCREMENT, path TEXT UNIQUE,"
                + " name TEXT, lname TEXT, dir INTEGER, size INTEGER, mtime INTEGER,"
                + " gen INTEGER)");
        db.execSQL("CREATE INDEX i_lname ON t(lname)");
        db.execSQL("CREATE VIRTUAL TABLE fts USING fts4(tok)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS t");
        db.execSQL("DROP TABLE IF EXISTS fts");
        onCreate(db);
        Prefs.putInt(Prefs.KEY_INDEX_AT, 0);
        Prefs.putInt(Prefs.KEY_INDEX_ROWS, 0);
        Prefs.putInt(Prefs.KEY_INDEX_KB, 0);
        setCached(0, 0);
    }

    // ------------------------------------------------------------------ write

    public void put(SQLiteDatabase db, String path, String name, boolean dir,
                    long size, long mtime, long gen) {
        long oldId = -1;
        try (Cursor c = db.rawQuery("SELECT id FROM t WHERE path=?", new String[]{path})) {
            if (c.moveToFirst()) {
                oldId = c.getLong(0);
            }
        } catch (Throwable ignored) {
        }
        if (oldId > 0) {
            db.delete("t", "id=?", new String[]{String.valueOf(oldId)});
            try {
                db.execSQL("DELETE FROM fts WHERE docid=?", new Object[]{oldId});
            } catch (Throwable ignored) {
            }
        }
        ContentValues cv = new ContentValues(7);
        cv.put("path", path);
        cv.put("name", name);
        cv.put("lname", name.toLowerCase(Locale.ROOT));
        cv.put("dir", dir ? 1 : 0);
        cv.put("size", size);
        cv.put("mtime", mtime);
        cv.put("gen", gen);
        long id = db.insert("t", null, cv);
        if (id <= 0) {
            return;
        }
        try {
            db.execSQL("INSERT INTO fts(docid, tok) VALUES(?, ?)", new Object[]{id, tokens(name)});
        } catch (Throwable t) {
            App.diag("fts insert failed: " + t);
        }
    }

    public void put(SQLiteDatabase db, File f, long gen) {
        put(db, f.getAbsolutePath(), f.getName(), f.isDirectory(),
                f.isDirectory() ? 0 : f.length(), f.lastModified(), gen);
    }

    public int sweep(SQLiteDatabase db, long gen) {
        int removed = 0;
        try (Cursor c = db.rawQuery("SELECT id FROM t WHERE gen IS NULL OR gen<>?",
                new String[]{String.valueOf(gen)})) {
            List<Long> ids = new ArrayList<>();
            while (c.moveToNext()) {
                ids.add(c.getLong(0));
            }
            for (Long id : ids) {
                removed += db.delete("t", "id=?", new String[]{String.valueOf(id)});
                try {
                    db.execSQL("DELETE FROM fts WHERE docid=?", new Object[]{id});
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            App.diag("sweep failed: " + t);
        }
        return removed;
    }

    public void remove(String path) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            long id = -1;
            try (Cursor c = db.rawQuery("SELECT id FROM t WHERE path=?", new String[]{path})) {
                if (c.moveToFirst()) {
                    id = c.getLong(0);
                }
            }
            db.delete("t", "path=?", new String[]{path});
            if (id > 0) {
                db.execSQL("DELETE FROM fts WHERE docid=?", new Object[]{id});
            }
        } catch (Throwable ignored) {
        }
    }

    public void removeTree(String path) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            List<Long> ids = new ArrayList<>();
            try (Cursor c = db.rawQuery("SELECT id FROM t WHERE path=? OR path LIKE ?",
                    new String[]{path, path + "/%"})) {
                while (c.moveToNext()) {
                    ids.add(c.getLong(0));
                }
            }
            for (Long id : ids) {
                db.delete("t", "id=?", new String[]{String.valueOf(id)});
                try {
                    db.execSQL("DELETE FROM fts WHERE docid=?", new Object[]{id});
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public void clear() {
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.delete("t", null, null);
            db.execSQL("DELETE FROM fts");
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
        long t0 = android.os.SystemClock.uptimeMillis();
        List<FileItem> out = searchFts(query, limit);
        String via = "fts";
        if (out.isEmpty()) {
            out = searchLike(query, limit);
            via = "like";
        }
        com.zfile.app.App.diag("index search '" + query + "' via " + via + " -> "
                + out.size() + " in " + (android.os.SystemClock.uptimeMillis() - t0) + "ms");
        return out;
    }

    private List<FileItem> searchFts(String query, int limit) {
        List<FileItem> out = new ArrayList<>();
        String match = toMatch(query);
        if (match.isEmpty()) {
            return out;
        }
        String sql = "SELECT t.path,t.name,t.dir,t.size,t.mtime FROM fts"
                + " JOIN t ON t.id = fts.docid WHERE fts MATCH ?"
                + " ORDER BY t.dir DESC, t.name LIMIT " + limit;
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[]{match})) {
            while (c.moveToNext()) {
                out.add(row(c));
            }
        } catch (Throwable t) {
            App.diag("fts query failed (" + match + "): " + t);
            out.clear();
        }
        return out;
    }

    private List<FileItem> searchLike(String query, int limit) {
        List<FileItem> out = new ArrayList<>();
        String escaped = query.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        String like = "%" + escaped + "%";
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT path,name,dir,size,mtime FROM t WHERE lname LIKE ? ESCAPE '\\' "
                        + "ORDER BY dir DESC, name LIMIT " + limit, new String[]{like})) {
            while (c.moveToNext()) {
                out.add(row(c));
            }
        } catch (Throwable t) {
            App.diag("index search failed: " + t);
        }
        return out;
    }

    private static FileItem row(Cursor c) {
        String name = c.getString(1);
        return new FileItem(c.getString(0), name, c.getInt(2) == 1,
                c.getLong(3), c.getLong(4), name.startsWith("."));
    }

    // ----------------------------------------------------------------- tokens

    /** Tokens stored for a name: the name itself plus CJK bigrams. */
    static String tokens(String name) {
        StringBuilder sb = new StringBuilder(name);
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < name.length(); ) {
            int cp = name.codePointAt(i);
            if (isCjk(cp)) {
                run.appendCodePoint(cp);
            } else if (run.length() > 0) {
                appendBigrams(sb, run.toString());
                run.setLength(0);
            }
            i += Character.charCount(cp);
        }
        if (run.length() > 0) {
            appendBigrams(sb, run.toString());
        }
        return sb.toString();
    }

    private static void appendBigrams(StringBuilder sb, String run) {
        if (run.length() < 2) {
            return;
        }
        for (int i = 0; i + 1 < run.length(); i++) {
            sb.append(' ').append(run, i, i + 2);
        }
    }

    static boolean isCjk(int cp) {
        return (cp >= 0x2E80 && cp <= 0x9FFF) || (cp >= 0xF900 && cp <= 0xFAFF)
                || (cp >= 0xFF00 && cp <= 0xFFEF) || (cp >= 0x20000 && cp <= 0x2FA1F);
    }

    /** Builds an FTS4 MATCH expression: ASCII terms become prefixes, CJK terms bigrams. */
    static String toMatch(String query) {
        StringBuilder sb = new StringBuilder();
        for (String term : query.trim().split("\\s+")) {
            if (term.isEmpty()) {
                continue;
            }
            StringBuilder cjk = new StringBuilder();
            StringBuilder ascii = new StringBuilder();
            for (int i = 0; i < term.length(); ) {
                int cp = term.codePointAt(i);
                if (isCjk(cp)) {
                    cjk.appendCodePoint(cp);
                } else if (Character.isLetterOrDigit(cp)) {
                    ascii.appendCodePoint(cp);
                }
                i += Character.charCount(cp);
            }
            if (ascii.length() > 0) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(ascii.toString().toLowerCase(Locale.ROOT)).append('*');
            }
            if (cjk.length() == 1) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(cjk).append('*');
            } else if (cjk.length() > 1) {
                for (int i = 0; i + 1 < cjk.length(); i++) {
                    if (sb.length() > 0) {
                        sb.append(' ');
                    }
                    sb.append('"').append(cjk, i, i + 2).append('"');
                }
            }
        }
        return sb.toString();
    }
}
