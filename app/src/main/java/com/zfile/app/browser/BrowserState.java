package com.zfile.app.browser;

import com.zfile.app.FileItem;
import com.zfile.app.media.MediaBuckets;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java navigation and sort state for the file browser.
 *
 * <p>Keeps the active mode ({@link Mode#HOME}, {@link Mode#BUCKET}, or {@link Mode#DIR}),
 * the active target, and the monotonic load sequence number mutually consistent so stale
 * async loads cannot clobber newer views.
 */
public final class BrowserState {

    public enum Mode {
        HOME, BUCKET, DIR
    }

    private Mode mode = Mode.HOME;
    private String dirPath;
    private String bucketKind;
    private String pendingReveal;
    private int loadSeq;

    public int enterHome() {
        mode = Mode.HOME;
        dirPath = null;
        bucketKind = null;
        return ++loadSeq;
    }

    public int enterBucket(String kind) {
        if (kind == null || kind.isEmpty()) {
            return enterHome();
        }
        mode = Mode.BUCKET;
        dirPath = null;
        bucketKind = kind;
        return ++loadSeq;
    }

    public int enterDir(String path) {
        if (path == null || path.isEmpty()) {
            return enterHome();
        }
        mode = Mode.DIR;
        dirPath = path;
        bucketKind = null;
        return ++loadSeq;
    }

    public int currentSeq() {
        return loadSeq;
    }

    public boolean isCurrentSeq(int seq) {
        return seq == loadSeq;
    }

    public Mode mode() {
        return mode;
    }

    public boolean isHome() {
        return mode == Mode.HOME;
    }

    public boolean isBucket() {
        return mode == Mode.BUCKET;
    }

    public boolean isDir() {
        return mode == Mode.DIR;
    }

    public String bucketKind() {
        return bucketKind;
    }

    public String dirPath() {
        return dirPath;
    }

    public String pendingReveal() {
        return pendingReveal;
    }

    public void setPendingReveal(String path) {
        pendingReveal = (path == null || path.isEmpty()) ? null : path;
    }

    public String consumePendingReveal() {
        String p = pendingReveal;
        pendingReveal = null;
        return p;
    }

    // ------------------------------------------------------------- pure helpers

    /** Entries that only lead somewhere else: media buckets and storage gates. */
    public static boolean isEntry(FileItem item) {
        return item != null && (item.iconRes != 0 || MediaBuckets.isBucket(item.path));
    }

    /** Normalized uppercase extension (max 4 chars) or {@code "?"} when none exists. */
    public static String extensionOf(String name) {
        if (name == null) {
            return "?";
        }
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return "?";
        }
        String ext = name.substring(dot + 1).toUpperCase(Locale.ROOT);
        return ext.length() > 4 ? ext.substring(0, 4) : ext;
    }

    /**
     * Sorts entries in place.
     *
     * @param sort      0 = name, 1 = size, 2 = modified time, 3 = extension/type
     * @param desc      true to reverse the comparison order (directories stay first if enabled)
     * @param dirsFirst true to group directories before files
     */
    public static void sortItems(List<FileItem> items, int sort, boolean desc, boolean dirsFirst) {
        if (items == null || items.size() <= 1) {
            return;
        }
        Collections.sort(items, (a, b) -> {
            if (dirsFirst && a.dir != b.dir) {
                return a.dir ? -1 : 1;
            }
            int c;
            switch (sort) {
                case 1:
                    c = Long.compare(a.size, b.size);
                    if (c == 0) {
                        c = a.name.compareToIgnoreCase(b.name);
                    }
                    break;
                case 2:
                    c = Long.compare(a.modified, b.modified);
                    if (c == 0) {
                        c = a.name.compareToIgnoreCase(b.name);
                    }
                    break;
                case 3:
                    c = extensionOf(a.name).compareTo(extensionOf(b.name));
                    if (c == 0) {
                        c = a.name.compareToIgnoreCase(b.name);
                    }
                    break;
                default:
                    c = a.name.compareToIgnoreCase(b.name);
                    break;
            }
            return desc ? -c : c;
        });
    }

    /**
     * Picks a non-colliding file path in {@code dir}: {@code baseName.ext}, then
     * {@code baseName (2).ext}, {@code baseName (3).ext}, and so on.
     */
    public static File uniqueFile(File dir, String baseName, String ext) {
        String base = (baseName == null || baseName.trim().isEmpty()) ? "archive" : baseName.trim();
        String suffix = (ext == null || ext.isEmpty()) ? "" : (ext.startsWith(".") ? ext : "." + ext);
        File candidate = new File(dir, base + suffix);
        int i = 1;
        while (candidate.exists()) {
            i++;
            candidate = new File(dir, base + " (" + i + ")" + suffix);
        }
        return candidate;
    }

    /**
     * Normalizes a user-supplied new file name: preserves explicit extensions and dotfiles
     * (e.g. {@code config.json}, {@code init.sh}, {@code .nomedia}), and appends {@code .txt}
     * only when no dot is present at all.
     */
    public static String normalizeNewFileName(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        return trimmed.indexOf('.') >= 0 ? trimmed : trimmed + ".txt";
    }

    /**
     * Returns the end offset for the initial selection in a rename dialog so file extensions
     * remain untouched while directories, dotfiles, and extensionless files select in full.
     */
    public static int renameSelectionEnd(String name, boolean isDir) {
        if (name == null || name.isEmpty()) {
            return 0;
        }
        if (isDir) {
            return name.length();
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? dot : name.length();
    }
}
