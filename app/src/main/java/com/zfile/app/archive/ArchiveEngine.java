package com.zfile.app.archive;

import com.zfile.app.App;

import org.apache.commons.compress.archivers.ArchiveEntry;
import org.apache.commons.compress.archivers.ArchiveInputStream;
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream;
import org.apache.commons.compress.archivers.cpio.CpioArchiveInputStream;
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.compress.compressors.lz4.FramedLZ4CompressorInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Multi-format archive engine.
 *
 * <p>Read: zip (incl. AES), 7z (incl. AES), rar, tar, tar.gz/bz2/xz/lz4/zst,
 * gz, bz2, xz, lz4, zst, ar/deb, cpio.
 * Write: zip, 7z.
 */
public final class ArchiveEngine {

    public interface Progress {
        void onProgress(int percent, String name);
    }

    public enum Overwrite {
        SKIP, OVERWRITE
    }

    public enum Kind {
        ZIP, SEVENZ, TAR, TGZ, TBZ2, TXZ, TLZ4, TZST,
        GZ, BZ2, XZ, LZ4, ZST, RAR, AR, CPIO, UNKNOWN
    }

    public static final class Entry {
        public final String name;
        public final long size;
        public final boolean dir;

        public Entry(String name, long size, boolean dir) {
            this.name = name;
            this.size = size;
            this.dir = dir;
        }
    }

    private ArchiveEngine() {
    }

    // ------------------------------------------------------------- detection

    public static Kind detect(String fileName) {
        String n = fileName.toLowerCase(Locale.ROOT);
        if (n.endsWith(".zip") || n.endsWith(".jar") || n.endsWith(".apk")
                || n.endsWith(".epub") || n.endsWith(".xpi")) {
            return Kind.ZIP;
        }
        if (n.endsWith(".7z")) {
            return Kind.SEVENZ;
        }
        if (n.endsWith(".rar")) {
            return Kind.RAR;
        }
        if (n.endsWith(".tar.gz") || n.endsWith(".tgz")) {
            return Kind.TGZ;
        }
        if (n.endsWith(".tar.bz2") || n.endsWith(".tbz2") || n.endsWith(".tbz")) {
            return Kind.TBZ2;
        }
        if (n.endsWith(".tar.xz") || n.endsWith(".txz")) {
            return Kind.TXZ;
        }
        if (n.endsWith(".tar.lz4") || n.endsWith(".tlz4")) {
            return Kind.TLZ4;
        }
        if (n.endsWith(".tar.zst") || n.endsWith(".tar.zstd") || n.endsWith(".tzst")) {
            return Kind.TZST;
        }
        if (n.endsWith(".tar")) {
            return Kind.TAR;
        }
        if (n.endsWith(".gz")) {
            return Kind.GZ;
        }
        if (n.endsWith(".bz2")) {
            return Kind.BZ2;
        }
        if (n.endsWith(".xz")) {
            return Kind.XZ;
        }
        if (n.endsWith(".zst") || n.endsWith(".zstd")) {
            return Kind.ZST;
        }
        if (n.endsWith(".lz4")) {
            return Kind.LZ4;
        }
        if (n.endsWith(".ar") || n.endsWith(".deb")) {
            return Kind.AR;
        }
        if (n.endsWith(".cpio")) {
            return Kind.CPIO;
        }
        return Kind.UNKNOWN;
    }

    public static boolean isArchive(String fileName) {
        return detect(fileName) != Kind.UNKNOWN;
    }

    private static final java.util.regex.Pattern VOLUME_SUFFIX = java.util.regex.Pattern.compile(
            "(?i)^(.*?)(\\.part\\d+|\\.r\\d{2,3}|\\.z\\d{2}|\\.\\d{3})$");

    /** "x.part1.rar" -> "x", "x.r00" -> "x", "x.001" -> "x". */
    public static String stripVolume(String fileName) {
        String base = fileName;
        if (base.toLowerCase(java.util.Locale.ROOT).endsWith(".rar")) {
            base = base.substring(0, base.length() - 4);
        }
        java.util.regex.Matcher m = VOLUME_SUFFIX.matcher(base);
        if (m.matches()) {
            base = m.group(1);
        }
        return base;
    }

