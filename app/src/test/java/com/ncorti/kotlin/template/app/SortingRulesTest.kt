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

    @Test fun existingFoldersAreDirectSafeAndUnambiguous() {
        fun child(name: String, directory: Boolean = true) =
            SortingRules.FolderChild(name, directory)
        val children = listOf(child("Memes"), child("work"), child("Travel"),
            child("Screenshot.png", false), child(".hidden"), child("x".repeat(41)),
            child("Two  Spaces"), child("Case"), child("case"), child("Conflict"),
            child("CONFLICT", false))
        assertEquals(listOf("Memes", "Travel"),
            SortingRules.existingFolderCandidates(children, listOf("Work")))
        assertEquals(listOf("Memes", "Travel", "work"),
            SortingRules.existingFolderCandidates(children, emptyList()))
    }

    @Test fun importPreservesOrderAndIsIdempotent() {
        val original = listOf("Recipes", "Work")
        val selected = listOf("Memes", "work", "Travel", "MEMES", ".hidden", "a/b")
        val merged = SortingRules.appendExistingFolders(original, selected)
        assertEquals(listOf("Recipes", "Work", "Memes", "Travel"), merged)
        assertEquals(merged, SortingRules.appendExistingFolders(merged, selected))
        assertEquals(original, SortingRules.appendExistingFolders(original, emptyList()))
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
