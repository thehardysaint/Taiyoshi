package app.taiyoshi.data.download

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.updates.DownloadQueue
import app.taiyoshi.domain.updates.DownloadState
import app.taiyoshi.domain.updates.DownloadTask
import app.taiyoshi.domain.updates.EnqueueResult
import app.taiyoshi.domain.updates.UpdateEventKind
import app.taiyoshi.domain.updates.UpdateHistoryEntry
import app.taiyoshi.domain.updates.UpdateHistoryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Drives the [DownloadQueue]: starts eligible downloads up to the
 * configured concurrency (default 2), applies pause/cancel, records
 * history, and honours the Wi-Fi-only preference for *automatic*
 * eligibility (user-initiated downloads are not gated).
 *
 * One active job per package — the queue's per-package lock is
 * mirrored here so a duplicate request can never open a second stream.
 */
class DownloadCoordinator(
    private val queue: DownloadQueue,
    private val engine: ApkDownloadEngine,
    private val history: UpdateHistoryStore,
    private val scope: CoroutineScope,
    /** When true, metered networks block *automatic* starts (stay QUEUED). */
    private val wifiOnly: () -> Boolean = { false },
    private val isMetered: () -> Boolean = { false },
    private val pumpIntervalMillis: Long = 400L,
) {
    private val activeJobs = HashMap<String, Job>()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private var loop: Job? = null

    /** Starts the pump loop (idempotent). Call from app scope. */
    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                pump()
                delay(pumpIntervalMillis)
            }
        }
    }

    fun stop() {
        loop?.cancel()
        loop = null
    }

    /** Enqueues an update download; duplicates are rejected. */
    suspend fun enqueue(packageName: String, url: String): EnqueueResult {
        val result = queue.enqueue(packageName, url)
        if (result == EnqueueResult.ADDED) {
            record(packageName, UpdateEventKind.QUEUED, "queued for download")
        }
        pump()
        return result
    }

    /** Starts eligible downloads (respecting concurrency + wifi policy). */
    fun pump() {
        val ready = queue.readyToStart()
        if (ready.isEmpty()) return
        val metered = isMetered()
        for (task in ready) {
            if (activeJobs.containsKey(task.packageName)) continue
            if (wifiOnly() && metered) break // stay queued until Wi-Fi
            launchDownload(task)
        }
    }

    private fun launchDownload(task: DownloadTask) {
        val pkg = task.packageName
        activeJobs[pkg] = scope.launch {
            try {
                queue.markDownloading(pkg)
                _busy.value = activeJobs.isNotEmpty()
                // Throttle persistence: buffer callbacks arrive every few
                // KB — writing Room at that rate would drown the disk.
                var lastPersistAt = 0L
                var lastPersistBytes = -1L
                val result = engine.download(task) { read, total ->
                    _tasks.update { queue.snapshot().map {
                        if (it.packageName == pkg) {
                            it.copy(bytesDownloaded = read, totalBytes = total)
                        } else {
                            it
                        }
                    } }
                    val now = System.currentTimeMillis()
                    if (now - lastPersistAt >= PROGRESS_PERSIST_INTERVAL_MS ||
                        read - lastPersistBytes >= PROGRESS_PERSIST_BYTES
                    ) {
                        lastPersistAt = now
                        lastPersistBytes = read
                        scope.launch { queue.progress(pkg, read, total) }
                    }
                }
                when (result) {
                    is TaiyoshiResult.Success -> {
                        queue.markCompleted(pkg, result.value.sizeBytes)
                        record(
                            pkg,
                            UpdateEventKind.DOWNLOADED,
                            "downloaded ${result.value.sizeBytes} bytes " +
                                "sha256=${result.value.sha256.take(16)}…",
                        )
                    }
                    is TaiyoshiResult.Error -> {
                        val state = queue.markFailed(
                            pkg,
                            result.failure.message,
                            retryable = isRetryable(result.failure),
                        )
                        record(
                            pkg,
                            if (state == DownloadState.FAILED) {
                                UpdateEventKind.DOWNLOAD_FAILED
                            } else {
                                UpdateEventKind.DOWNLOADED // retry scheduled — not final
                            },
                            result.failure.message,
                        )
                        if (state == DownloadState.FAILED) {
                            engine.cleanupPartial(pkg) // terminal: no stale partial
                        }
                    }
                }
            } finally {
                activeJobs.remove(pkg)
                _busy.value = activeJobs.isNotEmpty()
            }
        }
    }

    /** Pause cancels the stream but keeps the `.part` for resume. */
    suspend fun pause(packageName: String): Boolean {
        activeJobs[packageName]?.cancel()
        activeJobs.remove(packageName)
        val ok = queue.pause(packageName)
        if (ok) record(packageName, UpdateEventKind.CANCELLED, "download paused")
        return ok
    }

    suspend fun resume(packageName: String): Boolean {
        val ok = queue.resume(packageName)
        if (ok) pump()
        return ok
    }

    suspend fun cancel(packageName: String): Boolean {
        activeJobs[packageName]?.cancel()
        activeJobs.remove(packageName)
        val ok = queue.cancel(packageName)
        if (ok) {
            engine.cleanupPartial(packageName)
            record(packageName, UpdateEventKind.CANCELLED, "download cancelled")
        }
        return ok
    }

    suspend fun retry(packageName: String): Boolean {
        val ok = queue.retry(packageName)
        if (ok) pump()
        return ok
    }

    /** Removes a terminal task from the queue view. */
    suspend fun clear(packageName: String): Boolean = queue.clear(packageName)

    fun observeQueue(): StateFlow<List<DownloadTask>> = _tasks

    /** Resolved artifact path for a completed download (null if none). */
    fun fileFor(packageName: String): java.io.File? {
        val file = engine.targetFor(packageName)
        return file.takeIf { it.isFile && it.length() > 0 }
    }

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())

    init {
        // Mirror queue snapshots into a flow for the UI.
        scope.launch {
            while (isActive) {
                _tasks.update { queue.snapshot() }
                delay(pumpIntervalMillis)
            }
        }
    }

    private fun isRetryable(failure: TaiyoshiFailure): Boolean = when (failure) {
        is TaiyoshiFailure.Network -> {
            val code = failure.statusCode
            // Connection-level (no status) or server-side → retry;
            // 4xx (bad URL, gone) → terminal.
            code == null || code >= 500 || code == 429 || code == 408
        }
        is TaiyoshiFailure.Storage -> false
        else -> false
    }

    private suspend fun record(
        packageName: String,
        kind: UpdateEventKind,
        detail: String,
        replace: Boolean = false,
    ) {
        if (replace) {
            val latest = history.latestFor(packageName)
            if (latest != null && latest.kind == kind && latest.detail == detail) return
        }
        history.record(
            UpdateHistoryEntry(
                packageName = packageName,
                kind = kind,
                detail = detail,
                at = System.currentTimeMillis(),
            ),
        )
    }

    companion object {
        private const val PROGRESS_PERSIST_INTERVAL_MS = 500L
        private const val PROGRESS_PERSIST_BYTES = 256L * 1024
    }
}