    /** Sum of all sibling volumes of a multi-part archive (falls back to this file). */
    public static long totalVolumeSize(File archive) {
        try {
            String name = archive.getName();
            String base = stripVolume(name);
            File dir = archive.getParentFile();
            if (dir == null || base.equals(name)) {
                return archive.length();
            }
            File[] kids = dir.listFiles();
            if (kids == null) {
                return archive.length();
            }
            String lower = base.toLowerCase(java.util.Locale.ROOT);
            long total = 0;
            for (File f : kids) {
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (n.startsWith(lower) && n.length() > lower.length() && n.endsWith(".rar")) {
                    total += f.length();
                }
            }
            return total > 0 ? total : archive.length();
        } catch (Throwable t) {
            return archive.length();
        }
    }

    /** Suggested folder name when extracting "into a subfolder". */
    public static String baseName(String fileName) {
        String n = stripVolume(fileName);
        for (String ext : new String[]{".tar.zst", ".tar.zstd", ".tar.gz", ".tar.bz2",
                ".tar.xz", ".tar.lz4", ".tbz2", ".tbz", ".tgz", ".txz", ".tlz4", ".tzst",
                ".zip", ".7z", ".rar", ".tar", ".gz", ".bz2", ".xz", ".zst", ".zstd",
                ".lz4", ".ar", ".cpio", ".jar", ".apk"}) {
            if (n.toLowerCase(Locale.ROOT).endsWith(ext)) {
                return n.substring(0, n.length() - ext.length());
            }
        }
        return n;
    }

    // ---------------------------------------------------------------- listing

    public static List<Entry> list(File archive) throws Exception {
        return list(archive, null);
    }

    public static boolean isPasswordError(Throwable t) {
        String msg = t == null ? null : t.getMessage();
        if (msg == null) {
            return false;
        }
        String m = msg.toLowerCase(Locale.ROOT);
        return m.contains("wrong password") || m.contains("can not open encrypted")
                || m.contains("encrypted archive");
    }

    private static boolean isStreamingKind(Kind kind) {
        switch (kind) {
            case TAR:
            case TGZ:
            case TBZ2:
            case TXZ:
            case TLZ4:
            case TZST:
            case GZ:
            case BZ2:
            case XZ:
            case ZST:
            case LZ4:
            case AR:
            case CPIO:
                return true;
            default:
                return false;
        }
    }

    public static List<Entry> list(File archive, String password) throws Exception {
        Kind kind = detect(archive.getName());
        List<Entry> out = new ArrayList<>();
        switch (kind) {
            case SEVENZ: {
                if (Native7z.available()) {
                    try {
                        out.addAll(Native7z.list(archive, password));
                        break;
                    } catch (Exception e) {
                        if (isPasswordError(e)) {
                            throw e;
                        }
                        App.diag("native7z list failed, falling back: " + e);
                    }
                }
                try (SevenZFile sz = open7z(archive, password)) {
                    SevenZArchiveEntry e;
                    while ((e = sz.getNextEntry()) != null) {
                        out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
                    }
                }
                break;
            }
            case RAR: {
                if (Native7z.available()) {
                    try {
                        out.addAll(Native7z.list(archive, password));
                        break;
                    } catch (Exception e) {
                        if (isPasswordError(e)) {
                            throw e;
                        }
                        App.diag("native7z rar list failed, falling back: " + e);
                    }
                }
                com.github.junrar.Archive a = openRar(archive);
                try {
                    for (com.github.junrar.rarfile.FileHeader fh : a.getFileHeaders()) {
                        out.add(new Entry(fh.getFileName(), fh.getFullUnpackSize(),
                                fh.isDirectory()));
                    }
                } finally {
                    a.close();
                }
                break;
            }
            case ZIP: {
                try (ZipFile zf = openZip(archive)) {
                    Enumeration<ZipArchiveEntry> en = zf.getEntries();
                    while (en.hasMoreElements()) {
                        ZipArchiveEntry e = en.nextElement();
                        out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
                    }
                }
                break;
            }
            case GZ:
            case BZ2:
            case XZ:
            case ZST:
            case LZ4: {
                out.add(new Entry(baseName(archive.getName()), archive.length(), false));
                break;
            }
            default: {
                try (ArchiveInputStream<? extends ArchiveEntry> in = open(archive, kind)) {
                    ArchiveEntry e;
                    while ((e = in.getNextEntry()) != null) {
                        out.add(new Entry(e.getName(), e.getSize(), e.isDirectory()));
                    }
                }
            }
        }
        return out;
    }

