package com.ncorti.kotlin.template.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat

/**
 * MediaStore is an accelerator, not the authority for moving files.
 * Query only recent images in the exact selected primary-storage directory;
 * resolve each result to its existing granted SAF document and read its metadata.
 * Null signals unsupported/failed lookup; an empty successful index is reconciled
 * separately by the periodic SAF scan, since indexing may lag or omit files.
 */
internal object IndexedScreenshotLookup {
    fun recent(context: Context, tree: Uri, cutoffMs: Long): List<ScreenshotTreeAccess.ScreenshotEntry>? {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
            else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED)
            return null
        return try {
            val treeId = DocumentsContract.getTreeDocumentId(tree)
            val path = IndexedScreenshotRules.relativePath(tree.authority, treeId) ?: return null
            val columns = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.MIME_TYPE)
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
                "${MediaStore.MediaColumns.DATE_MODIFIED} >= ? AND " +
                "${MediaStore.MediaColumns.IS_PENDING} = 0 AND ${MediaStore.MediaColumns.IS_TRASHED} = 0"
            val media = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val ids = context.contentResolver.query(media, columns, selection,
                arrayOf(path, (cutoffMs / 1000L).toString()), null)?.use { c ->
                val found = mutableMapOf<String, Long>()
                while (c.moveToNext()) {
                    val name = c.getString(0) ?: continue
                    val id = IndexedScreenshotRules.documentId(treeId, path, c.getString(1), name) ?: continue
                    val size = if (c.isNull(2)) -1L else c.getLong(2)
                    if (size <= 0 || !SortingRules.isImage(name, c.getString(3).orEmpty())) continue
                    found[id] = size
                }
                found
            } ?: return null
            ids.mapNotNull { (id, size) ->
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                // SAF metadata is used for the stable identity and deduplication,
                // including consistency with the full-scan fallback.
                ScreenshotTreeAccess.readImage(context, uri)?.takeIf { it.size == size }
            }.sortedWith(compareBy<ScreenshotTreeAccess.ScreenshotEntry> { it.lastModified }.thenBy { it.uri.toString() })
        } catch (e: Exception) {
            DiagnosticLog.add(context, "Indexed lookup unavailable: ${e.javaClass.simpleName}")
            null
        }
    }
}
