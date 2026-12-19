package com.ncorti.kotlin.template.app

import java.util.Locale

object SortingRules {
    fun folderName(raw: String): String? {
        if (raw.any { it.isISOControl() || it in "\\/:*?\"<>|" }) return null
        val clean = raw.trim().replace(Regex("\\s+"), " ")
        return clean.takeIf { it.isNotEmpty() && it.length <= 40 && !it.startsWith(".") }
    }

    fun key(name: String): String = name.lowercase(Locale.ROOT)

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