    private static ZipFile openZip(File f) throws IOException {
        return ZipFile.builder().setFile(f).get();
    }

    private static SevenZFile open7z(File f, String password) throws IOException {
        char[] pw = (password == null || password.isEmpty()) ? null : password.toCharArray();
        return new SevenZFile(f, pw);
    }

    private static com.github.junrar.Archive openRar(File f) throws Exception {
        return new com.github.junrar.Archive(f, (com.github.junrar.UnrarCallback) null);
    }

    // ------------------------------------------------------------- extraction

    public static int extract(File archive, File destDir, Overwrite ow, Progress cb)
            throws Exception {
        return extract(archive, destDir, ow, null, null, cb);
    }

    /**
     * @param password null/empty for none
     * @param only     null for everything, otherwise exact entry names; a directory
     *                 entry pulls in its whole subtree
     */
    public static int extract(File archive, File destDir, Overwrite ow, String password,
                              Set<String> only, Progress cb) throws Exception {
        Kind kind = detect(archive.getName());
        if (!destDir.exists() && !destDir.mkdirs() && !destDir.isDirectory()) {
            throw new IOException("cannot create " + destDir);
        }
        long expected = 0;
        if (isStreamingKind(kind)) {
            expected = archive.length();
        } else {
            try {
                for (Entry e : list(archive, password)) {
                    if (!e.dir && selected(only, e.name)) {
                        expected += Math.max(0, e.size);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        final long total = Math.max(1, expected);

        int written;
        switch (kind) {
            case SEVENZ:
            case RAR:
                if (Native7z.available()) {
                    try {
                        written = Native7z.extract(archive, destDir, password, ow, only, cb);
                        break;
                    } catch (Exception e) {
                        if (isPasswordError(e)) {
                            throw e;
                        }
                        App.diag("native7z extract failed, falling back: " + e);
                    }
                }
                written = (kind == Kind.SEVENZ)
                        ? extractSevenZ(archive, destDir, ow, password, only, cb, total)
                        : extractRar(archive, destDir, ow, only, cb, total);
                break;
            case ZIP:
                written = (password != null && !password.isEmpty())
                        ? extractZip4j(archive, destDir, ow, password, only, cb, total)
                        : extractZip(archive, destDir, ow, only, cb, total);
                break;
            case GZ:
            case BZ2:
            case XZ:
            case ZST:
            case LZ4:
                written = extractSingleStream(archive, kind, destDir, ow, cb, total);
                break;
            case UNKNOWN:
                if (Native7z.available()) {
                    written = Native7z.extract(archive, destDir, password, ow, only, cb);
                    break;
                }
                throw new IOException("unsupported archive");
            default:
                written = extractStream(archive, kind, destDir, ow, only, cb, total);
                break;
        }
        if (cb != null) {
            cb.onProgress(100, "");
        }
        return written;
    }

    static boolean selected(Set<String> only, String name) {
        if (only == null) {
            return true;
        }
        if (only.contains(name)) {
            return true;
        }
        for (String s : only) {
            String prefix = s.endsWith("/") ? s : s + "/";
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static ArchiveInputStream<? extends ArchiveEntry> open(File f, Kind kind)
            throws Exception {
        BufferedInputStream bis = new BufferedInputStream(new FileInputStream(f), 64 * 1024);
        switch (kind) {
            case TAR:
                return new TarArchiveInputStream(bis);
            case TGZ:
                return new TarArchiveInputStream(new GzipCompressorInputStream(bis));
            case TBZ2:
                return new TarArchiveInputStream(new BZip2CompressorInputStream(bis));
            case TXZ:
                return new TarArchiveInputStream(new XZCompressorInputStream(bis));
            case TLZ4:
                return new TarArchiveInputStream(new FramedLZ4CompressorInputStream(bis));
            case TZST:
                return new TarArchiveInputStream(
                        new io.airlift.compress.zstd.ZstdInputStream(bis));
            case AR:
                return new ArArchiveInputStream(bis);
            case CPIO:
                return new CpioArchiveInputStream(bis);
            default:
                throw new IOException("unsupported " + kind);
        }
    }

    private static File prepareOut(File destDir, String name, Overwrite ow) {
        File out = safeChild(destDir, name);
        if (out == null) {
            return null;
        }
        File parent = out.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        if (out.exists() && !out.isDirectory()) {
            if (ow == Overwrite.SKIP) {
                return null;
            }
            //noinspection ResultOfMethodCallIgnored
            out.delete();
        }
        return out;
    }

    private static int extractStream(File archive, Kind kind, File destDir, Overwrite ow,
                                     Set<String> only, Progress cb, long total) throws Exception {
        int files = 0;
        byte[] buf = new byte[64 * 1024];
        try (ArchiveInputStream<? extends ArchiveEntry> in = open(archive, kind)) {
            ArchiveEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (!selected(only, e.getName())) {
                    continue;
                }
                File out = safeChild(destDir, e.getName());
                if (out == null) {
                    continue;
                }
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                    continue;
                }
                out = prepareOut(destDir, e.getName(), ow);
                if (out == null) {
                    continue;
                }
                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        if (cb != null) {
                            cb.onProgress((int) Math.min(99, in.getBytesRead() * 100 / total),
                                    e.getName());
                        }
                    }
                }
                files++;
            }
        }
        return files;
    }

    private static int extractZip(File archive, File destDir, Overwrite ow,
                                  Set<String> only, Progress cb, long total) throws Exception {
        int files = 0;
        byte[] buf = new byte[64 * 1024];
        long done = 0;
        try (ZipFile zf = openZip(archive)) {
            Enumeration<ZipArchiveEntry> en = zf.getEntries();
            while (en.hasMoreElements()) {
                ZipArchiveEntry e = en.nextElement();
                if (!selected(only, e.getName())) {
                    continue;
                }
                File dir = safeChild(destDir, e.getName());
                if (dir == null) {
                    continue;
                }
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                    continue;
                }
                File out = prepareOut(destDir, e.getName(), ow);
                if (out == null) {
                    continue;
                }
                try (InputStream in = zf.getInputStream(e);
                     OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        done += n;
                        if (cb != null) {
                            cb.onProgress((int) Math.min(99, done * 100 / total), e.getName());
                        }
                    }
                }
                files++;
            }
        }
        return files;
    }

