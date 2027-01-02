package com.ncorti.kotlin.template.app

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

object FileMover {
    enum class Result(val message: String) {
        MOVED("Moved"), INVALID("Invalid destination or missing screenshot"),
        RECONNECT("Reconnect the Screenshots folder"), FAILED("Move failed; original retained"),
        PARTIAL("Copy saved; original retained. Review both files."),
        REVIEW("An interrupted move needs review. Check both locations before retrying.")
    }

    private data class Row(
        val id: String, val name: String, val mime: String, val size: Long,
        val modified: Long, val flags: Int
    ) {
        val directory get() = mime == Document.MIME_TYPE_DIR
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    fun moveToFolder(context: Context, imageUri: Uri, folderName: String, done: (Result) -> Unit = {}) {
        val app = context.applicationContext
        val requested = SystemClock.elapsedRealtime()
        scope.launch {
            val result = mutex.withLock {
                try { move(app, imageUri, folderName) }
                catch (e: Exception) {
                    DiagnosticLog.add(app, "Move error: ${e.javaClass.simpleName}")
                    Result.REVIEW
                }
            }
            DiagnosticLog.add(app, "Move result: ${result.name}; totalMs=${SystemClock.elapsedRealtime() - requested}")
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(app,
                    if (result == Result.MOVED) "Moved to $folderName" else result.message,
                    if (result == Result.MOVED) android.widget.Toast.LENGTH_SHORT else android.widget.Toast.LENGTH_LONG).show()
                done(result)
            }
        }
    }

