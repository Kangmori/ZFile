package com.zfile.app.open;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.webkit.MimeTypeMap;

import androidx.core.content.FileProvider;

import com.zfile.app.App;
import com.zfile.app.R;
import com.zfile.app.TextEditor;
import com.zfile.app.fs.Fs;
import com.zfile.app.install.ApkInstaller;
import com.zfile.app.shell.Privilege;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * One place that decides how a file leaves this app.
 *
 * <p>Text goes to our own editor. Everything else goes to the platform default handler,
 * falling back to a chooser only when nothing claims the type. Files we cannot read
 * directly — search hits under {@code Android/data} and the like — are first copied into
 * the app's external cache so the receiving app actually gets bytes it can open.
 */
public final class OpenHelper {

    /** Exported files live here, on the external cache so the shell can write them too. */
    private static final String EXPORT_DIR = "open";

    /** Exports older than this are dropped on every prune pass. */
    private static final long MAX_AGE_MS = 60L * 60L * 1000L;

    /** Soft cap for the whole export folder. */
    private static final long MAX_BYTES = 96L * 1024L * 1024L;

    private OpenHelper() {
    }

    public static File exportDir(Context ctx) {
        File base = ctx.getExternalCacheDir();
        if (base == null) {
            base = ctx.getCacheDir();
        }
        File dir = new File(base, EXPORT_DIR);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    /** Drops stale exports and trims the folder back under its cap. */
    public static void prune(Context ctx) {
        File dir = exportDir(ctx);
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        long now = System.currentTimeMillis();
        for (File f : files) {
            pruneEntry(f, now);
        }
        List<File> remaining = new ArrayList<>();
        collectFiles(dir, remaining);
        long total = 0;
        for (File f : remaining) {
            total += f.length();
        }
        if (total <= MAX_BYTES) {
            return;
        }
        remaining.sort(Comparator.comparingLong(File::lastModified));
        for (File f : remaining) {
            if (total <= MAX_BYTES) {
                break;
            }
            total -= f.length();
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        pruneEmptyDirs(dir, false);
    }

    private static void pruneEntry(File f, long now) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    pruneEntry(k, now);
                }
            }
            File[] left = f.listFiles();
            if (left == null || left.length == 0) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } else if (now - f.lastModified() > MAX_AGE_MS) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static void collectFiles(File f, List<File> out) {
        File[] kids = f.listFiles();
        if (kids == null) {
            return;
        }
        for (File k : kids) {
            if (k.isDirectory()) {
                collectFiles(k, out);
            } else {
                out.add(k);
            }
        }
    }

    private static void pruneEmptyDirs(File dir, boolean removeSelf) {
        File[] kids = dir.listFiles();
        if (kids != null) {
            for (File k : kids) {
                if (k.isDirectory()) {
                    pruneEmptyDirs(k, true);
                }
            }
        }
        if (removeSelf) {
            File[] left = dir.listFiles();
            if (left == null || left.length == 0) {
                //noinspection ResultOfMethodCallIgnored
                dir.delete();
            }
        }
    }

    private static void deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    deleteRecursive(k);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static long sizeRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids == null) {
                return 0;
            }
            long total = 0;
            for (File k : kids) {
                total += sizeRecursive(k);
            }
            return total;
        }
        return f.length();
    }

    /** Wipes every export; used when the user clears them from settings. */
    public static void clear(Context ctx) {
        File[] files = exportDir(ctx).listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            deleteRecursive(f);
        }
    }

    public static long exportBytes(Context ctx) {
        return sizeRecursive(exportDir(ctx));
    }

    private static String shortHash(String text) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 5; i++) {
                sb.append(String.format(Locale.US, "%02x", d[i]));
            }
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString(text.hashCode());
        }
    }

    private static String safeName(String name) {
        if (name == null) {
            return "incoming";
        }
        String n = name.replace('\\', '/');
        int slash = n.lastIndexOf('/');
        if (slash >= 0) {
            n = n.substring(slash + 1);
        }
        n = n.trim();
        if (n.isEmpty() || ".".equals(n) || "..".equals(n)) {
            return "incoming";
        }
        return n;
    }

    /**
     * Returns a file the rest of the world can read: the original when our process can
     * read it, otherwise a copy pulled out of the restricted volume through the shell.
     */
    public static File materialize(Context ctx, String path) {
        File src = new File(path);
        if (src.isFile() && src.canRead()) {
            return src;
        }
        File sub = new File(exportDir(ctx), shortHash(path));
        //noinspection ResultOfMethodCallIgnored
        sub.mkdirs();
        File dst = new File(sub, safeName(src.getName()));
        //noinspection ResultOfMethodCallIgnored
        dst.delete();
        String out = dst.getAbsolutePath();
        String in = src.getAbsolutePath();
        Privilege.run("cp -f '" + escape(in) + "' '" + escape(out) + "'");
        if (dst.isFile() && dst.length() > 0) {
            return dst;
        }
        Privilege.run("cat '" + escape(in) + "' > '" + escape(out) + "'");
        if (dst.isFile() && dst.length() > 0) {
            return dst;
        }
        return null;
    }

    private static String escape(String s) {
        return s.replace("'", "'\\''");
    }

    /** Copies content handed over by another app into the export cache so we can edit it. */
    public static String localCopyFrom(Context ctx, Uri uri, String name) {
        try {
            String fileName = name;
            if (fileName == null || fileName.isEmpty()) {
                fileName = "incoming";
                android.database.Cursor c = ctx.getContentResolver().query(uri,
                        new String[]{android.provider.OpenableColumns.DISPLAY_NAME},
                        null, null, null);
                if (c != null) {
                    try {
                        if (c.moveToFirst()) {
                            String shown = c.getString(0);
                            if (shown != null && !shown.isEmpty()) {
                                fileName = shown;
                            }
                        }
                    } finally {
                        c.close();
                    }
                }
            }
            File sub = new File(exportDir(ctx), shortHash(uri.toString()));
            //noinspection ResultOfMethodCallIgnored
            sub.mkdirs();
            File dst = new File(sub, safeName(fileName));
            try (java.io.InputStream in = ctx.getContentResolver().openInputStream(uri);
                 java.io.OutputStream out = new java.io.FileOutputStream(dst)) {
                if (in == null) {
                    return null;
                }
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            }
            return dst.getAbsolutePath();
        } catch (Throwable t) {
            App.diag("incoming copy failed: " + t);
            return null;
        }
    }

    public static String mimeOf(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "*/*";
        }
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return mime == null ? "*/*" : mime;
    }

    /** Sharing intent for a file that already sits somewhere readable. */
    public static Intent viewIntent(Context ctx, File file, String name) {
        Uri uri = FileProvider.getUriForFile(ctx,
                ctx.getPackageName() + ".fileprovider", file);
        return new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mimeOf(name))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /**
     * Opens a path the way the user expects: text in our editor, anything else in the
     * platform default handler, and only a chooser when nothing claims the type.
     */
    public static void open(android.app.Activity act, String path, String name) {
        String shown = name != null ? name : (path == null ? "" : new File(path).getName());
        if (ApkInstaller.isPackage(shown)) {
            ApkInstaller.open(act, path, shown);
            return;
        }
        if (TextEditor.isText(shown) && TextEditor.open(act, path, shown)) {
            return;
        }
        File direct = path == null ? null : new File(path);
        if (direct != null && direct.isFile() && direct.canRead()) {
            dispatchView(act, direct, shown);
            return;
        }
        Privilege.pool().execute(() -> {
            File ready = path == null ? null : materialize(act, path);
            act.runOnUiThread(() -> {
                if (act.isFinishing() || act.isDestroyed()) {
                    return;
                }
                if (ready == null) {
                    android.widget.Toast.makeText(act,
                            act.getString(R.string.toast_failed, shown),
                            android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                dispatchView(act, ready, shown);
            });
        });
    }

    private static void dispatchView(android.app.Activity act, File ready, String shown) {
        Intent view = viewIntent(act, ready, shown);
        try {
            if (act.getPackageManager().resolveActivity(view,
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY) != null) {
                act.startActivity(view);
            } else {
                act.startActivity(Intent.createChooser(view,
                        act.getString(R.string.menu_open_with)));
            }
        } catch (ActivityNotFoundException e) {
            App.diag("no handler for " + shown + ": " + e);
            android.widget.Toast.makeText(act,
                    act.getString(R.string.no_app_for_type),
                    android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            App.diag("open failed: " + t);
            android.widget.Toast.makeText(act,
                    act.getString(R.string.toast_failed, String.valueOf(t.getMessage())),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** True when the file can be handed to another app at all. */
    public static boolean canOpen(String path) {
        File f = new File(path);
        return f.isFile() && (f.canRead() || Privilege.isAvailable());
    }

    /** Kept for callers that only need to know whether the path is inside a restricted tree. */
    public static boolean restricted(String path) {
        return path != null && Fs.restricted(path);
    }
}
