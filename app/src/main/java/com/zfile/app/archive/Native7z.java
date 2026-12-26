package com.zfile.app.archive;

import com.zfile.app.App;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Native 7-Zip backend.
 *
 * <p>The official {@code 7zz} console is shipped as {@code libp7zbin.so} so that it
 * lands in the APK's native library directory, which is the only place Android 10+
 * still lets an app execute from. It is run straight from there as a child process.
 */
public final class Native7z {

    private static File cachedBinary;

    private Native7z() {
    }

    /**
     * Locate an executable copy of 7-Zip.
     *
     * <p>Android 10+ denies {@code execute} on {@code app_data_file}, so copying the
     * binary into {@code filesDir/bin} (the classic trick) no longer runs. The app's
     * native library dir is executable, and jniLibs entries land there, so that is
     * the primary location; the private-dir copy stays as a fallback for older
     * releases.
     */
    public static synchronized File binary() {
        if (cachedBinary != null && cachedBinary.canExecute()) {
            return cachedBinary;
        }
        cachedBinary = null;

        // 1) straight out of the native library dir
        try {
            File libDir = new File(App.ctx().getApplicationInfo().nativeLibraryDir);
            File direct = new File(libDir, "libp7zbin.so");
            App.diag("native7z: probing " + direct + " (exists=" + direct.exists()
                    + " exec=" + direct.canExecute() + ")");
            if (probeBinary(direct)) {
                cachedBinary = direct;
                App.diag("native7z: using " + direct);
                return direct;
            }
        } catch (Throwable t) {
            App.diag("native7z: lib dir probe failed " + t);
        }

        // 2) private copy fallback
        try {
            File copied = copyToPrivate();
            if (copied != null && probeBinary(copied)) {
                cachedBinary = copied;
                App.diag("native7z: using copy " + copied);
                return copied;
            }
        } catch (Throwable t) {
            App.diag("native7z: private copy failed " + t);
        }
        App.diag("native7z: no usable binary");
        return null;
    }

    private static boolean probeBinary(File bin) {
        if (bin == null || !bin.exists() || !bin.canExecute()) {
            return false;
        }
        String v = runVersion(bin);
        App.diag("native7z: version probe -> " + v);
        return v != null;
    }

    private static File copyToPrivate() {
        try {
            File src = new File(App.ctx().getApplicationInfo().nativeLibraryDir, "libp7zbin.so");
            if (!src.exists()) {
                return null;
            }
            File dir = new File(App.ctx().getFilesDir(), "bin");
            if (!dir.exists() && !dir.mkdirs()) {
                return null;
            }
            File dst = new File(dir, "p7zbin");
            if (!dst.exists() || dst.length() != src.length()) {
                try (InputStream in = new java.io.FileInputStream(src);
                     FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                }
            }
            //noinspection ResultOfMethodCallIgnored
            dst.setExecutable(true, false);
            return dst.canExecute() ? dst : null;
        } catch (Throwable t) {
            App.diag("native7z: copy failed " + t);
            return null;
        }
    }

    public static boolean available() {
        return binary() != null;
    }

