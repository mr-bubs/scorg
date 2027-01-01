package com.ncorti.kotlin.template.app

import java.util.Locale

object SortingRules {
    fun folderName(raw: String): String? {
        if (raw.any { it.isISOControl() || it in "\\/:*?\"<>|" }) return null
        val clean = raw.trim().replace(Regex("\\s+"), " ")
        return clean.takeIf { it.isNotEmpty() && it.length <= 40 && !it.startsWith(".") }
    }

    fun key(name: String): String = name.lowercase(Locale.ROOT)

    data class FolderChild(val name: String, val isDirectory: Boolean)

    /** Only direct, unambiguous folder names that FileMover can safely resolve. */
    fun existingFolderCandidates(children: List<FolderChild>, registered: List<String>): List<String> {
        val registeredKeys = registered.map(::key).toSet()
        return children.groupBy { key(it.name) }.values.mapNotNull { matches ->
            val child = matches.singleOrNull() ?: return@mapNotNull null
            child.name.takeIf {
                child.isDirectory && folderName(it) == it && key(it) !in registeredKeys
            }
        }.sortedWith(compareBy<String> { key(it) }.thenBy { it })
    }

    /** Preserve the existing menu order and spelling; append distinct valid names. */
    fun appendExistingFolders(current: List<String>, selected: List<String>): List<String> {
        val keys = current.map(::key).toMutableSet()
        return current + selected.filter { folderName(it) == it && keys.add(key(it)) }
    }

    fun numbered(name: String, number: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) "${name.substring(0, dot)} ($number)${name.substring(dot)}"
        else "$name ($number)"
    }

    fun isImage(name: String, mime: String): Boolean =
        mime.startsWith("image/") || (mime.isBlank() || mime == "application/octet-stream") &&
            name.substringAfterLast('.', "").lowercase(Locale.ROOT) in
            setOf("png", "jpg", "jpeg", "webp", "heic", "heif", "avif", "gif", "bmp")
}
