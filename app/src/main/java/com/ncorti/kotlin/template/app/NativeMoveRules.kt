package com.ncorti.kotlin.template.app

/** Only the local primary-storage provider's same-tree rename path is eligible. */
internal object NativeMoveRules {
    enum class Outcome { MOVED, FALLBACK, REVIEW }

    fun outcome(responseReturned: Boolean, responseMatches: Boolean, sourceAbsent: Boolean,
                sourceUnchanged: Boolean, destinationVerified: Boolean,
                originalNameFree: Boolean): Outcome = when {
        responseReturned && responseMatches && sourceAbsent && destinationVerified -> Outcome.MOVED
        !responseReturned && sourceUnchanged && originalNameFree -> Outcome.FALLBACK
        else -> Outcome.REVIEW
    }

    fun eligible(
        authority: String?, rootId: String, sourceId: String, targetId: String,
        sourceName: String, targetName: String, size: Long, supportsMove: Boolean,
        existingNames: Collection<String>
    ): Boolean {
        if (authority != "com.android.externalstorage.documents" || !supportsMove || size <= 0 ||
            !rootId.startsWith("primary:") || rootId.endsWith(":") || rootId.endsWith("/")) return false
        if (sourceName.isBlank() || sourceName == "." || sourceName == ".." ||
            '/' in sourceName || '\\' in sourceName || SortingRules.folderName(targetName) != targetName) return false
        return sourceId == "$rootId/$sourceName" && targetId == "$rootId/$targetName" &&
            existingNames.none { SortingRules.key(it) == SortingRules.key(sourceName) }
    }
}
