package com.ncorti.kotlin.template.app

import org.junit.Assert.*
import org.junit.Test

class IndexedScreenshotRulesTest {
    private val authority = "com.android.externalstorage.documents"
    private val root = "primary:DCIM/Screenshots"
    private val path = "DCIM/Screenshots/"

    @Test fun primaryTreeMapsToExactRelativePath() {
        assertEquals(path, IndexedScreenshotRules.relativePath(authority, root))
        assertEquals("Pictures/Screenshots/", IndexedScreenshotRules.relativePath(authority, "primary:Pictures/Screenshots"))
        assertNull(IndexedScreenshotRules.relativePath("cloud.provider", root))
        assertNull(IndexedScreenshotRules.relativePath(authority, "1234-5678:DCIM/Screenshots"))
        assertNull(IndexedScreenshotRules.relativePath(authority, "primary:"))
        assertNull(IndexedScreenshotRules.relativePath(authority, "primary:DCIM/../Other"))
    }

    @Test fun onlyImmediateChildrenProduceDocumentIds() {
        assertEquals("$root/shot.png", IndexedScreenshotRules.documentId(root, path, path, "shot.png"))
        assertNull(IndexedScreenshotRules.documentId(root, path, "DCIM/Screenshots/Work/", "shot.png"))
        assertNull(IndexedScreenshotRules.documentId(root, path, "DCIM/Camera/", "shot.png"))
        assertNull(IndexedScreenshotRules.documentId(root, path, "DCIM/ScreenshotsOther/", "shot.png"))
        assertNull(IndexedScreenshotRules.documentId(root, path, null, "shot.png"))
        assertNull(IndexedScreenshotRules.documentId(root, path, path, "../shot.png"))
        assertNull(IndexedScreenshotRules.documentId(root, path, path, "Work/shot.png"))
        assertNull(IndexedScreenshotRules.documentId(root, path, path, ".."))
        assertNull(IndexedScreenshotRules.documentId(root, path, path, ""))
    }
}
