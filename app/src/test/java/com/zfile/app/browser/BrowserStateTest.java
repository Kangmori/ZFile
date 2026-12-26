package com.zfile.app.browser;

import com.zfile.app.FileItem;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class BrowserStateTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void transitionsKeepModeConsistentAndBumpSeq() {
        BrowserState s = new BrowserState();
        assertTrue(s.isHome());
        int seq0 = s.currentSeq();

        int seq1 = s.enterBucket("image");
        assertTrue(seq1 > seq0);
        assertTrue(s.isBucket());
        assertFalse(s.isHome());
        assertFalse(s.isDir());
        assertEquals("image", s.bucketKind());
        assertNull(s.dirPath());
        assertFalse(s.isCurrentSeq(seq0));
        assertTrue(s.isCurrentSeq(seq1));

        int seq2 = s.enterDir("/storage/emulated/0/Download");
        assertTrue(seq2 > seq1);
        assertTrue(s.isDir());
        assertNull(s.bucketKind());
        assertEquals("/storage/emulated/0/Download", s.dirPath());

        int seq3 = s.enterHome();
        assertTrue(seq3 > seq2);
        assertTrue(s.isHome());
        assertNull(s.bucketKind());
        assertNull(s.dirPath());
    }

    @Test
    public void consumePendingRevealClearsOnceRead() {
        BrowserState s = new BrowserState();
        assertNull(s.consumePendingReveal());
        s.setPendingReveal("/a/b.txt");
        assertEquals("/a/b.txt", s.consumePendingReveal());
        assertNull(s.consumePendingReveal());
    }

    @Test
    public void isEntryDetectsBucketsAndIconGates() {
        FileItem bucket = new FileItem("media:/music", "Music", true, 0, 0, false, 0);
        FileItem gate = new FileItem("/", "Root", true, 0, 0, false, 42);
        FileItem normal = new FileItem("/sdcard/a.txt", "a.txt", false, 10, 0, false, 0);
        assertTrue(BrowserState.isEntry(bucket));
        assertTrue(BrowserState.isEntry(gate));
        assertFalse(BrowserState.isEntry(normal));
    }

    @Test
    public void extensionOfHandlesEdgeCases() {
        assertEquals("TXT", BrowserState.extensionOf("notes.txt"));
        assertEquals("TAR", BrowserState.extensionOf("a.b.tar"));
        assertEquals("MARK", BrowserState.extensionOf("doc.markdown"));
        assertEquals("?", BrowserState.extensionOf("Makefile"));
        assertEquals("?", BrowserState.extensionOf(".gitignore"));
        assertEquals("?", BrowserState.extensionOf("trail."));
        assertEquals("?", BrowserState.extensionOf(null));
    }

    @Test
    public void sortItemsOrdersDirsFirstAndByType() {
        FileItem d = new FileItem("/z", "zdir", true, 0, 100, false);
        FileItem b = new FileItem("/b.zip", "b.zip", false, 50, 200, false);
        FileItem a = new FileItem("/a.txt", "a.txt", false, 200, 300, false);
        FileItem c = new FileItem("/c.apk", "c.apk", false, 10, 400, false);
        List<FileItem> list = Arrays.asList(a, b, c, d);

        BrowserState.sortItems(list, 0, false, true);
        assertEquals("zdir", list.get(0).name);
        assertEquals("a.txt", list.get(1).name);

        BrowserState.sortItems(list, 1, true, true);
        assertEquals("zdir", list.get(0).name);
        assertEquals("a.txt", list.get(1).name);
        assertEquals("c.apk", list.get(3).name);

        BrowserState.sortItems(list, 3, false, true);
        assertEquals("zdir", list.get(0).name);
        assertEquals("c.apk", list.get(1).name);
        assertEquals("a.txt", list.get(2).name);
        assertEquals("b.zip", list.get(3).name);
    }

    @Test
    public void uniqueFileAppendsIncrementingCounter() throws Exception {
        File dir = tmp.newFolder();
        File f1 = BrowserState.uniqueFile(dir, "backup", "zip");
        assertEquals("backup.zip", f1.getName());
        assertTrue(f1.createNewFile());

        File f2 = BrowserState.uniqueFile(dir, "backup", ".zip");
        assertEquals("backup (2).zip", f2.getName());
        assertTrue(f2.createNewFile());

        File f3 = BrowserState.uniqueFile(dir, "backup", "zip");
        assertEquals("backup (3).zip", f3.getName());
    }

    @Test
    public void normalizeNewFileNamePreservesExtensionsAndDotfiles() {
        assertEquals("", BrowserState.normalizeNewFileName(null));
        assertEquals("", BrowserState.normalizeNewFileName("   "));
        assertEquals("notes.txt", BrowserState.normalizeNewFileName("notes"));
        assertEquals("config.json", BrowserState.normalizeNewFileName(" config.json "));
        assertEquals("init.sh", BrowserState.normalizeNewFileName("init.sh"));
        assertEquals(".nomedia", BrowserState.normalizeNewFileName(".nomedia"));
    }

    @Test
    public void renameSelectionEndKeepsExtensionsAndSelectsDirsInFull() {
        assertEquals(0, BrowserState.renameSelectionEnd(null, false));
        assertEquals(0, BrowserState.renameSelectionEnd("", false));
        assertEquals(5, BrowserState.renameSelectionEnd("photo.jpg", false));
        assertEquals(7, BrowserState.renameSelectionEnd("archive.tar.gz".substring(0, 11), false));
        assertEquals(11, BrowserState.renameSelectionEnd("archive.tar.gz", false));
        assertEquals(8, BrowserState.renameSelectionEnd(".nomedia", false));
        assertEquals(6, BrowserState.renameSelectionEnd("README", false));
        assertEquals(9, BrowserState.renameSelectionEnd("my.folder", true));
    }
}
