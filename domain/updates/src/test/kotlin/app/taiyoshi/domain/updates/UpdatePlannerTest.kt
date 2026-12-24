package app.taiyoshi.domain.updates

import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.InstalledExtension
import app.taiyoshi.domain.extensions.InstalledReaderApp
import app.taiyoshi.domain.repositories.Repository
import app.taiyoshi.domain.repositories.RepositoryId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePlannerTest {

    private val planner = UpdatePlanner()

    private val repoId = RepositoryId.fromUrl("https://repo.example")

    private val trustedRepo = Repository(
        id = repoId,
        name = "Trusted",
        url = "https://repo.example",
        userTrusted = true,
    )

    private val untrustedRepo = trustedRepo.copy(userTrusted = false, name = "Untrusted")

    private fun installed(
        pkg: String = "eu.kanade.tachiyomi.extension.en.foo",
        versionCode: Long = 10,
    ) = InstalledExtension(
        packageName = pkg,
        versionName = "1.4.9",
        versionCode = versionCode,
        label = "Foo",
        signingFingerprints = listOf("aa".repeat(32)),
    )

    private fun available(
        pkg: String = "eu.kanade.tachiyomi.extension.en.foo",
        versionCode: Long = 11,
        versionName: String = "1.4.10",
        extensionLib: String? = "1.6",
    ) = AvailableExtension(
        packageName = pkg,
        name = "Foo",
        language = "en",
        versionName = versionName,
        versionCode = versionCode,
        apkName = "tachiyomi-en.foo-v1.4.10.apk",
        repositoryId = repoId.value,
        extensionLib = extensionLib,
    )

    private val mihonReader = InstalledReaderApp("app.mihon", "Mihon", "0.16", 16)

    @Test
    fun detectsUpToDate() {
        val candidate = planner.buildCandidate(
            installed = installed(versionCode = 11),
            available = available(versionCode = 11),
            repository = trustedRepo,
            detectedReaders = listOf(mihonReader),
        )
        assertEquals(UpdateStatus.UP_TO_DATE, candidate.status)
        assertTrue(candidate.blockedReasons.isEmpty())
    }

    @Test
    fun updateAvailableWhenTrustedAndCompatible() {
        val candidate = planner.buildCandidate(
            installed = installed(),
            available = available(),
            repository = trustedRepo,
            detectedReaders = listOf(mihonReader),
        )
        assertEquals(UpdateStatus.UPDATE_AVAILABLE, candidate.status)
        assertEquals(1, planner.installable(listOf(candidate)).size)
    }

    @Test
    fun blocksUntrustedRepository() {
        val candidate = planner.buildCandidate(
            installed = installed(),
            available = available(),
            repository = untrustedRepo,
            detectedReaders = listOf(mihonReader),
        )
        assertEquals(UpdateStatus.UPDATE_BLOCKED, candidate.status)
        assertTrue(candidate.blockedReasons.any { it.contains("not trusted") })
    }

    @Test
    fun blocksWhenNoReaderDetected() {
        val candidate = planner.buildCandidate(
            installed = installed(),
            available = available(),
            repository = trustedRepo,
            detectedReaders = emptyList(),
        )
        assertEquals(UpdateStatus.UPDATE_BLOCKED, candidate.status)
        assertTrue(candidate.blockedReasons.any { it.contains("No reader detected") })
    }

    @Test
    fun blocksWhenNoDetectedReaderIsCompatible() {
        // Only Mihon detected; extension declares lib 1.4 which Mihon's
        // evidenced SUPPORTED_LIB_VERSIONS=[1.6] does not load.
        val candidate = planner.buildCandidate(
            installed = installed(),
            available = available(extensionLib = "1.4"),
            repository = trustedRepo,
            detectedReaders = listOf(mihonReader),
        )
        assertEquals(UpdateStatus.UPDATE_BLOCKED, candidate.status)
        assertTrue(
            candidate.blockedReasons.any {
                it.contains("Incompatible") ||
                    it.contains("unverified") ||
                    it.contains("partially")
            },
        )
        assertEquals(
            app.taiyoshi.domain.compatibility.CompatibilityVerdict.INCOMPATIBLE,
            candidate.compatibilityVerdicts["MIHON"],
        )
    }

    @Test
    fun blocksLegacyIndexUpdatesWhenCompatibilityIsUnverified() {
        // No extensionLib (legacy index) + only J2K detected (band
        // unverified) → PARTIAL everywhere → blocked, never assumed ok.
        val j2k = InstalledReaderApp("eu.kanade.tachiyomi.j2k", "J2K", "1.0", 1)
        val candidate = planner.buildCandidate(
            installed = installed(),
            available = available(extensionLib = null),
            repository = trustedRepo,
            detectedReaders = listOf(j2k),
        )
        assertEquals(UpdateStatus.UPDATE_BLOCKED, candidate.status)
        assertTrue(
            candidate.blockedReasons.any {
                it.contains("Incompatible") ||
                    it.contains("unverified") ||
                    it.contains("partially")
            },
        )
    }

    @Test
    fun planOnlyIncludesInstalledWithIndexEntries() {
        val inIndex = installed(pkg = "eu.kanade.tachiyomi.extension.en.foo")
        val orphan = installed(pkg = "eu.kanade.tachiyomi.extension.en.orphan")
        val result = planner.plan(
            installed = listOf(inIndex, orphan),
            availableByPackage = mapOf(inIndex.packageName to available()),
            repositories = mapOf(repoId.value to trustedRepo),
            detectedReaders = listOf(mihonReader),
        )
        assertEquals(1, result.size)
        assertEquals(UpdateStatus.UPDATE_AVAILABLE, result.first().status)
    }

    @Test
    fun planInstallBuildsDownloadUrl() {
        val candidate = planner.buildCandidate(
            installed = installed(),
            available = available(),
            repository = trustedRepo,
            detectedReaders = listOf(mihonReader),
        )
        val plan = planInstall(candidate)
        assertTrue(plan is InstallPlanResult.Ready)
        assertEquals(
            "https://repo.example/apk/tachiyomi-en.foo-v1.4.10.apk",
            (plan as InstallPlanResult.Ready).url,
        )
    }

    @Test
    fun planInstallRejectsBlockedAndUpToDate() {
        val blocked = planner.buildCandidate(
            installed = installed(),
            available = available(),
            repository = untrustedRepo,
            detectedReaders = listOf(mihonReader),
        )
        assertTrue(planInstall(blocked) is InstallPlanResult.Rejected)

        val upToDate = planner.buildCandidate(
            installed = installed(versionCode = 99),
            available = available(),
            repository = trustedRepo,
            detectedReaders = listOf(mihonReader),
        )
        assertTrue(planInstall(upToDate) is InstallPlanResult.Rejected)
    }

    @Test
    fun statusOfHandlesMissingIndexEntry() {
        val status = planner.statusOf(
            installed = installed(),
            availableByPackage = emptyMap(),
            repositories = mapOf(repoId.value to trustedRepo),
            detectedReaders = listOf(mihonReader),
        )
        assertEquals(UpdateStatus.NOT_IN_INDEX, status)
    }

    @Test
    fun lowerOrEqualCodeIsNeverAnUpdate() {
        val candidate = planner.buildCandidate(
            installed = installed(versionCode = 11),
            available = available(versionCode = 10),
            repository = trustedRepo,
            detectedReaders = listOf(mihonReader),
        )
        assertEquals(UpdateStatus.UP_TO_DATE, candidate.status)
    }
}