    /** One provider query per directory, instead of per-child DocumentFile name/type queries. */
    private fun children(context: Context, tree: Uri, parentId: String): List<Row>? {
        return try {
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
                Document.COLUMN_FLAGS)
            context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
                if (c.extras.getBoolean(DocumentsContract.EXTRA_LOADING, false)) return null
                val rows = mutableListOf<Row>()
                while (c.moveToNext()) {
                    rows.add(Row(c.getString(0) ?: return null, c.getString(1) ?: return null,
                        c.getString(2).orEmpty(), if (c.isNull(3)) -1 else c.getLong(3),
                        if (c.isNull(4)) 0 else c.getLong(4), c.getInt(5)))
                }
                rows
            }
        } catch (e: Exception) {
            DiagnosticLog.add(context, "Move listing error: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun document(tree: Uri, id: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private fun move(context: Context, uri: Uri, folderName: String): Result {
        val name = SortingRules.folderName(folderName) ?: return Result.INVALID
        if (name != folderName) return Result.INVALID
        if (!ScreenshotTreeAccess.hasTreeAccess(context)) return Result.RECONNECT
        val tree = ScreenshotTreeAccess.getTreeUri(context) ?: return Result.RECONNECT
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootUri = document(tree, rootId)
        val root = children(context, tree, rootId) ?: return Result.RECONNECT
        val item = root.singleOrNull { document(tree, it.id) == uri && !it.directory &&
            SortingRules.isImage(it.name, it.mime) && it.size != 0L } ?: return Result.INVALID
        val journal = context.getSharedPreferences("scorg_move_journal_v1", Context.MODE_PRIVATE)
        val journalKey = hashText(uri.toString())
        if (journal.contains(journalKey)) return Result.REVIEW
        val matches = root.filter { SortingRules.key(it.name) == SortingRules.key(name) }
        if (matches.size > 1 || matches.any { !it.directory }) return Result.INVALID
        val resolver = context.contentResolver
        val target = matches.firstOrNull() ?: run {
            val created = DocumentsContract.createDocument(resolver, rootUri, Document.MIME_TYPE_DIR, name)
                ?: return Result.FAILED
            val updated = children(context, tree, rootId) ?: return Result.REVIEW
            updated.singleOrNull { document(tree, it.id) == created && it.directory &&
                it.name == name && root.none { old -> old.id == it.id } } ?: return Result.REVIEW
        }
        val targetUri = document(tree, target.id)
        var existing = children(context, tree, target.id) ?: return Result.FAILED
        if (ScreenshotTreeAccess.getTreeUri(context) != tree) return Result.RECONNECT

        // Primary-storage native move is a provider rename, not a copy/delete.
        // Only attempt for an unoccupied name, advertised move support, and
        // exact same-tree document IDs. No blind retry after an uncertain outcome.
        if (uri.authority == tree.authority && NativeMoveRules.eligible(tree.authority, rootId,
                item.id, target.id, item.name, target.name, item.size,
                item.flags and Document.FLAG_SUPPORTS_MOVE != 0, existing.map { it.name })) {
            val start = SystemClock.elapsedRealtime()
            if (!journal.edit().putString(journalKey, "native|$targetUri").commit()) return Result.FAILED
            val moved = try { DocumentsContract.moveDocument(resolver, uri, rootUri, targetUri) }
                catch (e: Exception) {
                    DiagnosticLog.add(context, "Native move response: ${e.javaClass.simpleName}")
                    null
                }
            val rootAfter = children(context, tree, rootId) ?: return Result.REVIEW
            val targetAfter = children(context, tree, target.id) ?: return Result.REVIEW
            val expectedId = "${target.id}/${item.name}"
            val destination = targetAfter.singleOrNull {
                it.id == expectedId && it.name == item.name && !it.directory &&
                    it.size == item.size && existing.none { old -> old.id == it.id }
            }
            val outcome = NativeMoveRules.outcome(
                responseReturned = moved != null,
                responseMatches = moved != null && moved.authority == tree.authority &&
                    DocumentsContract.getDocumentId(moved) == expectedId,
                sourceAbsent = rootAfter.none { it.id == item.id },
                sourceUnchanged = rootAfter.singleOrNull { it.id == item.id } == item,
                destinationVerified = destination != null,
                originalNameFree = targetAfter.none {
                    it.id == expectedId || SortingRules.key(it.name) == SortingRules.key(item.name)
                }
            )
            when (outcome) {
                NativeMoveRules.Outcome.MOVED -> {
                    if (!journal.edit().remove(journalKey).commit()) return Result.REVIEW
                    DiagnosticLog.add(context, "Move path=native; operationMs=${SystemClock.elapsedRealtime() - start}")
                    return Result.MOVED
                }
                NativeMoveRules.Outcome.REVIEW -> return Result.REVIEW
                NativeMoveRules.Outcome.FALLBACK -> {
                    if (!journal.edit().remove(journalKey).commit()) return Result.REVIEW
                }
            }
            existing = targetAfter
            DiagnosticLog.add(context, "Native move unchanged; using verified copy")
        }

        if (ScreenshotTreeAccess.getTreeUri(context) != tree) return Result.RECONNECT
        val existingNames = existing.map { SortingRules.key(it.name) }.toSet()
        val chosen = sequenceOf(item.name).plus((1..999).asSequence().map {
            SortingRules.numbered(item.name, it)
        }).firstOrNull { SortingRules.key(it) !in existingNames } ?: return Result.INVALID
        val start = SystemClock.elapsedRealtime()
        if (!journal.edit().putString(journalKey, "creating").commit()) return Result.FAILED
        val dest = DocumentsContract.createDocument(resolver, targetUri,
            item.mime.ifBlank { "application/octet-stream" }, chosen) ?: return Result.REVIEW
        // Never open an existing URI or a URI outside the chosen destination.
        val destId = DocumentsContract.getDocumentId(dest)
        if (dest.authority != tree.authority || existing.any { it.id == destId } || destId == item.id) return Result.REVIEW
        val newChild = children(context, tree, target.id)?.singleOrNull { it.id == destId && !it.directory }
            ?: return Result.REVIEW
        if (SortingRules.key(newChild.name) in existingNames) return Result.REVIEW
        val destUri = document(tree, destId)
        if (!journal.edit().putString(journalKey, "copying|$destUri").commit()) return Result.REVIEW
        var verified = false
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            resolver.openInputStream(uri)?.use { input ->
                resolver.openOutputStream(destUri, "w")?.use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        bytes += n
                    }
                    output.flush()
                } ?: error("missing output")
            } ?: error("missing input")
            val expected = digest.digest()
            if (bytes <= 0 || item.size >= 0 && item.size != bytes) error("size mismatch")
            if (!hash(context, destUri).contentEquals(expected) ||
                !hash(context, uri).contentEquals(expected)) error("readback mismatch")
            if (!journal.edit().putString(journalKey, "verified|$destUri").commit()) return Result.REVIEW
            verified = true
            if (!DocumentsContract.deleteDocument(resolver, uri)) return Result.PARTIAL
            if (!journal.edit().remove(journalKey).commit()) return Result.REVIEW
            DiagnosticLog.add(context, "Move path=verified-copy; operationMs=${SystemClock.elapsedRealtime() - start}")
            return Result.MOVED
        } catch (e: Exception) {
            if (verified) return Result.REVIEW
            // If the source changed or disappeared, retain the new file for review.
            if (children(context, tree, rootId)?.singleOrNull { it.id == item.id } != item)
                return Result.REVIEW
            val cleaned = runCatching { DocumentsContract.deleteDocument(resolver, destUri) }.getOrDefault(false)
            if (cleaned) journal.edit().remove(journalKey).commit()
            return if (cleaned) Result.FAILED else Result.REVIEW
        }
    }

    private fun hash(context: Context, uri: Uri): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        } ?: error("missing stream")
        return digest.digest()
    }

    private fun hashText(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
