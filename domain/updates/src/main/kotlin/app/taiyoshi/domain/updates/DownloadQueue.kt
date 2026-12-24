package app.taiyoshi.domain.updates

import app.taiyoshi.core.common.Clock

/**
 * Lifecycle of one APK download. Transitions are enforced by
 * [DownloadQueue]; anything else is a bug.
 *
 * ```
 *  QUEUED ──start──▶ DOWNLOADING ──ok──▶ COMPLETED
 *     ▲                  │
 *     │               pause              (validation runs after
 *     │                  ▼                COMPLETED, in the gate)
 *     │               PAUSED ──resume──▶ QUEUED
 *     │                  │
 *     ├──── retryable fail (attempts < max, backoff) ──┤
 *     │                                                │
 *     └── non-retryable / attempts exhausted / cancel ─┘
 *              FAILED / CANCELLED (terminal until manual retry)
 * ```
 *
 * `DOWNLOADING` never survives a process restart: on load the queue
 * re-queues interrupted tasks so the engine can resume from the
 * existing `.part` file.
 */
enum class DownloadState {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    FAILED,
    CANCELLED,
    COMPLETED,
}

/**
 * One queued APK download, keyed by package identifier (extensions are
 * identified by package name — one task per package, ever).
 *
 * [bytesDownloaded]/[totalBytes] feed progress UI; `totalBytes = -1`
 * means the server did not declare a length. [nextAttemptAt] implements
 * bounded exponential backoff without timers inside the queue itself.
 */
data class DownloadTask(
    val packageName: String,
    val url: String,
    val state: DownloadState = DownloadState.QUEUED,
    val bytesDownloaded: Long = 0L,
    /** -1 = unknown (server sent no Content-Length). */
    val totalBytes: Long = -1L,
    /** Failed attempts so far; a successful run resets this. */
    val attempts: Int = 0,
    /** Epoch millis before which the task must not restart. */
    val nextAttemptAt: Long = 0L,
    val lastError: String? = null,
    val updatedAt: Long = 0L,
) {
    val isTerminal: Boolean
        get() = state == DownloadState.FAILED ||
            state == DownloadState.CANCELLED ||
            state == DownloadState.COMPLETED
}

/** Result of an enqueue attempt — surfaced to the UI. */
enum class EnqueueResult {
    /** New task added (or a failed/cancelled one reset to QUEUED). */
    ADDED,
    /** Same package already queued/downloading/paused — no duplicate. */
    DUPLICATE,
    /** Same package already downloaded and validated in this cycle. */
    ALREADY_COMPLETED,
    /** Queue refuses more work (reserved for capacity policies). */
    REJECTED,
}

/**
 * Bounded exponential backoff: 1s, 2s, 4s, 8s, 16s — capped at 60s,
 * maximum [maxAttempts] failures before the task goes terminal FAILED
 * (manual retry resets the counter).
 */
data class RetryPolicy(
    val maxAttempts: Int = 5,
    val baseDelayMillis: Long = 1_000L,
    val maxDelayMillis: Long = 60_000L,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be >= 1" }
        require(baseDelayMillis >= 0) { "baseDelayMillis must be >= 0" }
    }

    /** Delay before attempt number [attempt] (1-based failure count). */
    fun delayMillis(attempt: Int): Long {
        if (attempt < 1) return 0L
        val shift = (attempt - 1).coerceAtMost(16)
        val raw = baseDelayMillis shl shift
        return raw.coerceAtMost(maxDelayMillis)
    }

    fun shouldRetry(attempts: Int): Boolean = attempts < maxAttempts
}

/** Persistence for the queue — survives process restarts. */
interface DownloadQueueStore {
    suspend fun load(): List<DownloadTask>

    /** Full-snapshot write; implementations persist transactionally. */
    suspend fun save(tasks: List<DownloadTask>)
}

/**
 * Pure download-queue state machine.
 *
 * - **Dedup / per-package lock**: keyed by package name; enqueueing an
 *   active package never creates a second task or second HTTP call.
 * - **Concurrency**: [maxConcurrent] (default 2) tasks may be
 *   DOWNLOADING at once; [readyToStart] hands out the rest.
 * - **Backoff**: failed retryable tasks re-enter QUEUED with
 *   `nextAttemptAt` in the future; after [RetryPolicy.maxAttempts] they
 *   go FAILED (terminal until manual [retry]).
 * - **Persistence**: every mutation is written through [store]; on load
 *   interrupted DOWNLOADING tasks are re-queued (process-death recovery).
 *
 * Thread-safety: mutations are serialized by an internal lock; call
 * sites still drive the engine from a single coroutine for clarity.
 */
