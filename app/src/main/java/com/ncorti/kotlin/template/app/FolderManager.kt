package com.ncorti.kotlin.template.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray

object FolderManager {
    private const val PREFS = "scorg_prefs"
    private const val LEGACY = "folder_list"
    private const val JSON = "folders_json_v1"
    private val defaults = listOf("Work", "Recipes", "Shopping")

    @Synchronized
    fun getFolders(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString(JSON, null)
        if (json != null) {
            return runCatching {
                val array = JSONArray(json)
                List(array.length()) { array.getString(it) }
            }.getOrElse {
                DiagnosticLog.add(context, "Folder data unreadable; preserving stored value")
                emptyList()
            }
        }
        val legacy = prefs.getString(LEGACY, null)
        val list = legacy?.split("|")?.filter { it.isNotBlank() } ?: defaults
        // Preserve existing spelling, order, empty lists and the original legacy data.
        if (list.all { SortingRules.folderName(it) == it } &&
            list.distinctBy(SortingRules::key).size == list.size) {
            prefs.edit().putString(JSON, JSONArray(list).toString()).commit()
        } else {
            DiagnosticLog.add(context, "Folder migration requires review; legacy data retained")
        }
        return list
    }

    private fun writable(context: Context): Boolean {
        getFolders(context)
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(JSON, null)
        return json != null && runCatching { JSONArray(json) }.isSuccess
    }

    @Synchronized
    fun addFolder(context: Context, name: String): Boolean {
        val clean = SortingRules.folderName(name) ?: return false
        if (!writable(context)) return false
        val current = getFolders(context)
        if (current.any { SortingRules.key(it) == SortingRules.key(clean) }) return false
        return save(context, current + clean)
    }

    /**
     * Import already-discovered names, not physical files. The caller must recheck the
     * directory immediately before this call. Save once; never overwrite unreadable data.
     */
    @Synchronized
    fun importExistingFolders(context: Context, expectedTree: Uri, selected: List<String>): Int? {
        if (ScreenshotTreeAccess.getTreeUri(context) != expectedTree || !writable(context)) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = runCatching {
            val array = JSONArray(prefs.getString(JSON, null) ?: error("Missing folder data"))
            List(array.length()) { array.get(it) as String }
        }.getOrNull() ?: return null
        val updated = SortingRules.appendExistingFolders(current, selected)
        if (updated == current) return 0
        if (ScreenshotTreeAccess.getTreeUri(context) != expectedTree) return null
        return if (save(context, updated)) updated.size - current.size else null
    }

    @Synchronized
    fun removeFolder(context: Context, name: String) {
        if (writable(context)) save(context, getFolders(context).filterNot {
            SortingRules.key(it) == SortingRules.key(name)
        })
    }

    private fun save(context: Context, folders: List<String>): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(JSON, JSONArray(folders).toString()).commit()
}
