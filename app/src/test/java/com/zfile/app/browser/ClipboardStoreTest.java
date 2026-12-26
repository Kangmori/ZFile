package com.zfile.app.browser;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ClipboardStoreTest {

    @Test
    public void copyAppendsDeduplicatedAndTracksCounts() {
        Set<String> dirs = new HashSet<>(Collections.singletonList("/dir"));
        ClipboardStore store = new ClipboardStore(dirs::contains);

        assertEquals(2, store.add(Arrays.asList("/a.txt", "/dir", "/a.txt"), false));
        assertFalse(store.isCut());
        assertEquals(2, store.size());
        assertEquals(1, store.fileCount());
        assertEquals(1, store.dirCount());

        assertEquals(1, store.add(Arrays.asList("/dir", "/b.txt"), false));
        assertEquals(3, store.size());
        assertEquals(2, store.fileCount());
        assertEquals(1, store.dirCount());
    }

    @Test
    public void switchingBetweenCopyAndCutResetsBatchAndClearsCutWhenEmpty() {
        ClipboardStore store = new ClipboardStore(p -> p.endsWith("/"));

        store.add(Arrays.asList("/one.txt", "/sub/"), true);
        assertTrue(store.isCut());
        assertEquals(1, store.fileCount());
        assertEquals(1, store.dirCount());

        // copy after cut starts fresh instead of cancelling moves silently
        assertEquals(1, store.add(Collections.singletonList("/two.txt"), false));
        assertFalse(store.isCut());
        assertEquals(Collections.singletonList("/two.txt"), store.paths());

        store.add(Collections.singletonList("/x.txt"), true);
        assertTrue(store.isCut());
        assertTrue(store.remove("/x.txt"));
        assertTrue(store.isEmpty());
        assertFalse(store.isCut());
        assertEquals(0, store.fileCount());
    }
}
