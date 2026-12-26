package com.zfile.app.fs;

import com.zfile.app.App;
import com.zfile.app.FileItem;
import com.zfile.app.shell.Privilege;
import com.zfile.app.shell.Shell;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Filesystem routing layer.
 *
 * <p>Everything outside the app sandbox (/Android/data, /Android/obb, /data, ...)
 * is invisible to plain {@link File} even with MANAGE_EXTERNAL_STORAGE. Whenever a
 * privileged shell is available those paths are handled by {@code sh} instead, with
 * plain java.io as the fallback.
 */
public final class Fs {

    private Fs() {
    }

    public static boolean restricted(String path) {
        if (path == null) {
            return false;
        }
        return path.contains("/Android/data")
                || path.contains("/Android/obb")
                || path.startsWith("/data/")
                || path.equals("/data")
                || path.startsWith("/system/")
                || path.equals("/system")
                || path.startsWith("/vendor/")
                || path.startsWith("/product/")
                || path.startsWith("/apex/")
                || path.startsWith("/root/")
                || path.startsWith("/sbin/")
                || path.startsWith("/etc/")
                || path.startsWith("/proc/");
    }

    /** True when the current listing strategy is a privileged shell. */
    public static boolean shellActive() {
        return Privilege.shell() != null;
    }

    // ------------------------------------------------------------------ list

    public static List<FileItem> list(File dir, boolean showHidden) {
        Privilege.ensureReady();
        String path = dir.getAbsolutePath();
        Shell sh = Privilege.shell();
        if (sh != null && restricted(path)) {
            List<FileItem> viaShell = shellList(dir, showHidden);
            if (viaShell != null) {
                App.diag("list via shell: " + path + " -> " + viaShell.size());
                return viaShell;
            }
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            if (sh != null) {
                List<FileItem> viaShell = shellList(dir, showHidden);
                if (viaShell != null) {
                    App.diag("list via shell (fallback): " + path);
                    return viaShell;
                }
            }
            App.diag("list failed: " + path);
            return new ArrayList<>();
        }
        List<FileItem> out = new ArrayList<>(kids.length);
        for (File f : kids) {
            FileItem it = new FileItem(f);
            if (it.hidden && !showHidden) {
                continue;
            }
            out.add(it);
        }
        return out;
    }

    /**
     * One round trip: {@code stat -c '%F|%s|%Y|%n'} over the directory glob.
     * Returns null when the shell could not do it at all.
     */
    private static List<FileItem> shellList(File dir, boolean showHidden) {
        String q = Shell.quote(dir.getAbsolutePath());
        String cmd = "cd " + q + " 2>/dev/null || { echo \"#ZF_ERR_CD\"; exit 1; }\n"
                + "stat -c '%F|%s|%Y|%n' -- * .[!.]* ..?* 2>/dev/null\n"
                + "echo \"#ZF_OK\"";
        Shell.Result r = Privilege.run(cmd);
        if (r == null) {
            return null;
        }
        if (r.output.contains("#ZF_ERR_CD")) {
            App.diag("shell cd failed: " + dir);
            return null;
        }
        if (!r.output.contains("#ZF_OK")) {
            App.diag("shell stat failed: " + dir + " -> " + r.output);
            return null;
        }
        String base = dir.getAbsolutePath();
        List<FileItem> out = new ArrayList<>();
        for (String line : r.output.split("\n")) {
            String s = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
            if (s.isEmpty() || s.startsWith("#ZF_")) {
                continue;
            }
            String[] parts = s.split("\\|", 4);
            if (parts.length < 4) {
                continue;
            }
            try {
                String type = parts[0];
                long size = Long.parseLong(parts[1].trim());
                long mtime = Long.parseLong(parts[2].trim()) * 1000L;
                String name = parts[3];
                if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
                    continue;
                }
                boolean isDir = type.toLowerCase().contains("directory");
                boolean hidden = name.startsWith(".");
                if (hidden && !showHidden) {
                    continue;
                }
                String fullPath = "/".equals(base) ? "/" + name : base + "/" + name;
                out.add(new FileItem(fullPath, name, isDir, size, mtime, hidden));
            } catch (Throwable t) {
                App.diag("shell stat parse skip: " + s);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------- ops

    public static boolean exists(File f) {
        if (f.exists()) {
            return true;
        }
        Shell.Result r = Privilege.run("[ -e " + Shell.quote(f.getAbsolutePath()) + " ] && echo Y || echo N");
        return r != null && r.output.trim().endsWith("Y");
    }

    public static boolean mkdir(File dir) {
        if (dir.mkdirs()) {
            return true;
        }
        Shell.Result r = Privilege.run("mkdir -p " + Shell.quote(dir.getAbsolutePath()));
        return r != null && r.ok() && exists(dir);
    }

    public static boolean createFile(File f) {
        if (exists(f)) {
            return false;
        }
        try {
            if (f.createNewFile()) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        String q = Shell.quote(f.getAbsolutePath());
        Shell.Result r = Privilege.run("[ ! -e " + q + " ] && : > " + q);
        return r != null && r.ok();
    }

    public static boolean delete(File f) {
        if (deleteDirect(f)) {
            return true;
        }
        Shell.Result r = Privilege.run("rm -rf " + Shell.quote(f.getAbsolutePath()));
        return r != null && r.ok();
    }

    private static boolean deleteDirect(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    deleteDirect(k);
                }
            }
        }
        return f.delete();
    }

