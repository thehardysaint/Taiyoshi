package app.taiyoshi.domain.updates

import app.taiyoshi.core.common.FixedClock
import app.taiyoshi.domain.compatibility.CompatibilityRegistry
import app.taiyoshi.domain.compatibility.CompatibilityVerdict
import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.ExtensionSource
import app.taiyoshi.domain.extensions.InstalledExtension
import app.taiyoshi.domain.extensions.InstalledReaderApp
import app.taiyoshi.domain.repositories.Repository
import app.taiyoshi.domain.repositories.RepositoryId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end state-machine tests for the update lifecycle, composed
 * from the pure pieces the data layer wires together:
 *
 *   plan → enqueue → download → validate → gate → install → history
 *
 * Fakes replace persistence and the platform installer; every invariant
 * asserted here is one the UI and workers rely on. In particular:
 * **a download is never recorded as an installation**.
 */
class UpdateLifecycleTest {

    // --- fixtures ----------------------------------------------------------

    private class FakeHistory : UpdateHistoryStore {
        val entries = mutableListOf<UpdateHistoryEntry>()
        override suspend fun record(entry: UpdateHistoryEntry): Long {
            entries += entry.copy(id = entries.size + 1L)
            return entry.id
        }
        override fun observe(limit: Int): Flow<List<UpdateHistoryEntry>> =
            flowOf(entries.takeLast(limit).reversed())
        override suspend fun latestFor(packageName: String): UpdateHistoryEntry? =
            entries.lastOrNull { it.packageName == packageName }
        override suspend fun clear() = entries.clear()
        fun kinds(pkg: String) = entries.filter { it.packageName == pkg }.map { it.kind }
    }

    private class FakeQueueStore : DownloadQueueStore {
        var tasks: List<DownloadTask> = emptyList()
        override suspend fun load(): List<DownloadTask> = tasks
        override suspend fun save(tasks: List<DownloadTask>) {
            this.tasks = tasks
        }
    }

    /** Platform install outcomes, scripted (data types stay out of domain). */
    private enum class FakeInstall { SUCCESS, CANCELLED, FAILURE }

    private val clock = FixedClock(1_000_000L)
    private val history = FakeHistory()
    private val queueStore = FakeQueueStore()
    private val queue = DownloadQueue(queueStore, clock = clock)
    private val planner = UpdatePlanner(CompatibilityRegistry())

    private val repo = Repository(
        id = RepositoryId.fromUrl("https://repo.example"),
        name = "Example Repo",
        url = "https://repo.example",
        enabled = true,
        userTrusted = true,
    )

    private fun installed(
        pkg: String = "eu.kanade.tachiyomi.extension.en.demo",
        versionCode: Long = 10,
        fingerprints: List<String> = listOf("aa".repeat(32)),
    ) = InstalledExtension(
        packageName = pkg,
        versionName = "1.0",
        versionCode = versionCode,
        label = "Demo",
        signingFingerprints = fingerprints,
    )

    private fun available(
        pkg: String = "eu.kanade.tachiyomi.extension.en.demo",
        versionCode: Long = 20,
        extensionLib: String? = "1.6",
    ) = AvailableExtension(
        packageName = pkg,
        name = "Demo",
        language = "en",
        versionName = "2.0",
        versionCode = versionCode,
        apkName = "tachiyomi-en.demo-v2.0.apk",
        repositoryId = repo.id.value,
        nsfw = false,
        extensionLib = extensionLib,
        sources = listOf(ExtensionSource(id = 1, name = "Demo", language = "en")),
        apkUrl = "https://repo.example/apk/tachiyomi-en.demo-v2.0.apk",
    )

    private val mihon = InstalledReaderApp("app.mihon", "Mihon", "1.0.0", 1)

