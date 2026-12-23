package com.zfile.app.install;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.zfile.app.App;
import com.zfile.app.R;
import com.zfile.app.shell.Privilege;
import com.zfile.app.shell.Shell;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Package installation for {@code .apk}, {@code .apks}, {@code .xapk} and {@code .apkm}.
 *
 * <p>Two routes: the platform installer (only for a plain {@code .apk}) and a silent
 * {@code pm install} over the privileged shell, which also handles split bundles by
 * unpacking the container into {@code /data/local/tmp} and calling
 * {@code pm install-multiple}.
 */
public final class ApkInstaller {

    private static final String TMP_APK = "/data/local/tmp/zfile_install.apk";
    private static final String TMP_DIR = "/data/local/tmp/zfile_splits";

    private ApkInstaller() {
    }

    public static boolean isPackage(String name) {
        if (name == null) {
            return false;
        }
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".apk") || n.endsWith(".apks")
                || n.endsWith(".xapk") || n.endsWith(".apkm");
    }

    public static boolean isBundle(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return n.endsWith(".apks") || n.endsWith(".xapk") || n.endsWith(".apkm");
    }

    /** Shows the install chooser. */
    public static void open(Activity a, String path, String name) {
        boolean bundle = isBundle(name);
        boolean privileged = Privilege.shell() != null;

        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        if (!bundle) {
            labels.add(a.getString(R.string.install_system));
            actions.add(() -> systemInstaller(a, path));
        }
        if (privileged) {
            labels.add(a.getString(R.string.install_silent));
            actions.add(() -> silent(a, path, name, false));
            labels.add(a.getString(R.string.install_silent_downgrade));
            actions.add(() -> silent(a, path, name, true));
        }
        labels.add(a.getString(R.string.cancel));
        actions.add(() -> {
        });

        if (labels.size() == 1) {
            // no privilege and no plain apk: nothing we can do
            Toast.makeText(a, a.getString(R.string.install_no_privilege),
                    Toast.LENGTH_LONG).show();
            return;
        }

        new MaterialAlertDialogBuilder(a)
                .setTitle(a.getString(R.string.install_title, name))
                .setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run())
                .show();
    }

    // -------------------------------------------------------------- platform

    private static void systemInstaller(Activity a, String path) {
        File direct = new File(path);
        if (direct.isFile() && direct.canRead()) {
            launchSystemInstaller(a, direct);
            return;
        }
        Privilege.pool().execute(() -> {
            File ready = com.zfile.app.open.OpenHelper.materialize(a, path);
            a.runOnUiThread(() -> {
                if (ready == null) {
                    Toast.makeText(a, a.getString(R.string.toast_failed, direct.getName()),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                launchSystemInstaller(a, ready);
            });
        });
    }

    private static void launchSystemInstaller(Activity a, File file) {
        try {
            Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".fileprovider", file);
            Intent i = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable t) {
            toast(a, a.getString(R.string.toast_failed, String.valueOf(t)));
        }
    }

    // ---------------------------------------------------------------- silent

    private static void silent(Activity a, String path, String name, boolean downgrade) {
        Toast t = Toast.makeText(a, a.getString(R.string.install_running), Toast.LENGTH_LONG);
        t.setGravity(Gravity.BOTTOM, 0, 120);
        t.show();

        Privilege.pool().execute(() -> {
            String error = null;
            String detail = null;
            try {
                detail = installSilently(path, name, downgrade);
            } catch (Throwable ex) {
                error = String.valueOf(ex.getMessage());
                App.diag("silent install failed: " + ex);
            }
            final String fe = error;
            final String fd = detail;
            a.runOnUiThread(() -> {
                if (fe == null) {
                    Toast.makeText(a, a.getString(R.string.install_done), Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(a, a.getString(R.string.install_failed, fe),
                            Toast.LENGTH_LONG).show();
                }
                if (fd != null && fd.length() > 0) {
                    App.diag("pm output: " + fd);
                }
            });
        });
    }

    private static String installSilently(String path, String name, boolean downgrade) {
        String flags = downgrade ? "-r -d" : "-r";
        Shell.Result r;
        String command;
        if (!isBundle(name)) {
            command = "cp -f " + Shell.quote(path) + " " + TMP_APK + " && chmod 644 " + TMP_APK
                    + " && pm install " + flags + " " + TMP_APK
                    + "; rm -f " + TMP_APK;
            r = Privilege.run(command);
            check(r, "install");
            return r.output;
        }
        command = "rm -rf " + TMP_DIR + " && mkdir -p " + TMP_DIR
                + " && unzip -o -q " + Shell.quote(path) + " '*.apk' -d " + TMP_DIR
                + " && apks=$(find " + TMP_DIR + " -name '*.apk')"
                + " && [ -n \"$apks\" ]"
                + " && pm install-multiple " + flags + " $apks"
                + "; rm -rf " + TMP_DIR;
        r = Privilege.run(command);
        check(r, "install-multiple");
        return r.output;
    }

    private static void check(Shell.Result r, String what) {
        if (r == null) {
            throw new IllegalStateException("no privilege");
        }
        String out = r.output == null ? "" : r.output;
        if (!out.contains("Success") || out.contains("Failure")) {
            String trimmed = out.trim();
            if (trimmed.length() > 300) {
                trimmed = trimmed.substring(trimmed.length() - 300);
            }
            throw new IllegalStateException(what + ": " + trimmed);
        }
    }

    private static void toast(Activity a, String s) {
        a.runOnUiThread(() -> Toast.makeText(a, s, Toast.LENGTH_LONG).show());
    }
}
