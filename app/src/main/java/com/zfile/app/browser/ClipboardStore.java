package com.zfile.app.browser;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * In-memory clipboard holding pending copy or cut paths.
 *
 * <p>Copy appends deduplicated entries (clearing any pending cut batch so moves are never
 * silently cancelled). Cut starts a fresh batch. Cached file/directory counts avoid touching
 * the filesystem on every UI status-bar tick.
 */
public final class ClipboardStore {

    interface DirProbe {
        boolean isDirectory(String path);
    }

    private final List<String> paths = new ArrayList<>();
    private final DirProbe dirProbe;
    private boolean cut;
    private int fileCount;
    private int dirCount;

    public ClipboardStore() {
        this(p -> new File(p).isDirectory());
    }

    ClipboardStore(DirProbe dirProbe) {
        this.dirProbe = dirProbe == null ? p -> new File(p).isDirectory() : dirProbe;
    }

    public List<String> paths() {
        return Collections.unmodifiableList(paths);
    }

    public boolean isCut() {
        return cut;
    }

    public boolean isEmpty() {
        return paths.isEmpty();
    }

    public int size() {
        return paths.size();
    }

    public int fileCount() {
        return fileCount;
    }

    public int dirCount() {
        return dirCount;
    }

    /**
     * Adds paths to the clipboard.
     *
     * @return number of newly added entries
     */
    public int add(Collection<String> incoming, boolean isCut) {
        if (incoming == null || incoming.isEmpty()) {
            return 0;
        }
        if (isCut) {
            paths.clear();
            cut = true;
        } else if (cut) {
            paths.clear();
            cut = false;
        }
        int added = 0;
        for (String p : incoming) {
            if (p == null || p.isEmpty() || paths.contains(p)) {
                continue;
            }
            paths.add(p);
            added++;
        }
        recalcCounts();
        return added;
    }

    public boolean remove(String path) {
        boolean removed = paths.remove(path);
        if (removed) {
            if (paths.isEmpty()) {
                cut = false;
            }
            recalcCounts();
        }
        return removed;
    }

    public boolean removeAll(Collection<String> toRemove) {
        if (toRemove == null || toRemove.isEmpty()) {
            return false;
        }
        boolean changed = paths.removeAll(toRemove);
        if (changed) {
            if (paths.isEmpty()) {
                cut = false;
            }
            recalcCounts();
        }
        return changed;
    }

    public void clear() {
        paths.clear();
        cut = false;
        fileCount = 0;
        dirCount = 0;
    }

    public void recalcCounts() {
        int files = 0;
        int dirs = 0;
        for (String p : paths) {
            if (dirProbe.isDirectory(p)) {
                dirs++;
            } else {
                files++;
            }
        }
        fileCount = files;
        dirCount = dirs;
    }
}
