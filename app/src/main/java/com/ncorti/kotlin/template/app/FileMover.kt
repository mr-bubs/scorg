package com.ncorti.kotlin.template.app

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

object FileMover {
    enum class Result(val message: String) {
        MOVED("Moved"), INVALID("Invalid destination or missing screenshot"),
        RECONNECT("Reconnect the Screenshots folder"), FAILED("Move failed; original retained"),
        PARTIAL("Copy saved; original retained. Review both files."),
        REVIEW("An interrupted move needs review. Original and destination were left untouched.")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    fun moveToFolder(context: Context, imageUri: Uri, folderName: String, done: (Result) -> Unit = {}) {
        val app = context.applicationContext
        scope.launch {
            val result = mutex.withLock {
                try { move(app, imageUri, folderName) }
                catch (e: Exception) {
                    DiagnosticLog.add(app, "Move error: ${e.javaClass.simpleName}")
                    Result.REVIEW
                }
            }
            DiagnosticLog.add(app, "Move result: ${result.name}")
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(app,
                    if (result == Result.MOVED) "Moved to $folderName" else result.message,
                    android.widget.Toast.LENGTH_LONG).show()
                done(result)
            }
        }
    }

    private fun move(context: Context, uri: Uri, folderName: String): Result {
        val name = SortingRules.folderName(folderName) ?: return Result.INVALID
        if (name != folderName) return Result.INVALID
        if (!ScreenshotTreeAccess.hasTreeAccess(context)) return Result.RECONNECT
        val tree = ScreenshotTreeAccess.getTreeUri(context) ?: return Result.RECONNECT
        val item = ScreenshotTreeAccess.scanImages(context)?.firstOrNull { it.uri == uri }
            ?: return Result.INVALID
        val root = DocumentFile.fromTreeUri(context, tree) ?: return Result.RECONNECT
        val source = DocumentFile.fromSingleUri(context, uri) ?: return Result.INVALID
        val journal = context.getSharedPreferences("scorg_move_journal_v1", Context.MODE_PRIVATE)
        // Never blindly retry a source after interrupted or partial copy/delete.
        val journalKey = hashText(uri.toString())
        if (journal.contains(journalKey)) return Result.REVIEW
        val matches = root.listFiles().filter { SortingRules.key(it.name.orEmpty()) == SortingRules.key(name) }
        if (matches.size > 1 || matches.any { !it.isDirectory }) return Result.INVALID
        val target = matches.firstOrNull() ?: root.createDirectory(name) ?: return Result.FAILED
        val originalName = source.name ?: return Result.INVALID
        val existing = target.listFiles().map { SortingRules.key(it.name.orEmpty()) }.toSet()
        val chosen = sequenceOf(originalName).plus((1..999).asSequence().map {
            SortingRules.numbered(originalName, it)
        }).firstOrNull { SortingRules.key(it) !in existing } ?: return Result.INVALID

        // Verified-copy path is deliberately preferred until provider-specific native move
        // collision semantics can be tested. Never open an existing destination for writing.
        val before = target.listFiles().map { it.uri.toString() }.toSet()
        if (!journal.edit().putString(journalKey, "creating").commit()) return Result.FAILED
        val dest = target.createFile(source.type ?: "application/octet-stream", chosen)
        if (dest == null) {
            // Provider might have created an entry despite returning null; leave for review.
            return Result.REVIEW
        }
        if (dest.uri.toString() in before || dest.uri == uri) return Result.REVIEW
        if (!journal.edit().putString(journalKey, "copying|${dest.uri}").commit()) return Result.REVIEW
        var verified = false
        try {
            val resolver = context.contentResolver
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            resolver.openInputStream(uri)?.use { input ->
                resolver.openOutputStream(dest.uri, "w")?.use { output ->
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
            if (!hash(context, dest.uri).contentEquals(expected) ||
                !hash(context, uri).contentEquals(expected)) error("readback mismatch")
            if (!journal.edit().putString(journalKey, "verified|${dest.uri}").commit()) return Result.REVIEW
            verified = true
            if (!source.delete()) return Result.PARTIAL
            if (!journal.edit().remove(journalKey).commit()) return Result.REVIEW
            return Result.MOVED
        } catch (e: Exception) {
            if (verified) return Result.REVIEW
            // Delete only the new URI created by this transaction, never a preexisting file.
            val cleaned = runCatching { dest.delete() }.getOrDefault(false)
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
