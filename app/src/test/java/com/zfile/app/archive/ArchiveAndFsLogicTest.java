package com.zfile.app.archive;

import com.zfile.app.fs.Fs;

import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ArchiveAndFsLogicTest {

    @Test
    public void detectsArchiveKindsAndBaseNames() {
        assertEquals(ArchiveEngine.Kind.ZIP, ArchiveEngine.detect("app.zip"));
        assertEquals(ArchiveEngine.Kind.SEVENZ, ArchiveEngine.detect("data.7Z"));
        assertEquals(ArchiveEngine.Kind.TGZ, ArchiveEngine.detect("src.tar.gz"));
        assertEquals(ArchiveEngine.Kind.TXZ, ArchiveEngine.detect("src.txz"));
        assertEquals(ArchiveEngine.Kind.RAR, ArchiveEngine.detect("a.part1.rar"));
        assertEquals(ArchiveEngine.Kind.UNKNOWN, ArchiveEngine.detect("photo.jpg"));

        assertEquals("src", ArchiveEngine.baseName("src.tar.gz"));
        assertEquals("archive", ArchiveEngine.baseName("archive.part1.rar"));
        assertEquals("notes", ArchiveEngine.stripVolume("notes.part2.rar"));
    }

    @Test
    public void selectedHandlesDirectoryPrefixesWithOrWithoutTrailingSlash() {
        Set<String> only = new HashSet<>(Arrays.asList("dir", "other/"));
        assertTrue(ArchiveEngine.selected(only, "dir"));
        assertTrue(ArchiveEngine.selected(only, "dir/sub/file.txt"));
        assertTrue(ArchiveEngine.selected(only, "other/item.bin"));
        assertFalse(ArchiveEngine.selected(only, "dir2/file.txt"));
        assertTrue(ArchiveEngine.selected(null, "anything.txt"));
        assertFalse(ArchiveEngine.selected(Collections.singleton("a/b"), "a/bc"));
    }

    @Test
    public void sameOrDescendantBlocksSelfAndChildTargets() {
        File root = new File("/tmp/zfile-test-dir");
        File same = new File("/tmp/zfile-test-dir");
        File child = new File("/tmp/zfile-test-dir/sub");
        File sibling = new File("/tmp/zfile-test-dir2");
        assertTrue(Fs.isSameOrDescendant(root, same));
        assertTrue(Fs.isSameOrDescendant(root, child));
        assertFalse(Fs.isSameOrDescendant(root, sibling));
    }
}
