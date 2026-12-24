package app.taiyoshi.domain.updates

import app.taiyoshi.core.common.FixedClock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadQueueTest {

    private class FakeStore : DownloadQueueStore {
        var tasks: List<DownloadTask> = emptyList()
        var saves = 0
        override suspend fun load(): List<DownloadTask> = tasks
        override suspend fun save(tasks: List<DownloadTask>) {
            this.tasks = tasks
            saves++
        }
    }

    private fun queue(
        store: FakeStore = FakeStore(),
        maxConcurrent: Int = 2,
        policy: RetryPolicy = RetryPolicy(maxAttempts = 3, baseDelayMillis = 1_000),
        clock: FixedClock = FixedClock(1_000_000L),
    ): Triple<DownloadQueue, FakeStore, FixedClock> =
        Triple(DownloadQueue(store, maxConcurrent, policy, clock), store, clock)

    // --- enqueue / dedup / per-package lock --------------------------------

    @Test
    fun enqueueAddsAndDeduplicatesByPackage() = runBlocking {
        val (q, store, _) = queue()
        assertEquals(EnqueueResult.ADDED, q.enqueue("com.a", "https://r/a.apk"))
        assertEquals(EnqueueResult.DUPLICATE, q.enqueue("com.a", "https://r/a-v2.apk"))
        assertEquals(1, q.snapshot().size)
        // Per-package lock: the original URL wins; a concurrent request
        // can never start a second download for the same package.
        assertEquals("https://r/a.apk", q.get("com.a")!!.url)
        assertEquals(1, store.tasks.size)
    }

    @Test
    fun completedTaskIsNotRequeuedButFailedIs() = runBlocking {
        val (q, _, _) = queue()
        q.enqueue("com.a", "u1")
        q.markDownloading("com.a")
        q.markCompleted("com.a", totalBytes = 10)
        assertEquals(EnqueueResult.ALREADY_COMPLETED, q.enqueue("com.a", "u1"))

        q.enqueue("com.b", "u2")
        q.markDownloading("com.b")
        q.markFailed("com.b", "boom", retryable = false)
        assertEquals(DownloadState.FAILED, q.get("com.b")!!.state)
        assertEquals(EnqueueResult.ADDED, q.enqueue("com.b", "u2"))
        val reset = q.get("com.b")!!
        assertEquals(DownloadState.QUEUED, reset.state)
        assertEquals(0, reset.attempts)
        assertNull(reset.lastError)
    }

    // --- concurrency -------------------------------------------------------

    @Test
    fun readyToStartRespectsConcurrencyDefaultOfTwo() = runBlocking {
        val (q, _, _) = queue(maxConcurrent = DownloadQueue.DEFAULT_MAX_CONCURRENT)
        assertEquals(2, DownloadQueue.DEFAULT_MAX_CONCURRENT)
        repeat(4) { q.enqueue("com.$it", "u$it") }
        assertEquals(2, q.readyToStart().size)

        q.markDownloading("com.0")
        q.markDownloading("com.1")
        assertTrue(q.readyToStart().isEmpty())

        q.pause("com.0") // frees a slot (paused ≠ active)
        assertEquals(1, q.readyToStart().size)
        assertEquals("com.2", q.readyToStart().single().packageName)
    }

    @Test
    fun readyToStartHonoursBackoffWindow() = runBlocking {
        val clock = FixedClock(1_000_000L)
        val (q, _, _) = queue(clock = clock)
        q.enqueue("com.a", "u")
        q.markDownloading("com.a")
        val state = q.markFailed("com.a", "net", retryable = true)
        assertEquals(DownloadState.QUEUED, state)
        assertTrue("backoff not yet elapsed", q.readyToStart().isEmpty())
        clock.advance(1_000L)
        assertEquals(1, q.readyToStart().size)
    }

    // --- retry with bounded exponential backoff -----------------------------

    @Test
    fun retryBackoffGrowsExponentiallyAndIsCapped() {
        val policy = RetryPolicy(maxAttempts = 10, baseDelayMillis = 1_000, maxDelayMillis = 5_000)
        assertEquals(1_000L, policy.delayMillis(1))
        assertEquals(2_000L, policy.delayMillis(2))
        assertEquals(4_000L, policy.delayMillis(3))
        assertEquals(5_000L, policy.delayMillis(4)) // capped
        assertEquals(5_000L, policy.delayMillis(9))
        assertEquals(0L, policy.delayMillis(0))
    }

    @Test
    fun retryableFailuresExhaustIntoTerminalFailed() = runBlocking {
        val clock = FixedClock(0L)
        val (q, _, _) = queue(policy = RetryPolicy(maxAttempts = 3), clock = clock)
        q.enqueue("com.a", "u")
        q.markDownloading("com.a")
        assertEquals(DownloadState.QUEUED, q.markFailed("com.a", "e1", retryable = true))
        clock.advance(10_000)
        q.markDownloading("com.a")
        assertEquals(DownloadState.QUEUED, q.markFailed("com.a", "e2", retryable = true))
        clock.advance(60_000)
        q.markDownloading("com.a")
        assertEquals(DownloadState.FAILED, q.markFailed("com.a", "e3", retryable = true))
        assertEquals(3, q.get("com.a")!!.attempts)
        // terminal → readyToStart never picks it up
        clock.advance(600_000)
        assertTrue(q.readyToStart().isEmpty())
        // manual retry resets
        assertTrue(q.retry("com.a"))
        assertEquals(0, q.get("com.a")!!.attempts)
        assertEquals(1, q.readyToStart().size)
    }

    @Test
    fun nonRetryableFailureIsImmediatelyTerminal() = runBlocking {
        val (q, _, _) = queue()
        q.enqueue("com.a", "u")
        q.markDownloading("com.a")
        assertEquals(DownloadState.FAILED, q.markFailed("com.a", "HTTP 404", retryable = false))
        assertEquals("HTTP 404", q.get("com.a")!!.lastError)
    }

    // --- pause / resume / cancel -------------------------------------------

    @Test
    fun pauseKeepsProgressAndResumeRequeues() = runBlocking {
        val (q, _, _) = queue()
        q.enqueue("com.a", "u")
        q.markDownloading("com.a")
        q.progress("com.a", bytes = 500, totalBytes = 1_000)
        assertTrue(q.pause("com.a"))
        val paused = q.get("com.a")!!
        assertEquals(DownloadState.PAUSED, paused.state)
        assertEquals(500, paused.bytesDownloaded)
        assertTrue(q.readyToStart().isEmpty())
        assertTrue(q.resume("com.a"))
        val resumed = q.get("com.a")!!
        assertEquals(DownloadState.QUEUED, resumed.state)
        assertEquals(500, resumed.bytesDownloaded) // Range resume keeps bytes
        assertEquals(1, q.readyToStart().size)
    }

    @Test
    fun cancelIsTerminalUntilFreshEnqueue() = runBlocking {
        val (q, _, _) = queue()
        q.enqueue("com.a", "u")
        assertTrue(q.cancel("com.a"))
        assertEquals(DownloadState.CANCELLED, q.get("com.a")!!.state)
        assertFalse(q.cancel("com.a")) // already terminal
        assertTrue(q.readyToStart().isEmpty())
        assertEquals(EnqueueResult.ADDED, q.enqueue("com.a", "u"))
        assertEquals(DownloadState.QUEUED, q.get("com.a")!!.state)
    }

    @Test
    fun onlyActiveStatesCanBePaused() = runBlocking {
        val (q, _, _) = queue()
        q.enqueue("com.a", "u")
        assertTrue(q.cancel("com.a"))
        assertFalse(q.pause("com.a"))
        assertFalse(q.resume("com.a"))
    }

    // --- process-death recovery --------------------------------------------

    @Test
    fun loadingRequeuesInterruptedDownloadingTasks() = runBlocking {
        val store = FakeStore()
        store.tasks = listOf(
            DownloadTask(
                packageName = "com.a",
                url = "u",
                state = DownloadState.DOWNLOADING,
                bytesDownloaded = 700,
                totalBytes = 1_000,
                attempts = 1,
            ),
            DownloadTask(packageName = "com.b", url = "u2", state = DownloadState.PAUSED),
            DownloadTask(packageName = "com.c", url = "u3", state = DownloadState.FAILED),
        )
        val clock = FixedClock(5L)
        val q = DownloadQueue(store, clock = clock)
        q.load()
        assertEquals(DownloadState.QUEUED, q.get("com.a")!!.state)
        assertEquals(700, q.get("com.a")!!.bytesDownloaded) // .part preserved
        assertEquals(1, q.get("com.a")!!.attempts)
        assertEquals(DownloadState.PAUSED, q.get("com.b")!!.state)
        assertEquals(DownloadState.FAILED, q.get("com.c")!!.state)
        assertEquals(1, q.readyToStart().size) // only com.a eligible now
    }

    @Test
    fun everyMutationIsPersisted() = runBlocking {
        val (q, store, _) = queue()
        val baseline = store.saves
        q.enqueue("com.a", "u")
        q.markDownloading("com.a")
        q.progress("com.a", 1, 10)
        q.markCompleted("com.a", 10)
        assertTrue(store.saves > baseline)
        // snapshot matches store
        assertEquals(store.tasks, q.snapshot())
    }

    @Test
    fun duplicateWhileDownloadingNeverStartsSecondTask() = runBlocking {
        val (q, _, _) = queue()
        q.enqueue("com.a", "u")
        q.markDownloading("com.a")
        // A second update request for the same package (e.g. double tap)
        // must not produce another queue entry or free slot usage.
        assertEquals(EnqueueResult.DUPLICATE, q.enqueue("com.a", "u"))
        assertEquals(1, q.snapshot().size)
        assertEquals(1, q.activeCount())
        assertTrue(q.readyToStart().isEmpty())
    }

    @Test
    fun clearRemovesOnlyTerminalTasks() = runBlocking {
        val (q, _, _) = queue()
        q.enqueue("com.a", "u")
        q.enqueue("com.b", "u2")
        q.markDownloading("com.a")
        q.markFailed("com.a", "x", retryable = false)
        assertFalse(q.clear("com.b")) // still queued
        assertTrue(q.clear("com.a"))
        assertNull(q.get("com.a"))
        assertNotNull(q.get("com.b"))
    }
}