class DownloadQueue(
    private val store: DownloadQueueStore,
    maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    private val clock: Clock = Clock.System,
) {
    init {
        require(maxConcurrent >= 1) { "maxConcurrent must be >= 1" }
    }

    /** Live concurrency limit — updated when the user changes settings. */
    @Volatile
    var maxConcurrent: Int = maxConcurrent
        set(value) {
            require(value >= 1) { "maxConcurrent must be >= 1" }
            field = value
        }

    private val lock = Any()
    private val tasks = LinkedHashMap<String, DownloadTask>()

    suspend fun load() {
        val restored = store.load()
        synchronized(lock) {
            tasks.clear()
            for (task in restored) {
                // Process-death recovery: an interrupted DOWNLOADING task
                // keeps its .part file and progress but must be re-queued
                // before the engine may touch the network again.
                tasks[task.packageName] = if (task.state == DownloadState.DOWNLOADING) {
                    task.copy(state = DownloadState.QUEUED, updatedAt = clock.nowMillis())
                } else {
                    task
                }
            }
        }
        persist()
    }

    /**
     * Adds or re-arms a task for [packageName]. Active tasks
     * (QUEUED/DOWNLOADING/PAUSED) are never duplicated; FAILED/CANCELLED
     * tasks are reset (manual retry); COMPLETED stays completed.
     */
    suspend fun enqueue(packageName: String, url: String): EnqueueResult {
        val now = clock.nowMillis()
        val result: EnqueueResult
        synchronized(lock) {
            val existing = tasks[packageName]
            result = when {
                existing == null -> {
                    tasks[packageName] = DownloadTask(
                        packageName = packageName,
                        url = url,
                        state = DownloadState.QUEUED,
                        updatedAt = now,
                    )
                    EnqueueResult.ADDED
                }
                existing.state == DownloadState.COMPLETED -> EnqueueResult.ALREADY_COMPLETED
                existing.state == DownloadState.FAILED ||
                    existing.state == DownloadState.CANCELLED -> {
                    tasks[packageName] = existing.copy(
                        state = DownloadState.QUEUED,
                        attempts = 0,
                        nextAttemptAt = 0L,
                        lastError = null,
                        bytesDownloaded = 0L,
                        updatedAt = now,
                    )
                    EnqueueResult.ADDED
                }
                else -> EnqueueResult.DUPLICATE
            }
        }
        if (result == EnqueueResult.ADDED) persist()
        return result
    }

    suspend fun markDownloading(packageName: String) = transition(packageName) { task, now ->
        if (task.state == DownloadState.QUEUED) {
            task.copy(state = DownloadState.DOWNLOADING, updatedAt = now)
        } else {
            task // stale scheduler tick — ignore
        }
    }

    suspend fun progress(packageName: String, bytes: Long, totalBytes: Long) =
        transition(packageName) { task, now ->
            if (task.state == DownloadState.DOWNLOADING) {
                task.copy(
                    bytesDownloaded = bytes,
                    totalBytes = totalBytes.coerceAtLeast(-1L),
                    updatedAt = now,
                )
            } else {
                task
            }
        }

    /** Successful transfer: terminal COMPLETED, attempts reset. */
    suspend fun markCompleted(packageName: String, totalBytes: Long) =
        transition(packageName) { task, now ->
            task.copy(
                state = DownloadState.COMPLETED,
                bytesDownloaded = totalBytes.coerceAtLeast(task.bytesDownloaded),
                totalBytes = totalBytes.coerceAtLeast(task.bytesDownloaded),
                attempts = 0,
                lastError = null,
                updatedAt = now,
            )
        }

    /**
     * Retryable failure: back into QUEUED with backoff, or FAILED once
     * [RetryPolicy.maxAttempts] is exhausted.
     */
    suspend fun markFailed(
        packageName: String,
        error: String,
        retryable: Boolean,
    ): DownloadState {
        var finalState = DownloadState.FAILED
        synchronized(lock) {
            val task = tasks[packageName] ?: return DownloadState.FAILED
            val now = clock.nowMillis()
            val attempts = task.attempts + 1
            val updated = if (retryable && retryPolicy.shouldRetry(attempts)) {
                task.copy(
                    state = DownloadState.QUEUED,
                    attempts = attempts,
                    nextAttemptAt = now + retryPolicy.delayMillis(attempts),
                    lastError = error,
                    updatedAt = now,
                )
            } else {
                task.copy(
                    state = DownloadState.FAILED,
                    attempts = attempts,
                    lastError = error,
                    updatedAt = now,
                )
            }
            tasks[packageName] = updated
            finalState = updated.state
        }
        persist()
        return finalState
    }

    /** Pause: the engine cancels the in-flight HTTP call first. */
    suspend fun pause(packageName: String): Boolean =
        transitionBool(packageName) { task, now ->
            when (task.state) {
                DownloadState.DOWNLOADING, DownloadState.QUEUED ->
                    task.copy(state = DownloadState.PAUSED, updatedAt = now) to true
                else -> task to false
            }
        }

    /** Resume: PAUSED → QUEUED (bytes/`.part` retained for Range resume). */
    suspend fun resume(packageName: String): Boolean =
        transitionBool(packageName) { task, now ->
            if (task.state == DownloadState.PAUSED) {
                task.copy(
                    state = DownloadState.QUEUED,
                    nextAttemptAt = 0L,
                    updatedAt = now,
                ) to true
            } else {
                task to false
            }
        }

    /** Cancel: terminal until a fresh enqueue. */
    suspend fun cancel(packageName: String): Boolean =
        transitionBool(packageName) { task, now ->
            when (task.state) {
                DownloadState.FAILED, DownloadState.COMPLETED, DownloadState.CANCELLED ->
                    task to false
                else -> task.copy(state = DownloadState.CANCELLED, updatedAt = now) to true
            }
        }

    /** Manual retry from FAILED/CANCELLED: counters reset. */
    suspend fun retry(packageName: String): Boolean =
        transitionBool(packageName) { task, now ->
            when (task.state) {
                DownloadState.FAILED, DownloadState.CANCELLED -> task.copy(
                    state = DownloadState.QUEUED,
                    attempts = 0,
                    nextAttemptAt = 0L,
                    lastError = null,
                    updatedAt = now,
                ) to true
                else -> task to false
            }
        }

    /**
     * Tasks the engine may start right now: QUEUED, backoff elapsed,
     * and a concurrency slot free. Deterministic order (insertion).
     */
    fun readyToStart(): List<DownloadTask> {
        val now = clock.nowMillis()
        synchronized(lock) {
            val active = tasks.values.count { it.state == DownloadState.DOWNLOADING }
            var slots = maxConcurrent - active
            if (slots <= 0) return emptyList()
            return tasks.values.filter { task ->
                task.state == DownloadState.QUEUED &&
                    task.nextAttemptAt <= now &&
                    slots-- > 0
            }
        }
    }

    fun snapshot(): List<DownloadTask> = synchronized(lock) { tasks.values.toList() }

    fun get(packageName: String): DownloadTask? = synchronized(lock) { tasks[packageName] }

    fun activeCount(): Int =
        synchronized(lock) { tasks.values.count { it.state == DownloadState.DOWNLOADING } }

    /** Removes terminal tasks the user dismissed from the queue view. */
    suspend fun clear(packageName: String): Boolean {
        val removed = synchronized(lock) {
            val task = tasks[packageName]
            if (task != null && task.isTerminal) {
                tasks.remove(packageName)
                true
            } else {
                false
            }
        }
        if (removed) persist()
        return removed
    }

    private suspend fun transition(
        packageName: String,
        block: (DownloadTask, Long) -> DownloadTask,
    ) {
        synchronized(lock) {
            val task = tasks[packageName] ?: return
            tasks[packageName] = block(task, clock.nowMillis())
        }
        persist()
    }

    private suspend fun transitionBool(
        packageName: String,
        block: (DownloadTask, Long) -> Pair<DownloadTask, Boolean>,
    ): Boolean {
        val changed = synchronized(lock) {
            val task = tasks[packageName] ?: return false
            val (updated, ok) = block(task, clock.nowMillis())
            if (ok && updated !== task) tasks[packageName] = updated
            ok
        }
        if (changed) persist()
        return changed
    }

    private suspend fun persist() {
        val snapshot = synchronized(lock) { tasks.values.toList() }
        store.save(snapshot)
    }

    companion object {
        const val DEFAULT_MAX_CONCURRENT = 2
    }
}
