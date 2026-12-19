package com.ncorti.kotlin.template.app

import android.app.KeyguardManager
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.PowerManager
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import java.security.MessageDigest

/** All scans run through one worker. MediaStore signals never cancel work in progress. */
class MediaObserver(
    private val context: Context,
    handler: Handler,
    private val onUnavailable: () -> Unit,
    private val onScreenshots: (List<ScreenshotTreeAccess.ScreenshotEntry>) -> Unit
) : ContentObserver(handler) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob() +
        CoroutineExceptionHandler { _, error ->
            DiagnosticLog.add(context, "Observer error: ${error.javaClass.simpleName}")
        })
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val manual = java.util.concurrent.atomic.AtomicBoolean(false)
    private val prefs = context.getSharedPreferences("scorg_detection_v16", Context.MODE_PRIVATE)
    private val offered = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var priorCandidates = emptySet<String>()
    private var tree: String? = null
    private var baseline = 0L

    init {
        scope.launch {
            for (ignored in requests) {
                try {
                    delay(150)
                    scan(manual.getAndSet(false))
                    delay(650)
                    scan(false)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    DiagnosticLog.add(context, "Observer scan failed: ${e.javaClass.simpleName}")
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(30_000)
                requests.trySend(Unit)
            }
        }
    }

    override fun onChange(selfChange: Boolean, uri: Uri?) {
        requests.trySend(Unit)
    }

    fun start(explicit: Boolean) {
        // A user Start begins a new watching session. Sticky/boot restoration catches recent files.
        if (explicit) prefs.edit().putLong("session_start", System.currentTimeMillis()).commit()
        requests.trySend(Unit)
    }

    fun scanNow() {
        manual.set(true)
        requests.trySend(Unit)
    }

    fun reconcile() { requests.trySend(Unit) }

    private fun interactive(): Boolean =
        context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun scan(isManual: Boolean) {
        if (!WatcherPreferences.isWatchingRequested(context)) return
        val missing = WatcherRecovery.missingRequirement(context)
        if (missing != null) {
            DiagnosticLog.add(context, "Watcher requirement missing: $missing")
            scope.launch(Dispatchers.Main) { onUnavailable() }
            return
        }
        if (!interactive()) return
        val currentTree = ScreenshotTreeAccess.getTreeUri(context)?.toString() ?: return
        if (tree != currentTree) {
            tree = currentTree
            offered.clear()
            priorCandidates = emptySet()
            val previousTree = prefs.getString("tree", null)
            val now = System.currentTimeMillis()
            baseline = if (previousTree == currentTree) prefs.getLong("baseline", now)
                else prefs.getLong("session_start", now)
            if (previousTree != currentTree) {
                prefs.edit().putString("tree", currentTree).putLong("baseline", baseline)
                    .remove("terminal").commit()
            }
        }
        val entries = ScreenshotTreeAccess.scanImages(context) ?: return
        DiagnosticLog.add(context, "Scan successful; image count=${entries.size}")
        val now = System.currentTimeMillis()
        val cutoff = maxOf(baseline, prefs.getLong("session_start", 0L), now - 120_000L)
        val seen = readTerminal()
        val candidates = if (isManual) entries.takeLast(1) else entries.filter {
            it.lastModified >= cutoff && it.lastModified <= now + 5_000L &&
                !seen.has(key(it)) && !offered.contains(key(it)) &&
                it.uri.toString() != ScreenshotTreeAccess.getLastProcessedUri(context)
        }
        val stable = priorCandidates
        priorCandidates = candidates.map(::key).toSet()
        val ready = candidates.filter { entry ->
            if (!isManual && key(entry) !in stable) return@filter false
            runCatching {
                // Ensure bytes really exist; unknown sizes are tolerated only if readable.
                context.contentResolver.openInputStream(entry.uri)?.use { it.read() >= 0 } == true
            }.getOrDefault(false)
        }.take(32)
        val added = ready.filter { offered.add(key(it)) }
        if (added.isNotEmpty()) {
            DiagnosticLog.add(context, "Scan enqueued ${added.size} screenshot(s)")
            scope.launch(Dispatchers.Main) { onScreenshots(added) }
        }
    }

    @Synchronized
    private fun readTerminal(): JSONObject =
        runCatching { JSONObject(prefs.getString("terminal", "{}").orEmpty()) }
            .getOrElse { JSONObject() }

    @Synchronized
    fun terminal(entry: ScreenshotTreeAccess.ScreenshotEntry) {
        val seen = readTerminal()
        val now = System.currentTimeMillis()
        val expired = seen.keys().asSequence().filter { now - seen.optLong(it) > 86_400_000L }.toList()
        expired.forEach { seen.remove(it) }
        seen.put(key(entry), now)
        while (seen.length() > 1024) {
            val oldest = seen.keys().asSequence().minByOrNull { seen.optLong(it) } ?: break
            seen.remove(oldest)
        }
        prefs.edit().putString("terminal", seen.toString()).commit()
        offered.remove(key(entry))
    }

    fun release(entry: ScreenshotTreeAccess.ScreenshotEntry) { offered.remove(key(entry)) }

    private fun key(entry: ScreenshotTreeAccess.ScreenshotEntry): String =
        MessageDigest.getInstance("SHA-256").digest(
            "${entry.uri}|${entry.lastModified}|${entry.size}".toByteArray()
        ).joinToString("") { "%02x".format(it) }

    fun destroy() { requests.close(); scope.cancel() }
}