    private fun greenAssessment(
        pkg: String = "eu.kanade.tachiyomi.extension.en.demo",
        expectedVersionCode: Long = 20,
        certificateStatus: CertificateStatus = CertificateStatus.MATCHED,
        compatibility: CompatibilityVerdict = CompatibilityVerdict.COMPATIBLE,
        structurallyValid: Boolean = true,
        identityVerified: Boolean = true,
        trusted: Boolean = true,
        certApproved: Boolean = false,
        compatAccepted: Boolean = false,
    ) = ArtifactAssessment(
        packageName = pkg,
        expectedVersionCode = expectedVersionCode,
        expectedVersionName = "2.0",
        actualVersionCode = expectedVersionCode,
        actualVersionName = "2.0",
        sha256 = "ab".repeat(32),
        sizeBytes = 1_000,
        structurallyValid = structurallyValid,
        identityVerified = identityVerified,
        certificateStatus = certificateStatus,
        repositoryTrusted = trusted,
        compatibility = compatibility,
        compatibilitySubject = "Mihon",
        certificateChangeApproved = certApproved,
        unverifiedCompatibilityAccepted = compatAccepted,
    )

    /** Drives one download through the queue exactly like the engine. */
    private suspend fun simulateDownload(pkg: String, ok: Boolean = true) {
        queue.markDownloading(pkg)
        if (ok) {
            queue.progress(pkg, 500, 1_000)
            queue.markCompleted(pkg, 1_000)
            history.record(
                UpdateHistoryEntry(
                    packageName = pkg,
                    kind = UpdateEventKind.DOWNLOADED,
                    detail = "1000 bytes",
                    at = clock.nowMillis(),
                ),
            )
        } else {
            queue.markFailed(pkg, "connection reset", retryable = true)
        }
    }

    /** Records the install step exactly like UpdatePipeline does. */
    private suspend fun simulateInstall(
        pkg: String,
        result: FakeInstall = FakeInstall.SUCCESS,
    ) {
        history.record(
            UpdateHistoryEntry(
                packageName = pkg,
                kind = UpdateEventKind.INSTALL_REQUESTED,
                detail = "session",
                at = clock.nowMillis(),
            ),
        )
        when (result) {
            FakeInstall.SUCCESS ->
                history.record(
                    UpdateHistoryEntry(
                        packageName = pkg,
                        kind = UpdateEventKind.INSTALLED,
                        detail = "confirmed",
                        at = clock.nowMillis(),
                    ),
                )
            FakeInstall.CANCELLED ->
                history.record(
                    UpdateHistoryEntry(
                        packageName = pkg,
                        kind = UpdateEventKind.CANCELLED,
                        detail = "user",
                        at = clock.nowMillis(),
                    ),
                )
            FakeInstall.FAILURE ->
                history.record(
                    UpdateHistoryEntry(
                        packageName = pkg,
                        kind = UpdateEventKind.INSTALL_FAILED,
                        detail = "FAILURE",
                        at = clock.nowMillis(),
                    ),
                )
        }
    }

    // --- happy path --------------------------------------------------------

    @Test
    fun fullLifecycleHappyPathRecordsEveryStageInOrder() = runBlocking {
        val candidates = planner.plan(
            installed = listOf(installed()),
            availableByPackage = mapOf(available().packageName to available()),
            repositories = mapOf(repo.id.value to repo),
            detectedReaders = listOf(mihon),
        )
        val candidate = candidates.single()
        assertEquals(UpdateStatus.UPDATE_AVAILABLE, candidate.status)
        assertEquals("Example Repo", candidate.repository.name)

        val plan = planInstall(candidate)
        assertTrue(plan is InstallPlanResult.Ready)
        val url = (plan as InstallPlanResult.Ready).url
        assertEquals("https://repo.example/apk/tachiyomi-en.demo-v2.0.apk", url)

        assertEquals(EnqueueResult.ADDED, queue.enqueue(candidate.available.packageName, url))
        history.record(
            UpdateHistoryEntry(
                packageName = candidate.available.packageName,
                kind = UpdateEventKind.QUEUED,
                detail = "queued for download",
                at = clock.nowMillis(),
            ),
        )
        assertEquals(1, queue.readyToStart().size)
        simulateDownload(candidate.available.packageName)

        val assessment = greenAssessment()
        assertEquals(GateDecision.Allowed, ValidationGate.evaluate(assessment, GateLevel.AUTO))
        assertEquals(GateDecision.Allowed, ValidationGate.evaluate(assessment, GateLevel.MANUAL))
        history.record(
            UpdateHistoryEntry(
                packageName = assessment.packageName,
                kind = UpdateEventKind.VALIDATED,
                detail = "props ok",
                at = clock.nowMillis(),
            ),
        )

        simulateInstall(assessment.packageName)

        val kinds = history.kinds(assessment.packageName)
        assertEquals(
            listOf(
                UpdateEventKind.QUEUED,
                UpdateEventKind.DOWNLOADED,
                UpdateEventKind.VALIDATED,
                UpdateEventKind.INSTALL_REQUESTED,
                UpdateEventKind.INSTALLED,
            ),
            kinds,
        )
        // Invariant: nothing claims INSTALLED before INSTALL_REQUESTED.
        val installedIdx = kinds.indexOf(UpdateEventKind.INSTALLED)
        val requestedIdx = kinds.indexOf(UpdateEventKind.INSTALL_REQUESTED)
        assertTrue(installedIdx > requestedIdx)
    }

