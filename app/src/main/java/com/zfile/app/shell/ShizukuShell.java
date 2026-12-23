package com.zfile.app.shell;

import android.content.pm.PackageManager;
import android.os.ParcelFileDescriptor;

import com.zfile.app.App;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;

/**
 * Shizuku backend built on the official Shizuku-API.
 *
 * <p>There is no hand written Parcel/transact code here, and no package name is
 * consulted to decide whether the feature is usable: the binder is the only
 * source of truth.
 */
public final class ShizukuShell extends Shell {

    public static final int STATE_UNKNOWN = 0;
    public static final int STATE_MISSING = 1;
    public static final int STATE_NO_BINDER = 2;
    public static final int STATE_NO_PERMISSION = 3;
    public static final int STATE_READY = 4;

    @Override
    public String id() {
        return "shizuku";
    }

    public static boolean ping() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            App.diag("shizuku ping failed: " + t);
            return false;
        }
    }

    public static int version() {
        try {
            return Shizuku.getVersion();
        } catch (Throwable t) {
            return -1;
        }
    }

    public static boolean hasPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                return false;
            }
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            App.diag("shizuku checkSelfPermission failed: " + t);
            return false;
        }
    }

    public static int state() {
        if (!ping()) {
            return ShizukuBinderState.installed() ? STATE_NO_BINDER : STATE_MISSING;
        }
        return hasPermission() ? STATE_READY : STATE_NO_PERMISSION;
    }

    /** Fire the permission request. Never blocks the caller. */
    public static boolean request(int requestCode) {
        try {
            if (!Shizuku.pingBinder()) {
                App.diag("shizuku request: no binder");
                return false;
            }
            if (Shizuku.isPreV11()) {
                App.diag("shizuku request: pre-v11 manager is not supported");
                return false;
            }
            Shizuku.requestPermission(requestCode);
            App.diag("shizuku request sent, code=" + requestCode);
            return true;
        } catch (Throwable t) {
            App.diag("shizuku request failed: " + t);
            return false;
        }
    }

    public static IShizukuService service() {
        try {
            if (!Shizuku.pingBinder()) {
                return null;
            }
            return IShizukuService.Stub.asInterface(
                    new ShizukuBinderWrapper(Shizuku.getBinder()));
        } catch (Throwable t) {
            App.diag("shizuku service() failed: " + t);
            return null;
        }
    }

    @Override
    public boolean probe() {
        int st = state();
        App.diag("shizuku probe: state=" + st + " v=" + version());
        return st == STATE_READY;
    }

    @Override
    public Result exec(String command) {
        IShizukuService svc = service();
        if (svc == null) {
            return new Result(-1, "no shizuku service");
        }
        IRemoteProcess rp = null;
        try {
            rp = svc.newProcess(new String[]{"sh"}, null, null);
            if (rp == null) {
                return new Result(-1, "newProcess returned null");
            }
            OutputStream stdin = new ParcelFileDescriptor.AutoCloseOutputStream(rp.getOutputStream());
            InputStream stdout = new ParcelFileDescriptor.AutoCloseInputStream(rp.getInputStream());
            InputStream stderr = new ParcelFileDescriptor.AutoCloseInputStream(rp.getErrorStream());

            final ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
            Thread errPump = new Thread(() -> pump(stderr, errBuf), "zfile-shizuku-err");
            errPump.setDaemon(true);
            errPump.start();

            final ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
            Thread outPump = new Thread(() -> pump(stdout, outBuf), "zfile-shizuku-out");
            outPump.setDaemon(true);
            outPump.start();

            stdin.write((command + "\nexit\n").getBytes(StandardCharsets.UTF_8));
            stdin.flush();
            stdin.close();

            try {
                outPump.join(30000);
            } catch (InterruptedException ignored) {
            }
            try {
                errPump.join(2000);
            } catch (InterruptedException ignored) {
            }
            int code = rp.waitFor();
            String out = outBuf.toString("UTF-8");
            String err = errBuf.toString("UTF-8");
            return new Result(code, err.isEmpty() ? out : out + "\n" + err);
        } catch (Throwable t) {
            App.diag("shizuku exec failed: " + t);
            return new Result(-1, String.valueOf(t));
        } finally {
            if (rp != null) {
                try {
                    rp.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
