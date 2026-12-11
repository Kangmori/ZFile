package com.zfile.app.shell;

import com.zfile.app.App;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * A privilege backend. Every implementation returns the raw combined
 * stdout/stderr of {@code sh -c <command>} and the exit code.
 */
public abstract class Shell {

    public static final class Result {
        public final int code;
        public final String output;

        Result(int code, String output) {
            this.code = code;
            this.output = output;
        }

        public boolean ok() {
            return code == 0;
        }

        @Override
        public String toString() {
            return "code=" + code + " out=" + output;
        }
    }

    public abstract String id();

    /** Returns true when this backend can actually run privileged commands right now. */
    public abstract boolean probe();

    public abstract Result exec(String command);

    // ------------------------------------------------------------- helpers

    protected static void pump(InputStream in, ByteArrayOutputStream out) {
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                synchronized (out) {
                    out.write(buf, 0, n);
                }
            }
            in.close();
        } catch (Throwable ignored) {
        }
    }

    protected static Result drain(java.lang.Process p, String command) {
        try {
            final ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
            Thread errPump = new Thread(() -> pump(p.getErrorStream(), errBuf), "zfile-shell-err");
            errPump.setDaemon(true);
            errPump.start();

            final ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
            Thread outPump = new Thread(() -> pump(p.getInputStream(), outBuf), "zfile-shell-out");
            outPump.setDaemon(true);
            outPump.start();

            OutputStream stdin = p.getOutputStream();
            stdin.write((command + "\nexit\n").getBytes(StandardCharsets.UTF_8));
            stdin.flush();
            stdin.close();

            outPump.join(30000);
            errPump.join(2000);
            int code = p.waitFor();

            String out = outBuf.toString("UTF-8");
            String err = errBuf.toString("UTF-8");
            if (!err.trim().isEmpty()) {
                out = out + "\n" + err;
            }
            return new Result(code, out);
        } catch (Throwable t) {
            App.diag("shell drain failed: " + t);
            return new Result(-1, String.valueOf(t));
        }
    }

    protected static Result drainProcess(java.lang.Process p) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            pump(p.getInputStream(), bos);
            int code = p.waitFor();
            return new Result(code, bos.toString("UTF-8"));
        } catch (Throwable t) {
            return new Result(-1, String.valueOf(t));
        }
    }

    public static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }
}