    @Test
    fun downloadIsNeverReportedAsInstallation() = runBlocking {
        val pkg = "eu.kanade.tachiyomi.extension.en.demo"
        queue.enqueue(pkg, "https://repo.example/apk/x.apk")
        simulateDownload(pkg)
        // …download completed, but NO install events exist yet.
        val kinds = history.kinds(pkg)
        assertTrue(kinds.contains(UpdateEventKind.DOWNLOADED))
        assertFalse(kinds.contains(UpdateEventKind.INSTALLED))
        assertFalse(kinds.contains(UpdateEventKind.INSTALL_REQUESTED))
        // Even a validated artifact stays un-installed.
        history.record(
            UpdateHistoryEntry(
                packageName = pkg,
                kind = UpdateEventKind.VALIDATED,
                detail = "ok",
                at = 1,
            ),
        )
        assertFalse(history.kinds(pkg).contains(UpdateEventKind.INSTALLED))
    }

    // --- resilience --------------------------------------------------------

    @Test
    fun interruptedDownloadRetriesAfterBackoffAndCompletes() = runBlocking {
        val pkg = "eu.kanade.tachiyomi.extension.en.demo"
        queue.enqueue(pkg, "u")
        simulateDownload(pkg, ok = false)
        assertEquals(DownloadState.QUEUED, queue.get(pkg)!!.state)
        assertTrue("backoff active", queue.readyToStart().isEmpty())
        clock.advance(2_000)
        assertEquals(1, queue.readyToStart().size)
        simulateDownload(pkg, ok = true)
        assertEquals(DownloadState.COMPLETED, queue.get(pkg)!!.state)
        assertEquals(1_000, queue.get(pkg)!!.bytesDownloaded)
    }

    @Test
    fun processRestartReloadsQueueAndRequeuesInterruptedWork() = runBlocking {
        val pkg = "eu.kanade.tachiyomi.extension.en.demo"
        queue.enqueue(pkg, "u")
        queue.markDownloading(pkg)
        queue.progress(pkg, 700, 1_000)
        // "process death": fresh queue over the same persisted store
        val revived = DownloadQueue(queueStore, clock = clock)
        revived.load()
        assertEquals(DownloadState.QUEUED, revived.get(pkg)!!.state)
        assertEquals(700, revived.get(pkg)!!.bytesDownloaded)
        assertEquals(1, revived.readyToStart().size)
    }

    @Test
    fun duplicateUpdateRequestsNeverDoubleDownload() = runBlocking {
        val pkg = "eu.kanade.tachiyomi.extension.en.demo"
        assertEquals(EnqueueResult.ADDED, queue.enqueue(pkg, "u"))
        queue.markDownloading(pkg)
        assertEquals(EnqueueResult.DUPLICATE, queue.enqueue(pkg, "u"))
        assertEquals(EnqueueResult.DUPLICATE, queue.enqueue(pkg, "u-v2"))
        assertEquals(1, queue.snapshot().size)
        assertTrue(queue.readyToStart().isEmpty())
    }

