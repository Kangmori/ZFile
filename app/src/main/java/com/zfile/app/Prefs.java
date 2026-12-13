package com.zfile.app;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {

    public static final String KEY_THEME = "theme";
    public static final String KEY_LANG = "lang";
    public static final String KEY_SHOW_HIDDEN = "show_hidden";
    public static final String KEY_GRID = "grid";
    public static final String KEY_VIEW_MODE = "view_mode";
    public static final String KEY_SORT = "sort";
    public static final String KEY_SORT_DESC = "sort_desc";
    public static final String KEY_PRIVILEGE = "privilege";
    public static final String KEY_LAST_DIR = "last_dir";
    public static final String KEY_ALLFILES_ASKED = "allfiles_asked";
    public static final String KEY_BOOKMARKS = "bookmarks";
    public static final String KEY_RECENT = "recent";
    public static final String KEY_THUMBS = "thumbnails";
    public static final String KEY_FOLDER_STYLE = "folder_style";
    public static final String KEY_SHOW_CHIP = "show_chip";
    public static final String KEY_SHOW_COUNT = "show_count";
    public static final String KEY_SHOW_DATE = "show_date";
    public static final String KEY_SHOW_SIZE = "show_size";
    public static final String KEY_DYNAMIC_COLOR = "dynamic_color";
    public static final String KEY_INDEX_AT = "index_at";
    public static final String KEY_INDEX_ROWS = "index_rows";
    public static final String KEY_INDEX_KB = "index_kb";
    public static final String KEY_INDEX_ALL = "index_all";
    public static final String KEY_INDEX_AUTO = "index_auto";
    /** Master switch: off means the index is deleted and never built. */
    public static final String KEY_INDEX_ENABLED = "index_enabled";
    /** Automatic refresh interval in minutes; 0 disables it. */
    public static final String KEY_INDEX_INTERVAL_MIN = "index_interval_min";
    public static final String KEY_CLIP_EXPAND = "clip_expand";
    public static final String KEY_ZIP_CONFIRM_MB = "zip_confirm_mb";
    public static final String KEY_DEFAULT_FORMAT = "default_format";
    public static final String KEY_PULL_REFRESH = "pull_refresh";
    public static final String KEY_HOME_DIR = "home_dir";
    public static final String KEY_SHOW_FAB = "show_fab";
    public static final String KEY_FONT_SCALE = "font_scale";
    public static final String KEY_DELETE_AFTER_COMPRESS = "delete_after_compress";
    public static final String KEY_CONFIRM_OVERWRITE = "confirm_overwrite";
    public static final String KEY_PDF_THUMBS = "pdf_thumbs";
    public static final String KEY_ITEM_SIZE = "item_size";
    public static final String KEY_BUCKET_VIEW = "bucket_view";
    public static final String KEY_BUCKET_SORT = "bucket_sort";
    public static final String KEY_BUCKET_DESC = "bucket_desc";
    public static final String KEY_7Z_SOLID = "7z_solid";
    public static final String KEY_COMPRESS_LEVEL = "compress_level";
    public static final String KEY_SEARCH_ENGINE = "search_engine";

    private static SharedPreferences sp;

    private Prefs() {
    }

    /**
     * Restores every preference to its default. Index bookkeeping is kept, otherwise a
     * perfectly good index would look unbuilt.
     */
    public static void resetAll() {
        if (sp == null) {
            return;
        }
        int indexAt = getInt(KEY_INDEX_AT, 0);
        int rows = getInt(KEY_INDEX_ROWS, 0);
        int kb = getInt(KEY_INDEX_KB, 0);
        sp.edit().clear().apply();
        putInt(KEY_INDEX_AT, indexAt);
        putInt(KEY_INDEX_ROWS, rows);
        putInt(KEY_INDEX_KB, kb);
    }

    public static void init(Context c) {
        if (sp == null) {
            sp = c.getApplicationContext().getSharedPreferences("zfile", Context.MODE_PRIVATE);
        }
    }

    private static SharedPreferences sp() {
        return sp;
    }

    public static int getInt(String key, int def) {
        return sp().getInt(key, def);
    }

    public static void putInt(String key, int value) {
        sp().edit().putInt(key, value).apply();
    }

    public static boolean getBool(String key, boolean def) {
        return sp().getBoolean(key, def);
    }

    public static void putBool(String key, boolean value) {
        sp().edit().putBoolean(key, value).apply();
    }

    public static String getString(String key, String def) {
        String v = sp().getString(key, def);
        return v == null ? def : v;
    }

    public static void putString(String key, String value) {
        sp().edit().putString(key, value).apply();
    }
}