    private static int extractZip4j(File archive, File destDir, Overwrite ow, String password,
                                    Set<String> only, Progress cb, long total) throws Exception {
        int files = 0;
        byte[] buf = new byte[64 * 1024];
        long done = 0;
        try (net.lingala.zip4j.ZipFile zf = new net.lingala.zip4j.ZipFile(archive)) {
            zf.setPassword(password.toCharArray());
            for (net.lingala.zip4j.model.FileHeader h : zf.getFileHeaders()) {
                if (!selected(only, h.getFileName())) {
                    continue;
                }
                if (h.isDirectory()) {
                    File d = safeChild(destDir, h.getFileName());
                    if (d != null) {
                        d.mkdirs();
                    }
                    continue;
                }
                File out = prepareOut(destDir, h.getFileName(), ow);
                if (out == null) {
                    continue;
                }
                try (InputStream in = zf.getInputStream(h);
                     OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        done += n;
                        if (cb != null) {
                            cb.onProgress((int) Math.min(99, done * 100 / total), h.getFileName());
                        }
                    }
                }
                files++;
            }
        }
        return files;
    }

    private static int extractSevenZ(File archive, File destDir, Overwrite ow, String password,
                                     Set<String> only, Progress cb, long total) throws Exception {
        int files = 0;
        byte[] buf = new byte[64 * 1024];
        long done = 0;
        try (SevenZFile sz = open7z(archive, password)) {
            SevenZArchiveEntry e;
            while ((e = sz.getNextEntry()) != null) {
                if (!selected(only, e.getName())) {
                    continue;
                }
                File dir = safeChild(destDir, e.getName());
                if (dir == null) {
                    continue;
                }
                if (e.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                    continue;
                }
                File out = prepareOut(destDir, e.getName(), ow);
                if (out == null) {
                    continue;
                }
                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                    int n;
                    while ((n = sz.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        done += n;
                        if (cb != null) {
                            cb.onProgress((int) Math.min(99, done * 100 / total), e.getName());
                        }
                    }
                }
                files++;
            }
        }
        return files;
    }

    private static int extractRar(File archive, File destDir, Overwrite ow,
                                  Set<String> only, Progress cb, long total) throws Exception {
        int files = 0;
        byte[] buf = new byte[64 * 1024];
        long done = 0;
        com.github.junrar.Archive a = openRar(archive);
        try {
            for (com.github.junrar.rarfile.FileHeader fh : a.getFileHeaders()) {
                if (!selected(only, fh.getFileName())) {
                    continue;
                }
                File dir = safeChild(destDir, fh.getFileName());
                if (dir == null) {
                    continue;
                }
                if (fh.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                    continue;
                }
                File out = prepareOut(destDir, fh.getFileName(), ow);
                if (out == null) {
                    continue;
                }
                try (InputStream in = a.getInputStream(fh);
                     OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        done += n;
                        if (cb != null) {
                            cb.onProgress((int) Math.min(99, done * 100 / total),
                                    fh.getFileName());
                        }
                    }
                }
                files++;
            }
        } finally {
            a.close();
        }
        return files;
    }

    private static int extractSingleStream(File archive, Kind kind, File destDir,
                                           Overwrite ow, Progress cb, long total) throws Exception {
        String name = baseName(archive.getName());
        File out = prepareOut(destDir, name, ow);
        if (out == null) {
            return 0;
        }
        BufferedInputStream bis = new BufferedInputStream(new FileInputStream(archive), 64 * 1024);
        InputStream in;
        switch (kind) {
            case GZ:
                in = new GzipCompressorInputStream(bis);
                break;
            case BZ2:
                in = new BZip2CompressorInputStream(bis);
                break;
            case XZ:
                in = new XZCompressorInputStream(bis);
                break;
            case ZST:
                in = new io.airlift.compress.zstd.ZstdInputStream(bis);
                break;
            case LZ4:
                in = new FramedLZ4CompressorInputStream(bis);
                break;
            default:
                in = bis;
                break;
        }
        long done = 0;
        byte[] buf = new byte[64 * 1024];
        try (InputStream src = in;
             OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
            int n;
            while ((n = src.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                if (cb != null) {
                    cb.onProgress((int) Math.min(99, done * 100 / Math.max(1, total)), name);
                }
            }
        }
        return 1;
    }

    private static File safeChild(File destDir, String entryName) {
        try {
            String clean = entryName.replace('\\', '/');
            while (clean.startsWith("./")) {
                clean = clean.substring(2);
            }
            if (clean.startsWith("/")) {
                clean = clean.substring(1);
            }
            File out = new File(destDir, clean);
            String base = destDir.getCanonicalPath();
            String target = out.getCanonicalPath();
            if (!target.equals(base) && !target.startsWith(base + File.separator)) {
                App.diag("archive entry escapes destination: " + entryName);
                return null;
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Verifies archive integrity. Uses {@code 7z t} when available, with a Java drain fallback
     * for {@code zip} and {@code 7z}.
     */
    public static void test(File archive, String password, Progress cb) throws Exception {
        if (Native7z.available()) {
            Native7z.test(archive, password, cb);
            return;
        }
        Kind kind = detect(archive.getName());
        byte[] buf = new byte[64 * 1024];
        if (kind == Kind.ZIP) {
            if (password != null && !password.isEmpty()) {
                try (net.lingala.zip4j.ZipFile zf = new net.lingala.zip4j.ZipFile(archive)) {
                    zf.setPassword(password.toCharArray());
                    List<net.lingala.zip4j.model.FileHeader> headers = zf.getFileHeaders();
                    int total = Math.max(1, headers.size());
                    int idx = 0;
                    for (net.lingala.zip4j.model.FileHeader h : headers) {
                        idx++;
                        if (!h.isDirectory()) {
                            try (InputStream in = zf.getInputStream(h)) {
                                while (in.read(buf) > 0) {
                                    // drain to verify CRC/HMAC
                                }
                            }
                        }
                        if (cb != null) {
                            cb.onProgress((int) Math.min(99, idx * 100L / total), h.getFileName());
                        }
                    }
                }
            } else {
                try (ZipFile zf = openZip(archive)) {
                    Enumeration<ZipArchiveEntry> en = zf.getEntries();
                    int idx = 0;
                    while (en.hasMoreElements()) {
                        ZipArchiveEntry e = en.nextElement();
                        idx++;
                        if (!e.isDirectory()) {
                            try (InputStream in = zf.getInputStream(e)) {
                                while (in.read(buf) > 0) {
                                    // drain to verify CRC
                                }
                            }
                        }
                        if (cb != null) {
                            cb.onProgress(Math.min(99, idx), e.getName());
                        }
                    }
                }
            }
            if (cb != null) {
                cb.onProgress(100, "");
            }
            return;
        }
        if (kind == Kind.SEVENZ) {
            try (SevenZFile sz = open7z(archive, password)) {
                SevenZArchiveEntry e;
                int idx = 0;
                while ((e = sz.getNextEntry()) != null) {
                    idx++;
                    if (!e.isDirectory()) {
                        while (sz.read(buf) > 0) {
                            // drain to verify CRC
                        }
                    }
                    if (cb != null) {
                        cb.onProgress(Math.min(99, idx), e.getName());
                    }
                }
            }
            if (cb != null) {
                cb.onProgress(100, "");
            }
            return;
        }
        throw new IOException("integrity test needs the native engine");
    }

    // ------------------------------------------------------------ compression

    /** Unified entry point: native 7-Zip when present, Java zip/7z otherwise. */
    public static void createArchive(List<File> src, File out, String format, int level,
                                     String password, boolean encryptNames, Progress cb)
            throws Exception {
        if (Native7z.available()) {
            Native7z.compress(src, out, format, level, password, encryptNames, cb);
            return;
        }
        if ("7z".equals(format)) {
            create7z(src, out, cb);
        } else if ("zip".equals(format)) {
            createZip(src, out, cb);
        } else {
            throw new IOException("format " + format + " needs the native engine");
        }
    }
    public static void createZip(List<File> src, File out, Progress cb) throws Exception {
        long total = 0;
        for (File f : src) {
            total += size(f);
        }
        final long t = Math.max(1, total);
        long[] done = {0};
        try (ZipArchiveOutputStream zos =
                     new ZipArchiveOutputStream(new BufferedOutputStream(
                             new FileOutputStream(out), 64 * 1024))) {
            zos.setEncoding("UTF-8");
            for (File f : src) {
                addToZip(f, f.getName(), zos, done, t, cb);
            }
        }
    }

    private static void addToZip(File f, String entryName, ZipArchiveOutputStream zos,
                                 long[] done, long total, Progress cb) throws IOException {
        byte[] buf = new byte[64 * 1024];
        if (f.isDirectory()) {
            ZipArchiveEntry de = new ZipArchiveEntry(entryName + "/");
            zos.putArchiveEntry(de);
            zos.closeArchiveEntry();
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    addToZip(k, entryName + "/" + k.getName(), zos, done, total, cb);
                }
            }
            return;
        }
        ZipArchiveEntry ze = new ZipArchiveEntry(entryName);
        zos.putArchiveEntry(ze);
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
            int n;
            while ((n = in.read(buf)) > 0) {
                zos.write(buf, 0, n);
                done[0] += n;
                if (cb != null) {
                    cb.onProgress((int) Math.min(99, done[0] * 100 / total), entryName);
                }
            }
        }
        zos.closeArchiveEntry();
    }

    public static void create7z(List<File> src, File out, Progress cb) throws Exception {
        long total = 0;
        for (File f : src) {
            total += size(f);
        }
        final long t = Math.max(1, total);
        long[] done = {0};
        try (SevenZOutputFile sz = new SevenZOutputFile(out)) {
            for (File f : src) {
                addTo7z(f, f.getName(), sz, done, t, cb);
            }
        }
    }

    private static void addTo7z(File f, String entryName, SevenZOutputFile sz,
                                long[] done, long total, Progress cb) throws IOException {
        byte[] buf = new byte[64 * 1024];
        if (f.isDirectory()) {
            SevenZArchiveEntry de = new SevenZArchiveEntry();
            de.setName(entryName + "/");
            de.setDirectory(true);
            sz.putArchiveEntry(de);
            sz.closeArchiveEntry();
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    addTo7z(k, entryName + "/" + k.getName(), sz, done, total, cb);
                }
            }
            return;
        }
        SevenZArchiveEntry ze = new SevenZArchiveEntry();
        ze.setName(entryName);
        ze.setSize(f.length());
        ze.setLastModifiedDate(new java.util.Date(f.lastModified()));
        sz.putArchiveEntry(ze);
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
            int n;
            while ((n = in.read(buf)) > 0) {
                sz.write(buf, 0, n);
                done[0] += n;
                if (cb != null) {
                    cb.onProgress((int) Math.min(99, done[0] * 100 / total), entryName);
                }
            }
        }
        sz.closeArchiveEntry();
    }

    private static long size(File f) {
        if (f.isFile()) {
            return f.length();
        }
        long s = 0;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                s += size(k);
            }
        }
        return s;
    }
}