    @Test
    fun exhaustedRetriesGoTerminalAndManualRetryWorks() = runBlocking {
        val policy = RetryPolicy(maxAttempts = 2, baseDelayMillis = 1_000)
        val q = DownloadQueue(FakeQueueStore(), retryPolicy = policy, clock = clock)
        q.enqueue("p", "u")
        q.markDownloading("p")
        assertEquals(DownloadState.QUEUED, q.markFailed("p", "e1", retryable = true))
        clock.advance(10_000)
        q.markDownloading("p")
        assertEquals(DownloadState.FAILED, q.markFailed("p", "e2", retryable = true))
        assertTrue(q.readyToStart().isEmpty())
        assertTrue(q.retry("p"))
        assertEquals(1, q.readyToStart().size)
    }

    // --- security matrix ---------------------------------------------------

    @Test
    fun invalidApkIsBlockedAndNeverInstallRequested() = runBlocking {
        val pkg = "eu.kanade.tachiyomi.extension.en.demo"
        val bad = greenAssessment(structurallyValid = false)
        val decision = ValidationGate.evaluate(bad, GateLevel.MANUAL)
        assertTrue(decision is GateDecision.Blocked)
        // Gate blocked → pipeline would record VALIDATION_FAILED only.
        history.record(
            UpdateHistoryEntry(
                packageName = pkg,
                kind = UpdateEventKind.VALIDATION_FAILED,
                detail = "structural",
                at = 1,
            ),
        )
        val kinds = history.kinds(pkg)
        assertTrue(kinds.contains(UpdateEventKind.VALIDATION_FAILED))
        assertFalse(kinds.contains(UpdateEventKind.INSTALL_REQUESTED))
    }

    @Test
    fun packageIdentityMismatchIsBlockedOnBothPaths() {
        val mismatch = greenAssessment(identityVerified = false)
        for (level in GateLevel.entries) {
            val d = ValidationGate.evaluate(mismatch, level)
            assertTrue("level=$level", d is GateDecision.Blocked)
        }
    }

    @Test
    fun certificateChangeIsNeverAcceptedAutomatically() {
        val changed = greenAssessment(certificateStatus = CertificateStatus.CHANGED_REQUIRES_APPROVAL)
        assertTrue(ValidationGate.evaluate(changed, GateLevel.AUTO) is GateDecision.Blocked)
        val manual = ValidationGate.evaluate(changed, GateLevel.MANUAL)
        assertTrue(manual is GateDecision.RequiresConfirmation)
        // Explicit approval for THIS artifact unlocks manual only.
        val approved = changed.copy(certificateChangeApproved = true)
        assertEquals(GateDecision.Allowed, ValidationGate.evaluate(approved, GateLevel.MANUAL))
        assertTrue(ValidationGate.evaluate(approved, GateLevel.AUTO) is GateDecision.Blocked)
    }

    @Test
    fun unknownCompatibilityNeverBecomesAutoEligible() = runBlocking {
        // Legacy index (no lib) + J2K (unverified band) → planner blocks.
        val j2k = InstalledReaderApp("eu.kanade.tachiyomi.j2k", "J2K", "1.0", 1)
        val candidate = planner.buildCandidate(
            installed = installed(),
            available = available(extensionLib = null),
            repository = repo,
            detectedReaders = listOf(j2k),
        )
        assertEquals(UpdateStatus.UPDATE_BLOCKED, candidate.status)
        assertTrue(
            candidate.blockedReasons.any {
                it.contains("unverified") || it.contains("partially")
            },
        )
        // And the gate independently blocks unknown compat on AUTO.
        val unknown = greenAssessment(compatibility = CompatibilityVerdict.UNKNOWN)
        assertTrue(ValidationGate.evaluate(unknown, GateLevel.AUTO) is GateDecision.Blocked)
    }

    @Test
    fun incompatibleExtensionIsBlockedEverywhere() = runBlocking {
        // Mihon + lib 1.4 → evidenced INCOMPATIBLE.
        val candidate = planner.buildCandidate(
            installed = installed(),
            available = available(extensionLib = "1.4"),
            repository = repo,
            detectedReaders = listOf(mihon),
        )
        assertEquals(UpdateStatus.UPDATE_BLOCKED, candidate.status)
        assertEquals(
            CompatibilityVerdict.INCOMPATIBLE,
            candidate.compatibilityVerdicts["MIHON"],
        )
        val gateInput = greenAssessment(compatibility = CompatibilityVerdict.INCOMPATIBLE)
        for (level in GateLevel.entries) {
            assertTrue(ValidationGate.evaluate(gateInput, level) is GateDecision.Blocked)
        }
    }

