package com.ncorti.kotlin.template.app

import org.junit.Assert.*
import org.junit.Test

class SortingRulesTest {
    @Test fun folderNames() {
        assertEquals("Work Notes", SortingRules.folderName("  Work   Notes  "))
        for (invalid in listOf("", "..", "a/b", "a\\b", "x|y", ".hidden", "a:b", "x".repeat(41))) {
            assertNull(invalid, SortingRules.folderName(invalid))
        }
        assertEquals(SortingRules.key("Work"), SortingRules.key("work"))
    }

    @Test fun numberedNames() {
        assertEquals("photo (2).png", SortingRules.numbered("photo.png", 2))
        assertEquals("photo (1)", SortingRules.numbered("photo", 1))
    }

    @Test fun imageCandidates() {
        assertTrue(SortingRules.isImage("s.png", "image/png"))
        assertTrue(SortingRules.isImage("s.JPG", ""))
        assertFalse(SortingRules.isImage("s.png", "vnd.android.document/directory"))
        assertFalse(SortingRules.isImage("notes.txt", "text/plain"))
    }
}
