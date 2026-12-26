package com.zfile.app.archive;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Hierarchical directory tree built over flat {@link ArchiveEngine.Entry} lists.
 *
 * <p>Synthesizes missing intermediate folder nodes, computes cumulative subtree sizes and
 * direct child counts for folders, and exposes sorted children for any directory prefix.
 */
public final class ArchiveTree {

    public static final class Node {
        public final String name;
        /** Normalized archive path; folders always end with {@code "/"}. */
        public final String path;
        public final boolean dir;
        public final long size;
        public final int childCount;

        Node(String name, String path, boolean dir, long size, int childCount) {
            this.name = name;
            this.path = path;
            this.dir = dir;
            this.size = size;
            this.childCount = childCount;
        }

        /** Filter path without trailing slash for 7-Zip and selective extraction. */
        public String filterPath() {
            if (dir && path.endsWith("/")) {
                return path.substring(0, path.length() - 1);
            }
            return path;
        }
    }

    public static final class Crumb {
        public final String label;
        public final String prefix;

        public Crumb(String label, String prefix) {
            this.label = label;
            this.prefix = prefix;
        }
    }

    private static final class MutableFolder {
        final String name;
        final String path;
        final Map<String, MutableFolder> folders = new LinkedHashMap<>();
        final Map<String, Node> files = new LinkedHashMap<>();
        long totalBytes;

        MutableFolder(String name, String path) {
            this.name = name;
            this.path = path;
        }

        int childCount() {
            return folders.size() + files.size();
        }
    }

    private final MutableFolder root = new MutableFolder("", "");
    private final int totalEntries;
    private int totalFiles;

    public ArchiveTree(List<ArchiveEngine.Entry> entries) {
        this.totalEntries = entries == null ? 0 : entries.size();
        if (entries != null) {
            for (ArchiveEngine.Entry e : entries) {
                if (e == null || e.name == null) {
                    continue;
                }
                insert(e);
            }
        }
        computeSizes(root);
    }

    private void insert(ArchiveEngine.Entry entry) {
        String clean = normalize(entry.name);
        if (clean.isEmpty()) {
            return;
        }
        boolean isDir = entry.dir || entry.name.endsWith("/") || entry.name.endsWith("\\");
        if (isDir && clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        if (clean.isEmpty()) {
            return;
        }
        String[] parts = clean.split("/");
        MutableFolder cur = root;
        StringBuilder prefix = new StringBuilder();
        int limit = isDir ? parts.length : parts.length - 1;
        for (int i = 0; i < limit; i++) {
            String seg = parts[i];
            if (seg.isEmpty()) {
                continue;
            }
            prefix.append(seg).append('/');
            MutableFolder next = cur.folders.get(seg);
            if (next == null) {
                next = new MutableFolder(seg, prefix.toString());
                cur.folders.put(seg, next);
            }
            cur = next;
        }
        if (!isDir) {
            String fileName = parts[parts.length - 1];
            if (!fileName.isEmpty()) {
                String fullPath = prefix + fileName;
                long sz = Math.max(0L, entry.size);
                cur.files.put(fileName, new Node(fileName, fullPath, false, sz, 0));
                totalFiles++;
            }
        }
    }

    private long computeSizes(MutableFolder folder) {
        long sum = 0L;
        for (Node file : folder.files.values()) {
            sum += file.size;
        }
        for (MutableFolder child : folder.folders.values()) {
            sum += computeSizes(child);
        }
        folder.totalBytes = sum;
        return sum;
    }

    public int totalEntries() {
        return totalEntries;
    }

    public int totalFiles() {
        return totalFiles;
    }

    /** Sorted direct children of {@code dirPrefix} (folders first, then files). */
    public List<Node> list(String dirPrefix) {
        MutableFolder folder = findFolder(dirPrefix);
        if (folder == null) {
            return Collections.emptyList();
        }
        List<Node> out = new ArrayList<>(folder.childCount());
        for (MutableFolder sub : folder.folders.values()) {
            out.add(new Node(sub.name, sub.path, true, sub.totalBytes, sub.childCount()));
        }
        out.addAll(folder.files.values());
        Collections.sort(out, (a, b) -> {
            if (a.dir != b.dir) {
                return a.dir ? -1 : 1;
            }
            return a.name.compareToIgnoreCase(b.name);
        });
        return out;
    }

    private MutableFolder findFolder(String dirPrefix) {
        String norm = normalizePrefix(dirPrefix);
        if (norm.isEmpty()) {
            return root;
        }
        String trimmed = norm.endsWith("/") ? norm.substring(0, norm.length() - 1) : norm;
        MutableFolder cur = root;
        for (String seg : trimmed.split("/")) {
            if (seg.isEmpty()) {
                continue;
            }
            cur = cur.folders.get(seg);
            if (cur == null) {
                return null;
            }
        }
        return cur;
    }

    public static String parentOf(String dirPrefix) {
        String norm = normalizePrefix(dirPrefix);
        if (norm.isEmpty()) {
            return "";
        }
        String trimmed = norm.endsWith("/") ? norm.substring(0, norm.length() - 1) : norm;
        int slash = trimmed.lastIndexOf('/');
        return slash < 0 ? "" : trimmed.substring(0, slash + 1);
    }

    public static List<Crumb> breadcrumbs(String rootLabel, String dirPrefix) {
        List<Crumb> out = new ArrayList<>();
        out.add(new Crumb(rootLabel, ""));
        String norm = normalizePrefix(dirPrefix);
        if (norm.isEmpty()) {
            return out;
        }
        String trimmed = norm.endsWith("/") ? norm.substring(0, norm.length() - 1) : norm;
        StringBuilder acc = new StringBuilder();
        for (String seg : trimmed.split("/")) {
            if (seg.isEmpty()) {
                continue;
            }
            acc.append(seg).append('/');
            out.add(new Crumb(seg, acc.toString()));
        }
        return out;
    }

    static String normalize(String raw) {
        String clean = raw.replace('\\', '/');
        while (clean.startsWith("./")) {
            clean = clean.substring(2);
        }
        while (clean.startsWith("/")) {
            clean = clean.substring(1);
        }
        return clean;
    }

    private static String normalizePrefix(String prefix) {
        if (prefix == null || prefix.isEmpty()) {
            return "";
        }
        String n = normalize(prefix);
        if (n.isEmpty()) {
            return "";
        }
        return n.endsWith("/") ? n : n + "/";
    }
}