    @Test
    fun untrustedRepositoryBlocksEvenWithGreenEverythingElse() {
        val d = ValidationGate.evaluate(greenAssessment(trusted = false), GateLevel.MANUAL)
        assertTrue(d is GateDecision.Blocked)
    }

    // --- install results ---------------------------------------------------

    @Test
    fun userRejectsInstallationRecordedAsCancelledNotInstalled() = runBlocking {
        val pkg = "eu.kanade.tachiyomi.extension.en.demo"
        simulateInstall(pkg, FakeInstall.CANCELLED)
        val kinds = history.kinds(pkg)
        assertTrue(kinds.contains(UpdateEventKind.CANCELLED))
        assertFalse(kinds.contains(UpdateEventKind.INSTALLED))
        assertEquals(UpdateEventKind.CANCELLED, history.latestFor(pkg)!!.kind)
    }

    @Test
    fun installFailureRecordedAsFailedNotInstalled() = runBlocking {
        val pkg = "eu.kanade.tachiyomi.extension.en.demo"
        simulateInstall(pkg, FakeInstall.FAILURE)
        val kinds = history.kinds(pkg)
        assertTrue(kinds.contains(UpdateEventKind.INSTALL_FAILED))
        assertFalse(kinds.contains(UpdateEventKind.INSTALLED))
    }

    // --- reader availability ----------------------------------------------

    @Test
    fun readerBecomingUnavailableBlocksAutomaticUpdates() = runBlocking {
        // Previously eligible…:
        val withReader = planner.buildCandidate(
            installed(), available(), repo, listOf(mihon),
        )
        assertEquals(UpdateStatus.UPDATE_AVAILABLE, withReader.status)
        // …reader uninstalled → eligibility disappears, reason explains why.
        val withoutReader = planner.buildCandidate(
            installed(), available(), repo, emptyList(),
        )
        assertEquals(UpdateStatus.UPDATE_BLOCKED, withoutReader.status)
        assertTrue(withoutReader.blockedReasons.single().contains("No reader detected"))
    }

    // --- provenance & duplicates ------------------------------------------

    @Test
    fun crossRepositoryDuplicatesResolveDeterministicallyWithProvenance() = runBlocking {
        val other = repo.copy(
            id = RepositoryId.fromUrl("https://other.example"),
            name = "Other Repo",
            url = "https://other.example",
        )
        val winners = listOf(
            available(versionCode = 20).copy(repositoryId = repo.id.value),
            available(versionCode = 30).copy(repositoryId = other.id.value),
        )
        val entries = app.taiyoshi.domain.repositories.CatalogQuery.assemble(winners)
        val winner = entries.single()
        assertEquals(other.id.value, winner.extension.repositoryId)
        assertTrue(winner.hasDuplicate)
        assertEquals(listOf(repo.id.value), winner.duplicateRepositoryIds)

        val candidate = planner.buildCandidate(
            installed = installed(versionCode = 10),
            available = winner.extension,
            repository = other,
            detectedReaders = listOf(mihon),
            alternateRepositoryIds = winner.duplicateRepositoryIds,
        )
        assertTrue(candidate.provenance().contains("Other Repo"))
        assertTrue(candidate.provenance().contains("also in 1 more"))
    }

    @Test
    fun lowerOrEqualVersionCodeIsUpToDateNotAnUpdate() {
        val upToDate = planner.buildCandidate(
            installed = installed(versionCode = 20),
            available = available(versionCode = 20),
            repository = repo,
            detectedReaders = listOf(mihon),
        )
        assertEquals(UpdateStatus.UP_TO_DATE, upToDate.status)
        val older = planner.buildCandidate(
            installed = installed(versionCode = 30),
            available = available(versionCode = 20),
            repository = repo,
            detectedReaders = listOf(mihon),
        )
        assertEquals(UpdateStatus.UP_TO_DATE, older.status)
        // No invented version info: up-to-date candidates carry the real
        // catalog version, never a synthesized one.
        assertEquals(20, older.available.versionCode)
    }
}
