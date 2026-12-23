package com.zfile.app.media;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;

import com.zfile.app.App;
import com.zfile.app.FileItem;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Buckets backed by the system media database: the same index every gallery, music player
 * and document picker reads, so results are instant and need no privilege at all.
 */
public final class MediaBuckets {

    public static final String SCHEME = "media:/";

    public static final String MUSIC = "music";
    public static final String DOCUMENT = "document";
    public static final String IMAGE = "image";
    public static final String VIDEO = "video";
    public static final String ARCHIVE = "archive";

    private static final String[] ARCHIVE_EXT = {
            ".zip", ".7z", ".rar", ".tar", ".gz", ".tgz", ".xz", ".bz2", ".zst", ".lz4",
    };

    private static final String[] DOC_EXT = {
            ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".txt", ".md",
            ".csv", ".epub", ".rtf", ".odt", ".ods", ".odp",
    };

    private MediaBuckets() {
    }

    public static boolean isBucket(String path) {
        return path != null && path.startsWith(SCHEME);
    }

    public static String kindOf(String path) {
        return path == null ? "" : path.substring(SCHEME.length());
    }

    /** Number of entries in a bucket, straight from the database. */
    public static int count(Context ctx, String kind) {
        android.net.Uri uri = bucketUri(kind);
        if (uri == null) {
            return 0;
        }
        try (Cursor c = ctx.getContentResolver().query(uri,
                new String[]{MediaStore.MediaColumns._ID},
                selectionFor(kind), argsFor(kind), null)) {
            if (c != null) {
                return c.getCount();
            }
        } catch (Throwable t) {
            App.diag("bucket count failed: " + t);
        }
        return 0;
    }

