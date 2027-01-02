package com.ncorti.kotlin.template.app

/** Restrict the index accelerator to a known local tree and its immediate children. */
internal object IndexedScreenshotRules {
    private const val AUTHORITY = "com.android.externalstorage.documents"

    fun relativePath(authority: String?, treeId: String): String? {
        if (authority != AUTHORITY || !treeId.startsWith("primary:")) return null
        val path = treeId.removePrefix("primary:")
        if (path.isEmpty() || path.split('/').any { !validSegment(it) }) return null
        return "$path/"
    }

    fun documentId(treeId: String, expectedPath: String, actualPath: String?, name: String): String? {
        if (actualPath != expectedPath || !validSegment(name)) return null
        return "$treeId/$name"
    }

    private fun validSegment(value: String): Boolean =
        value.isNotBlank() && value != "." && value != ".." &&
            value.none { it == '/' || it == '\\' || it.isISOControl() }
}
