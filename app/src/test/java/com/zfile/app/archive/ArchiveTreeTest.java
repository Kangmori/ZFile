package com.zfile.app.archive;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ArchiveTreeTest {

    @Test
    public void buildsNestedTreeAndSynthesizesParents() {
        List<ArchiveEngine.Entry> entries = Arrays.asList(
                new ArchiveEngine.Entry("root.txt", 10, false),
                new ArchiveEngine.Entry("folder\\sub\\hello.txt", 25, false),
                new ArchiveEngine.Entry("./folder/readme.md", 15, false),
                new ArchiveEngine.Entry("empty/", 0, true)
        );
        ArchiveTree tree = new ArchiveTree(entries);
        assertEquals(4, tree.totalEntries());
        assertEquals(3, tree.totalFiles());

        List<ArchiveTree.Node> rootNodes = tree.list("");
        assertEquals(3, rootNodes.size());
        // folders first, alphabetical
        assertEquals("empty", rootNodes.get(0).name);
        assertTrue(rootNodes.get(0).dir);
        assertEquals(0, rootNodes.get(0).childCount);

        assertEquals("folder", rootNodes.get(1).name);
        assertTrue(rootNodes.get(1).dir);
        assertEquals(2, rootNodes.get(1).childCount);
        assertEquals(40L, rootNodes.get(1).size);
        assertEquals("folder", rootNodes.get(1).filterPath());

        assertEquals("root.txt", rootNodes.get(2).name);
        assertFalse(rootNodes.get(2).dir);
        assertEquals(10L, rootNodes.get(2).size);

        List<ArchiveTree.Node> folderNodes = tree.list("folder/");
        assertEquals(2, folderNodes.size());
        assertEquals("sub", folderNodes.get(0).name);
        assertEquals(25L, folderNodes.get(0).size);
        assertEquals("readme.md", folderNodes.get(1).name);
    }

    @Test
    public void parentAndBreadcrumbsNavigateCleanly() {
        assertEquals("", ArchiveTree.parentOf(""));
        assertEquals("", ArchiveTree.parentOf("folder/"));
        assertEquals("folder/", ArchiveTree.parentOf("folder/sub/"));

        List<ArchiveTree.Crumb> crumbs = ArchiveTree.breadcrumbs("demo.zip", "folder/sub/");
        assertEquals(3, crumbs.size());
        assertEquals("demo.zip", crumbs.get(0).label);
        assertEquals("", crumbs.get(0).prefix);
        assertEquals("folder", crumbs.get(1).label);
        assertEquals("folder/", crumbs.get(1).prefix);
        assertEquals("sub", crumbs.get(2).label);
        assertEquals("folder/sub/", crumbs.get(2).prefix);
    }
}