    /** One page of a bucket, newest first. Pages keep scrolling past any fixed cap. */
    public static List<FileItem> page(Context ctx, String kind, int offset, int limit) {
        android.net.Uri uri = bucketUri(kind);
        if (uri == null || limit <= 0) {
            return new ArrayList<>();
        }
        List<FileItem> out = new ArrayList<>();
        String sel = selectionFor(kind);
        String[] selArgs = argsFor(kind);
        try {
            Cursor c;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Bundle args = new Bundle();
                if (sel != null) {
                    args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, sel);
                }
                if (selArgs != null) {
                    args.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selArgs);
                }
                args.putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS,
                        new String[]{MediaStore.MediaColumns.DATE_MODIFIED});
                args.putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION,
                        ContentResolver.QUERY_SORT_DIRECTION_DESCENDING);
                args.putInt(ContentResolver.QUERY_ARG_LIMIT, limit);
                args.putInt(ContentResolver.QUERY_ARG_OFFSET, Math.max(0, offset));
                c = ctx.getContentResolver().query(uri, columnsFor(kind), args, null);
            } else {
                String order = orderFor(kind) + " LIMIT " + limit + " OFFSET " + Math.max(0, offset);
                c = ctx.getContentResolver().query(uri, columnsFor(kind), sel, selArgs, order);
            }
            if (c == null) {
                return out;
            }
            try {
                while (c.moveToNext()) {
                    String name = c.getString(0);
                    String path = c.getString(1);
                    if (name == null || path == null || path.isEmpty()) {
                        continue;
                    }
                    out.add(new FileItem(path, name, false, c.getLong(2),
                            c.getLong(3) * 1000L, false));
                }
            } finally {
                c.close();
            }
        } catch (Throwable t) {
            App.diag("bucket page failed: " + t);
        }
        return out;
    }

    private static android.net.Uri bucketUri(String kind) {
        switch (kind) {
            case MUSIC:
                return MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            case VIDEO:
                return MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            case IMAGE:
                return MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            default:
                return MediaStore.Files.getContentUri("external");
        }
    }

    private static String[] columnsFor(String kind) {
        if (DOCUMENT.equals(kind) || ARCHIVE.equals(kind)) {
            return new String[]{MediaStore.Files.FileColumns.DISPLAY_NAME,
                    MediaStore.Files.FileColumns.DATA,
                    MediaStore.Files.FileColumns.SIZE,
                    MediaStore.Files.FileColumns.DATE_MODIFIED};
        }
        if (VIDEO.equals(kind)) {
            return new String[]{MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.DATA, MediaStore.Video.Media.SIZE,
                    MediaStore.Video.Media.DATE_MODIFIED};
        }
        if (IMAGE.equals(kind)) {
            return new String[]{MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.DATA, MediaStore.Images.Media.SIZE,
                    MediaStore.Images.Media.DATE_MODIFIED};
        }
        return new String[]{MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DATE_MODIFIED};
    }

    private static String orderFor(String kind) {
        if (DOCUMENT.equals(kind) || ARCHIVE.equals(kind)) {
            return MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC";
        }
        if (VIDEO.equals(kind)) {
            return MediaStore.Video.Media.DATE_MODIFIED + " DESC";
        }
        if (IMAGE.equals(kind)) {
            return MediaStore.Images.Media.DATE_MODIFIED + " DESC";
        }
        return MediaStore.Audio.Media.DATE_MODIFIED + " DESC";
    }

    /** Extension filter for the buckets the media database has no collection for. */
    private static String selectionFor(String kind) {
        String[] ext = extensionsFor(kind);
        if (ext == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ext.length; i++) {
            if (i > 0) {
                sb.append(" OR ");
            }
            sb.append(MediaStore.Files.FileColumns.DISPLAY_NAME).append(" LIKE ?");
        }
        return sb.toString();
    }

    private static String[] argsFor(String kind) {
        String[] ext = extensionsFor(kind);
        if (ext == null) {
            return null;
        }
        String[] args = new String[ext.length];
        for (int i = 0; i < ext.length; i++) {
            args[i] = "%" + ext[i];
        }
        return args;
    }

    private static String[] extensionsFor(String kind) {
        if (DOCUMENT.equals(kind)) {
            return DOC_EXT;
        }
        if (ARCHIVE.equals(kind)) {
            return ARCHIVE_EXT;
        }
        return null;
    }
    /** Fallback when the media database is unavailable: walk the usual folders. */
    public static List<FileItem> scan(Context ctx, String kind, int limit) {
        List<FileItem> out = new ArrayList<>();
        File ext = android.os.Environment.getExternalStorageDirectory();
        if (ext == null) {
            return out;
        }
        walk(ext, kind, out, limit, 0);
        return out;
    }

    private static void walk(File dir, String kind, List<FileItem> out, int limit, int depth) {
        if (out.size() >= limit || depth > 6) {
            return;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return;
        }
        for (File f : kids) {
            if (out.size() >= limit) {
                return;
            }
            if (f.isDirectory()) {
                if (!f.getName().startsWith(".")) {
                    walk(f, kind, out, limit, depth + 1);
                }
                continue;
            }
            if (matches(kind, f.getName().toLowerCase(Locale.ROOT))) {
                out.add(new FileItem(f));
            }
        }
    }

    private static boolean matches(String kind, String name) {
        switch (kind) {
            case MUSIC:
                return name.endsWith(".mp3") || name.endsWith(".flac") || name.endsWith(".m4a")
                        || name.endsWith(".wav") || name.endsWith(".ogg") || name.endsWith(".ape");
            case VIDEO:
                return name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".avi")
                        || name.endsWith(".mov") || name.endsWith(".webm");
            case IMAGE:
                return name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png")
                        || name.endsWith(".gif") || name.endsWith(".webp") || name.endsWith(".heic");
            case DOCUMENT:
                for (String e : DOC_EXT) {
                    if (name.endsWith(e)) {
                        return true;
                    }
                }
                return false;
            case ARCHIVE:
                for (String e : ARCHIVE_EXT) {
                    if (name.endsWith(e)) {
                        return true;
                    }
                }
                return false;
            default:
                return false;
        }
    }
}