    /** 7-Zip POSIX defaults to $TMPDIR/tmp, which is not writable in the app sandbox. */
    private static File tmpDir() {
        File dir = new File(App.ctx().getFilesDir(), "tmp");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private static String versionCache;

    /** e.g. "7-Zip (z) 26.06 (arm64) : Copyright (c) 1999-2026 Igor Pavlov" */
    public static synchronized String version() {
        if (versionCache != null) {
            return versionCache;
        }
        File bin = binary();
        if (bin == null) {
            versionCache = "";
            return versionCache;
        }
        versionCache = runVersion(bin);
        if (versionCache == null) {
            versionCache = "";
        }
        return versionCache;
    }

    private static String runVersion(File bin) {
        try {
            Process p = new ProcessBuilder(bin.getAbsolutePath()).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                int count = 0;
                while ((line = r.readLine()) != null && count++ < 8) {
                    sb.append(line).append('\n');
                }
            }
            p.waitFor();
            String s = sb.toString().trim();
            if (!s.toLowerCase(Locale.ROOT).contains("7-zip")) {
                return null;
            }
            int nl = s.indexOf('\n');
            return nl > 0 ? s.substring(0, nl) : s;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String logCmd(List<String> cmd) {
        List<String> masked = new ArrayList<>(cmd.size());
        for (String arg : cmd) {
            if (arg.startsWith("-p") && arg.length() > 2) {
                masked.add("-p***");
            } else {
                masked.add(arg);
            }
        }
        return java.util.Arrays.toString(masked.toArray());
    }

    public static List<ArchiveEngine.Entry> list(File archive, String password) throws Exception {
        File bin = binary();
        if (bin == null) {
            throw new IllegalStateException("native 7-Zip unavailable");
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(bin.getAbsolutePath());
        cmd.add("l");
        cmd.add("-slt");
        cmd.add("-sccUTF-8");
        cmd.add("-w" + tmpDir().getAbsolutePath());
        cmd.add("-p" + (password == null ? "" : password));
        cmd.add("--");
        cmd.add(archive.getAbsolutePath());

        com.zfile.app.App.diag("7z: " + logCmd(cmd));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        List<ArchiveEngine.Entry> out = new ArrayList<>();
        String path = null;
        long size = 0;
        boolean dir = false;
        boolean inItems = false;
        StringBuilder tail = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) {
                tail.append(line).append('\n');
                if (tail.length() > 4000) {
                    tail.delete(0, tail.length() - 4000);
                }
                if (!inItems) {
                    if (line.startsWith("----------")) {
                        inItems = true;
                    }
                    continue;
                }
                if (line.startsWith("Path = ")) {
                    if (path != null) {
                        out.add(new ArchiveEngine.Entry(path, size, dir));
                    }
                    path = line.substring(7);
                    size = 0;
                    dir = false;
                } else if (line.startsWith("Size = ")) {
                    try {
                        size = Long.parseLong(line.substring(7).trim());
                    } catch (Throwable ignored) {
                    }
                } else if (line.startsWith("Folder = ")) {
                    dir = line.substring(9).trim().equals("+");
                }
            }
        }
        if (path != null) {
            out.add(new ArchiveEngine.Entry(path, size, dir));
        }
        int code = p.waitFor();
        if (code != 0 && out.isEmpty()) {
            throw new IllegalStateException("7zz list failed, code=" + code + ": "
                    + tailSnippet(tail));
        }
        return out;
    }

    /**
     * Extract everything. Returns the number of entries written (reported by 7-Zip).
     */
    public static int extract(File archive, File dest, String password,
                              ArchiveEngine.Overwrite ow, ArchiveEngine.Progress cb)
            throws Exception {
        return extract(archive, dest, password, ow, null, cb);
    }

    /**
     * @param only null for everything, otherwise entry names handed to 7-Zip as
     *             file filters so only that subtree is unpacked
     */
    public static int extract(File archive, File dest, String password,
                              ArchiveEngine.Overwrite ow, java.util.Collection<String> only,
                              ArchiveEngine.Progress cb) throws Exception {
        File bin = binary();
        if (bin == null) {
            throw new IllegalStateException("native 7-Zip unavailable");
        }
        if (!dest.exists() && !dest.mkdirs() && !dest.isDirectory()) {
            throw new IllegalStateException("cannot create " + dest);
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(bin.getAbsolutePath());
        cmd.add("x");
        cmd.add("-y");
        if (ow == ArchiveEngine.Overwrite.OVERWRITE) {
            cmd.add("-aoa");
        } else {
            cmd.add("-aos");
        }
        cmd.add("-bsp1");
        cmd.add("-bso1");
        cmd.add("-bb1");
        cmd.add("-sccUTF-8");
        cmd.add("-w" + tmpDir().getAbsolutePath());
        cmd.add("-p" + (password == null ? "" : password));
        cmd.add("-o" + dest.getAbsolutePath());
        cmd.add("--");
        cmd.add(archive.getAbsolutePath());
        if (only != null) {
            cmd.addAll(only);
        }

        com.zfile.app.App.diag("7z: " + logCmd(cmd));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        int lastPct = -1;
        int extracted = 0;
        String lastName = "";
        StringBuilder tail = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) {
                tail.append(line).append('\n');
                if (tail.length() > 20000) {
                    tail.delete(0, tail.length() - 20000);
                }
                if (line.startsWith("- ")) {
                    extracted++;
                    lastName = line.substring(2).trim();
                    continue;
                }
                int pct = parsePercent(line);
                if (pct >= 0 && pct != lastPct) {
                    lastPct = pct;
                    if (cb != null) {
                        cb.onProgress(pct, lastName);
                    }
                } else if (!line.trim().isEmpty() && !line.contains("%")) {
                    lastName = line.trim();
                }
            }
        }
        int code = p.waitFor();
        if (cb != null) {
            cb.onProgress(100, "");
        }
        if (code != 0) {
            throw new IllegalStateException("7zz exit " + code + ": " + tailSnippet(tail));
        }
        return extracted;
    }


