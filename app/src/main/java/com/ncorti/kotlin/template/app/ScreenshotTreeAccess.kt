package com.ncorti.kotlin.template.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile

object ScreenshotTreeAccess {

    private const val PREFS = "scorg_prefs"
    private const val KEY_TREE_URI = "screenshots_tree_uri"
    private const val KEY_LAST_PROCESSED_URI = "last_processed_screenshot_uri"

    data class ScreenshotEntry(
        val uri: Uri,
        val name: String,
        val lastModified: Long,
        val size: Long
    )

    fun saveTreeUri(context: Context, uri: Uri): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        return try {
            context.contentResolver.takePersistableUriPermission(uri, flags)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TREE_URI, uri.toString())
                .remove(KEY_LAST_PROCESSED_URI)
                .apply()

            val root = DocumentFile.fromTreeUri(context, uri)
            DiagnosticLog.add(
                context,
                "SAF tree saved; canRead=" + root?.canRead() +
                    " canWrite=" + root?.canWrite()
            )
            true
        } catch (t: Throwable) {
            DiagnosticLog.add(
                context,
                "SAF tree save FAILED: " + t.javaClass.simpleName + ": " + t.message
            )
            false
        }
    }

    fun getTreeUri(context: Context): Uri? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TREE_URI, null)
            ?: return null
        return runCatching { Uri.parse(raw) }.getOrNull()
    }

    fun hasTreeAccess(context: Context): Boolean {
        val uri = getTreeUri(context) ?: return false

        val persisted = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!persisted) return false

        val root = DocumentFile.fromTreeUri(context, uri) ?: return false
        return root.exists() && root.canRead() && root.canWrite()
    }

    fun treeLabel(context: Context): String {
        val uri = getTreeUri(context) ?: return "Not selected"
        return DocumentFile.fromTreeUri(context, uri)?.name ?: "Selected folder"
    }

    fun getLastProcessedUri(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST_PROCESSED_URI, null)

    /** Read direct children only. Null means access/query failure, not an empty folder. */
    fun scanExistingFolders(context: Context, expectedTree: Uri): List<String>? {
        return try {
            if (getTreeUri(context) != expectedTree || !hasTreeAccess(context)) return null
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(
                expectedTree, DocumentsContract.getTreeDocumentId(expectedTree)
            )
            val rows = context.contentResolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null, null, null
            )?.use { cursor ->
                val items = mutableListOf<SortingRules.FolderChild>()
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0) ?: continue
                    items.add(SortingRules.FolderChild(
                        name,
                        cursor.getString(1) == DocumentsContract.Document.MIME_TYPE_DIR
                    ))
                }
                items
            } ?: return null
            if (getTreeUri(context) != expectedTree) return null
            SortingRules.existingFolderCandidates(rows, emptyList())
        } catch (e: Exception) {
            DiagnosticLog.add(context, "Existing folder discovery failed: ${e.javaClass.simpleName}")
            null
        }
    }

    /** Direct SAF metadata lookup: no scan of sibling documents. */
    fun readImage(context: Context, uri: Uri): ScreenshotEntry? {
        return try {
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
                if (!c.moveToFirst() || c.getString(0) != DocumentsContract.getDocumentId(uri)) return null
                val name = c.getString(1) ?: return null
                if (!SortingRules.isImage(name, c.getString(3).orEmpty())) return null
                val size = if (c.isNull(4)) -1L else c.getLong(4)
                if (size == 0L) return null
                ScreenshotEntry(uri, name, if (c.isNull(2)) 0L else c.getLong(2), size)
            }
        } catch (_: Exception) { null }
    }

    /** Null means provider failure, not an empty directory. */
    fun scanImages(context: Context): List<ScreenshotEntry>? {
        val tree = getTreeUri(context) ?: return null
        return try {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree)
            )
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            context.contentResolver.query(children, columns, null, null, null)?.use { c ->
                val items = mutableListOf<ScreenshotEntry>()
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(3).orEmpty()
                    if (!SortingRules.isImage(name, mime)) continue
                    val modified = if (c.isNull(2)) 0L else c.getLong(2)
                    val size = if (c.isNull(4)) -1L else c.getLong(4)
                    if (size == 0L) continue
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    items.add(ScreenshotEntry(uri, name, modified, size))
                }
                items.sortedWith(compareBy<ScreenshotEntry> { it.lastModified }.thenBy { it.uri.toString() })
            }
        } catch (e: Exception) {
            DiagnosticLog.add(context, "SAF scan failed: ${e.javaClass.simpleName}")
            null
        }
    }

    fun findNewestScreenshot(context: Context, recentOnly: Boolean): ScreenshotEntry? {
        val cutoff = System.currentTimeMillis() - 120_000L
        return scanImages(context)?.lastOrNull { !recentOnly || it.lastModified >= cutoff }
    }
}
