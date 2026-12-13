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
import java.util.Arrays;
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
        long total = 0;
        for (File f : files) {
            if (now - f.lastModified() > MAX_AGE_MS) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            } else {
                total += f.length();
            }
        }
        if (total <= MAX_BYTES) {
            return;
        }
        List<File> rest = Arrays.asList(dir.listFiles() == null ? new File[0] : dir.listFiles());
        rest.sort(Comparator.comparingLong(File::lastModified));
        for (File f : rest) {
            if (total <= MAX_BYTES) {
                break;
            }
            total -= f.length();
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** Wipes every export; used when the user clears them from settings. */
    public static void clear(Context ctx) {
        File[] files = exportDir(ctx).listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    public static long exportBytes(Context ctx) {
        File[] files = exportDir(ctx).listFiles();
        if (files == null) {
            return 0;
        }
        long total = 0;
        for (File f : files) {
            total += f.length();
        }
        return total;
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
        File dir = exportDir(ctx);
        File dst = new File(dir, src.getName());
        if (dst.isFile() && dst.length() > 0 && dst.lastModified() >= src.lastModified()) {
            return dst;                       // an up-to-date copy is already there
        }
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
                    if (c.moveToFirst()) {
                        String shown = c.getString(0);
                        if (shown != null && !shown.isEmpty()) {
                            fileName = shown;
                        }
                    }
                    c.close();
                }
            }
            File dir = exportDir(ctx);
            File dst = new File(dir, fileName);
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
        File ready = materialize(act, path);
        if (ready == null) {
            android.widget.Toast.makeText(act,
                    act.getString(R.string.toast_failed, shown),
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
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
