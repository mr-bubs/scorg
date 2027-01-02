package com.ncorti.kotlin.template.app

import android.app.KeyguardManager
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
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
    private val fullReconciliation = java.util.concurrent.atomic.AtomicBoolean(false)
    // Only accessed on the scan worker. Candidates missed by the media index
    // can be confirmed directly after periodic SAF discovery.
    private var fallbackCandidates = emptyList<ScreenshotTreeAccess.ScreenshotEntry>()
    private val prefs = context.getSharedPreferences("scorg_detection_v16", Context.MODE_PRIVATE)
    private val offered = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val stability = CandidateStability()
    private var tree: String? = null
    private var baseline = 0L

    init {
        scope.launch {
            // Requests interrupt backoff, so a new screenshot never waits behind a
            // previous event's retry timer. One worker still owns every scan.
            val retryDelays = longArrayOf(120, 400, 1_000)
            for (ignored in requests) {
                var retry = 0
                while (isActive) {
                    try {
                        scan(manual.getAndSet(false), fullReconciliation.getAndSet(false))
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        DiagnosticLog.add(context, "Observer scan failed: ${e.javaClass.simpleName}")
                    }
                    if (retry >= retryDelays.size) break
                    // Coalesce noisy provider notifications, but cap the delay.
                    delay(75)
                    val newSignal = withTimeoutOrNull(retryDelays[retry] - 75) {
                        requests.receive()
                    } != null
                    retry = if (newSignal) 0 else retry + 1
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(30_000)
                fullReconciliation.set(true)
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

    private fun scan(isManual: Boolean, reconcileFull: Boolean) {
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
            stability.clear()
            fallbackCandidates = emptyList()
            val previousTree = prefs.getString("tree", null)
            val now = System.currentTimeMillis()
            baseline = if (previousTree == currentTree) prefs.getLong("baseline", now)
                else prefs.getLong("session_start", now)
            if (previousTree != currentTree) {
                prefs.edit().putString("tree", currentTree).putLong("baseline", baseline)
                    .remove("terminal").commit()
            }
        }
        val scanStart = SystemClock.elapsedRealtime()
        val now = System.currentTimeMillis()
        val cutoff = maxOf(baseline, prefs.getLong("session_start", 0L), now - 120_000L)
        val selectedTree = Uri.parse(currentTree)
        val indexed = if (isManual || reconcileFull) null
            else IndexedScreenshotLookup.recent(context, selectedTree, cutoff)
        val fullScan = indexed == null
        val entries = if (fullScan) ScreenshotTreeAccess.scanImages(context) ?: return
        else {
            // A periodic full scan may find screenshots not yet visible in the index;
            // re-query those exact documents instead of walking 2,000+ siblings again.
            val indexedEntries = indexed.orEmpty()
            val indexedUris = indexedEntries.map { it.uri }.toSet()
            (indexedEntries + fallbackCandidates.filter { it.uri !in indexedUris }
                .mapNotNull { ScreenshotTreeAccess.readImage(context, it.uri) })
                .distinctBy { it.uri }
                .sortedWith(compareBy<ScreenshotTreeAccess.ScreenshotEntry> { it.lastModified }.thenBy { it.uri.toString() })
        }
        if (ScreenshotTreeAccess.getTreeUri(context)?.toString() != currentTree) return
        val seen = readTerminal()
        // Hash only recent candidates, once per scan, while retaining v1.6
        // terminal-key compatibility across upgrades.
        val lastProcessed = ScreenshotTreeAccess.getLastProcessedUri(context)
        val eligible = if (isManual) entries.takeLast(1) else entries.filter {
            it.lastModified >= cutoff && it.lastModified <= now + 5_000L &&
                it.uri.toString() != lastProcessed
        }
        val candidates = eligible.map { it to key(it) }.filter { (_, id) ->
            isManual || !seen.has(id) && !offered.contains(id)
        }
        val observedAt = SystemClock.elapsedRealtime()
        val stable = stability.observe(candidates.map { it.second }.toSet(), observedAt)
        val ready = candidates.asSequence().filter { (entry, id) ->
            (isManual || id in stable) && runCatching {
                context.contentResolver.openInputStream(entry.uri)?.use { it.read() >= 0 } == true
            }.getOrDefault(false)
        }.take(32).toList()
        val added = ready.filter { offered.add(it.second) }.map { it.first }
        // Keep only unresolved recent candidates from the SAF path for direct rechecks.
        // Indexed results need no cache; the bounded retry query rediscovers them.
        val unresolved = candidates.filter { (_, id) -> !offered.contains(id) }.map { it.first }
        fallbackCandidates = if (fullScan) unresolved.takeLast(64)
            else unresolved.filter { next -> fallbackCandidates.any { it.uri == next.uri } }.takeLast(64)
        if (isManual && added.isEmpty()) DiagnosticLog.add(context, "Manual scan found no readable screenshot")
        if (added.isNotEmpty()) {
            DiagnosticLog.add(context, "Scan enqueued ${added.size} screenshot(s); path=${if (fullScan) "full" else "indexed"}; scanMs=${SystemClock.elapsedRealtime() - scanStart}; newestAgeMs=${System.currentTimeMillis() - added.last().lastModified}")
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
