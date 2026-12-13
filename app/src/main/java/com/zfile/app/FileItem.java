package com.zfile.app;

import java.io.File;

public final class FileItem {

    public final String path;
    public final String name;
    public final boolean dir;
    public final long size;
    public final long modified;
    public final boolean hidden;
    /** Non-zero for virtual entries such as the media buckets on the home page. */
    public final int iconRes;

    public FileItem(File f) {
        this.path = f.getAbsolutePath();
        this.name = f.getName();
        this.dir = f.isDirectory();
        this.size = dir ? 0 : f.length();
        this.modified = f.lastModified();
        this.hidden = f.isHidden() || this.name.startsWith(".");
        this.iconRes = 0;
    }

    public FileItem(String path, String name, boolean dir, long size, long modified, boolean hidden) {
        this.path = path;
        this.name = name;
        this.dir = dir;
        this.size = size;
        this.modified = modified;
        this.hidden = hidden;
        this.iconRes = 0;
    }

    public FileItem(String path, String name, boolean dir, long size, long modified,
                    boolean hidden, int iconRes) {
        this.path = path;
        this.name = name;
        this.dir = dir;
        this.size = size;
        this.modified = modified;
        this.hidden = hidden;
        this.iconRes = iconRes;
    }

    public String parent() {
        int i = path.lastIndexOf('/');
        return i <= 0 ? "/" : path.substring(0, i);
    }

    public static boolean isArchiveName(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".zip") || n.endsWith(".7z") || n.endsWith(".rar")
                || n.endsWith(".tar") || n.endsWith(".gz") || n.endsWith(".xz")
                || n.endsWith(".bz2") || n.endsWith(".tgz") || n.endsWith(".zst")
                || n.endsWith(".lz4") || n.endsWith(".jar") || n.endsWith(".apk");
    }
}
