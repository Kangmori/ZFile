package com.zfile.app.index;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FileIndexTokenTest {

    @Test
    public void cjkDetectionAndBigramsWork() {
        assertTrue(FileIndex.isCjk('课'));
        assertFalse(FileIndex.isCjk('A'));
        String tok = FileIndex.tokens("王子维课表.pdf");
        assertTrue(tok.contains("王子"));
        assertTrue(tok.contains("子维"));
        assertTrue(tok.contains("维课"));
        assertTrue(tok.contains("课表"));
    }

    @Test
    public void toMatchLowercasesAsciiOperatorsAndGeneratesCjkBigrams() {
        assertEquals("and* or* not*", FileIndex.toMatch("AND OR NOT"));
        assertEquals("report* \"课表\"", FileIndex.toMatch("Report 课表"));
        assertEquals("\"你好\" \"好世\" \"世界\"", FileIndex.toMatch("你好世界"));
        assertEquals("图*", FileIndex.toMatch("图"));
        assertEquals("", FileIndex.toMatch("   "));
    }
}