    /**
     * Test archive integrity via {@code 7z t}. Throws on error or wrong password.
     */
    public static String test(File archive, String password, ArchiveEngine.Progress cb)
            throws Exception {
        File bin = binary();
        if (bin == null) {
            throw new IllegalStateException("native 7-Zip unavailable");
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(bin.getAbsolutePath());
        cmd.add("t");
        cmd.add("-y");
        cmd.add("-bsp1");
        cmd.add("-bso1");
        cmd.add("-sccUTF-8");
        cmd.add("-w" + tmpDir().getAbsolutePath());
        cmd.add("-p" + (password == null ? "" : password));
        cmd.add("--");
        cmd.add(archive.getAbsolutePath());

        com.zfile.app.App.diag("7z: " + logCmd(cmd));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        int lastPct = -1;
        StringBuilder tail = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) {
                tail.append(line).append('\n');
                if (tail.length() > 20000) {
                    tail.delete(0, tail.length() - 20000);
                }
                int pct = parsePercent(line);
                if (pct >= 0 && pct != lastPct) {
                    lastPct = pct;
                    if (cb != null) {
                        cb.onProgress(pct, archive.getName());
                    }
                }
            }
        }
        int code = p.waitFor();
        if (cb != null) {
            cb.onProgress(100, "");
        }
        if (code != 0) {
            throw new IllegalStateException("7zz test exit " + code + ": " + tailSnippet(tail));
        }
        String text = tail.toString();
        if (text.contains("Everything is Ok")) {
            return "Everything is Ok";
        }
        return tailSnippet(tail);
    }

    /**
     * Create an archive with the native engine.
     *
     * @param format one of 7z, zip, tar, gz, bz2, xz
     * @param level  0 (store) .. 9 (ultra)
     */
    public static void compress(java.util.List<File> src, File out, String format, int level,
                                String password, boolean encryptNames,
                                ArchiveEngine.Progress cb) throws Exception {
        File bin = binary();
        if (bin == null) {
            throw new IllegalStateException("native 7-Zip unavailable");
        }
        if (src.isEmpty()) {
            throw new IllegalStateException("nothing to compress");
        }
        java.util.List<String> cmd = new java.util.ArrayList<>();
        cmd.add(bin.getAbsolutePath());
        cmd.add("a");
        cmd.add("-t" + format);
        if (level >= 0) {
            cmd.add("-mx=" + level);
            if ("7z".equals(format)) {
                cmd.add(com.zfile.app.Prefs.getBool(com.zfile.app.Prefs.KEY_7Z_SOLID, true)
                        ? "-ms=on" : "-ms=off");
                int dict = com.zfile.app.Prefs.getInt(com.zfile.app.Prefs.KEY_7Z_DICT, 0);
                if (dict > 0) {
                    cmd.add("-md=" + dict + "m");
                }
            }
        }
        int threads = com.zfile.app.Prefs.getInt(com.zfile.app.Prefs.KEY_7Z_THREADS, 0);
        if (threads > 0) {
            cmd.add("-mmt=" + threads);
        }
        if (password != null && !password.isEmpty()) {
            cmd.add("-p" + password);
            if (encryptNames && "7z".equals(format)) {
                cmd.add("-mhe=on");
            }
        }
        cmd.add("-y");
        cmd.add("-bsp1");
        cmd.add("-bso1");
        cmd.add("-bb1");
        cmd.add("-sccUTF-8");
        cmd.add("-w" + tmpDir().getAbsolutePath());
        cmd.add("--");
        cmd.add(out.getAbsolutePath());
        for (File f : src) {
            cmd.add(f.getAbsolutePath());
        }
        com.zfile.app.App.diag("7z: " + logCmd(cmd));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        StringBuilder tail = new StringBuilder();
        int lastPct = -1;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) {
                tail.append(line).append('\n');
                if (tail.length() > 20000) {
                    tail.delete(0, tail.length() - 20000);
                }
                int pct = parsePercent(line);
                if (pct >= 0 && pct != lastPct) {
                    lastPct = pct;
                    if (cb != null) {
                        cb.onProgress(pct, out.getName());
                    }
                }
            }
        }
        int code = p.waitFor();
        if (cb != null) {
            cb.onProgress(100, "");
        }
        if (code != 0) {
            throw new IllegalStateException("7zz compress exit " + code + ": " + tailSnippet(tail));
        }
    }

    private static String tailSnippet(StringBuilder tail) {
        String s = tail.toString().trim();
        if (s.length() <= 400) {
            return s;
        }
        return s.substring(s.length() - 400);
    }

    private static int parsePercent(String line) {
        int i = line.indexOf('%');
        if (i <= 0) {
            return -1;
        }
        int start = i - 1;
        while (start >= 0 && Character.isDigit(line.charAt(start))) {
            start--;
        }
        String num = line.substring(start + 1, i).trim();
        if (num.isEmpty() || num.length() > 3) {
            return -1;
        }
        try {
            return Integer.parseInt(num);
        } catch (Throwable t) {
            return -1;
        }
    }
}