    /** True when dst equals src or sits inside src (prevents self-copy / self-move loops). */
    public static boolean isSameOrDescendant(File src, File dst) {
        String s = normalizePath(src);
        String d = normalizePath(dst);
        if (s.equals(d)) {
            return true;
        }
        String sep = File.separator;
        return d.startsWith(s.endsWith(sep) ? s : s + sep);
    }

    private static String normalizePath(File f) {
        try {
            return f.getCanonicalPath();
        } catch (Throwable ignored) {
            return f.getAbsolutePath();
        }
    }

    public static boolean rename(File src, File dst) {
        if (isSameOrDescendant(src, dst) && !normalizePath(src).equals(normalizePath(dst))) {
            return false;
        }
        if (src.renameTo(dst)) {
            return true;
        }
        Shell.Result r = Privilege.run("mv " + Shell.quote(src.getAbsolutePath())
                + " " + Shell.quote(dst.getAbsolutePath()));
        return r != null && r.ok();
    }

    public static boolean copy(File src, File dst) {
        if (isSameOrDescendant(src, dst)) {
            return false;
        }
        if (copyDirect(src, dst)) {
            return true;
        }
        Shell.Result r = Privilege.run(
                "rm -rf " + Shell.quote(dst.getAbsolutePath()) + " ; "
                        + "cp -a " + Shell.quote(src.getAbsolutePath())
                        + " " + Shell.quote(dst.getAbsolutePath()));
        return r != null && r.ok();
    }

    private static boolean copyDirect(File src, File dst) {
        try {
            if (src.isDirectory()) {
                if (!dst.exists() && !dst.mkdirs()) {
                    return false;
                }
                File[] kids = src.listFiles();
                if (kids == null) {
                    return false;
                }
                for (File k : kids) {
                    if (!copyDirect(k, new File(dst, k.getName()))) {
                        return false;
                    }
                }
                return true;
            }
            if (dst.exists() && !dst.delete()) {
                return false;
            }
            try (java.io.InputStream in = new java.io.FileInputStream(src);
                 java.io.OutputStream out = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Names of the children of {@code dir}, shell or direct. */
    public static List<String> names(File dir) {
        List<FileItem> items = list(dir, true);
        List<String> out = new ArrayList<>(items.size());
        for (FileItem i : items) {
            out.add(i.name);
        }
        return out;
    }

    public static List<String> asPaths(List<File> files) {
        List<String> out = new ArrayList<>(files.size());
        for (File f : files) {
            out.add(f.getAbsolutePath());
        }
        return out;
    }

    public static String join(String[] parts, String sep) {
        return String.join(sep, Arrays.asList(parts));
    }
}
