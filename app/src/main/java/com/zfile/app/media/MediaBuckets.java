package com.zfile.app.media;

import android.content.Context;
import android.database.Cursor;
import android.provider.MediaStore;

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

    /** Lists the newest 2000 entries of a bucket, newest first. */
    public static List<FileItem> list(Context ctx, String kind) {
        if (MUSIC.equals(kind)) {
            return fromMedia(ctx, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    MediaStore.Audio.Media.DISPLAY_NAME,
                    MediaStore.Audio.Media.DATA,
                    MediaStore.Audio.Media.SIZE,
                    MediaStore.Audio.Media.DATE_MODIFIED);
        }
        if (VIDEO.equals(kind)) {
            return fromMedia(ctx, MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.DATA,
                    MediaStore.Video.Media.SIZE,
                    MediaStore.Video.Media.DATE_MODIFIED);
        }
        if (IMAGE.equals(kind)) {
            return fromMedia(ctx, MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.DATA,
                    MediaStore.Images.Media.SIZE,
                    MediaStore.Images.Media.DATE_MODIFIED);
        }
        if (DOCUMENT.equals(kind)) {
            return byExtension(ctx, DOC_EXT);
        }
        if (ARCHIVE.equals(kind)) {
            return byExtension(ctx, ARCHIVE_EXT);
        }
        return new ArrayList<>();
    }

    private static List<FileItem> fromMedia(Context ctx,
                                            android.net.Uri uri,
                                            String nameCol,
                                            String dataCol,
                                            String sizeCol,
                                            String dateCol) {
        List<FileItem> out = new ArrayList<>();
        try (Cursor c = ctx.getContentResolver().query(uri,
                new String[]{nameCol, dataCol, sizeCol, dateCol},
                null, null, dateCol + " DESC")) {
            if (c == null) {
                return out;
            }
            while (c.moveToNext() && out.size() < 2000) {
                String name = c.getString(0);
                String path = c.getString(1);
                if (name == null || path == null || path.isEmpty()) {
                    continue;
                }
                out.add(new FileItem(path, name, false, c.getLong(2), c.getLong(3) * 1000L, false));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** Files the media database has no collection for, filtered by extension. */
    private static List<FileItem> byExtension(Context ctx, String[] extensions) {
        List<FileItem> out = new ArrayList<>();
        Set<String> wanted = new HashSet<>();
        for (String e : extensions) {
            wanted.add(e);
        }
        try (Cursor c = ctx.getContentResolver().query(
                MediaStore.Files.getContentUri("external"),
                new String[]{MediaStore.Files.FileColumns.DISPLAY_NAME,
                        MediaStore.Files.FileColumns.DATA,
                        MediaStore.Files.FileColumns.SIZE,
                        MediaStore.Files.FileColumns.DATE_MODIFIED},
                null, null,
                MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC")) {
            if (c == null) {
                return out;
            }
            while (c.moveToNext() && out.size() < 2000) {
                String name = c.getString(0);
                String path = c.getString(1);
                if (name == null || path == null || path.isEmpty()) {
                    continue;
                }
                String lower = name.toLowerCase(Locale.ROOT);
                boolean match = false;
                for (String e : wanted) {
                    if (lower.endsWith(e)) {
                        match = true;
                        break;
                    }
                }
                if (!match) {
                    continue;
                }
                out.add(new FileItem(path, name, false, c.getLong(2), c.getLong(3) * 1000L, false));
            }
        } catch (Throwable ignored) {
        }
        return out;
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
