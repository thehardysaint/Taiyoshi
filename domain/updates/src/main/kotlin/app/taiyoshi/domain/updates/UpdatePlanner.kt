package app.taiyoshi.domain.updates

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.compatibility.CompatibilityRegistry
import app.taiyoshi.domain.compatibility.CompatibilityVerdict
import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.ExtensionId
import app.taiyoshi.domain.extensions.InstalledExtension
import app.taiyoshi.domain.extensions.InstalledReaderApp
import app.taiyoshi.domain.repositories.Repository

/** Per-extension update state shown in Installed/Update screens. */
enum class UpdateStatus {
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    /** Update exists but fails compatibility or trust checks — surfaced, not hidden. */
    UPDATE_BLOCKED,
    /** No index entry known for an installed extension. */
    NOT_IN_INDEX,
    /** No repository carries this extension's package. */
    UNKNOWN,
}

data class UpdateCandidate(
    val installed: InstalledExtension,
    val available: AvailableExtension,
    val repository: Repository,
    val status: UpdateStatus,
    val blockedReasons: List<String> = emptyList(),
    val compatibilityVerdicts: Map<ReaderForkKey, CompatibilityVerdict> = emptyMap(),
)

typealias ReaderForkKey = String

/**
 * Pure update-decision logic. Inputs are snapshots; no I/O, no clock —
 * every branch is unit-testable.
 *
 * Rules (in order):
 *  1. Index entry with a higher `versionCode` than the installed APK →
 *     candidate update.
 *  2. Equal/lower code → up to date (repository `code` is authoritative).
 *  3. Candidate whose repository is not user-trusted → blocked until trust
 *     is granted (never silently accepted).
 *  4. Candidate incompatible with every detected reader → blocked with
 *     the compatibility reasons attached.
 */
class UpdatePlanner(
    private val compatibilityRegistry: CompatibilityRegistry = CompatibilityRegistry(),
) {

    fun plan(
        installed: List<InstalledExtension>,
        availableByPackage: Map<String, AvailableExtension>,
        repositories: Map<String, Repository>,
        detectedReaders: List<InstalledReaderApp> = emptyList(),
    ): List<UpdateCandidate> {
        return installed.mapNotNull { ext ->
            val available = availableByPackage[ext.packageName] ?: return@mapNotNull UpdateCandidate(
                installed = ext,
                available = availableForUnknown(ext) ?: return@mapNotNull null,
                repository = repositories.values.firstOrNull { it.id.value == ext.packageName }
                    ?: return@mapNotNull null,
                status = UpdateStatus.NOT_IN_INDEX,
            )
            val repo = repositories[available.repositoryId] ?: return@mapNotNull null
            buildCandidate(ext, available, repo, detectedReaders)
        }
    }

    /** Decides the status of a single installed extension. */
    fun buildCandidate(
        installed: InstalledExtension,
        available: AvailableExtension,
        repository: Repository,
        detectedReaders: List<InstalledReaderApp> = emptyList(),
    ): UpdateCandidate {
        if (available.versionCode <= installed.versionCode) {
            return UpdateCandidate(installed, available, repository, UpdateStatus.UP_TO_DATE)
        }

        val blocked = mutableListOf<String>()
        if (!repository.userTrusted) {
            blocked += "Repository '${repository.name}' is not trusted yet"
        }

        val verdicts = linkedMapOf<ReaderForkKey, CompatibilityVerdict>()
        if (detectedReaders.isEmpty()) {
            blocked += "No compatible reader application detected"
        } else {
            var anyCompatible = false
            for (reader in detectedReaders) {
                val fork = app.taiyoshi.domain.compatibility.ReaderFork
                    .fromApplicationId(reader.packageName)
                val adapter = compatibilityRegistry.adapterFor(fork)
                val assessment = adapter.assess(available, app.taiyoshi.domain.compatibility
                    .CompatibilityContext(installedReader = reader, detectedReaders = detectedReaders,
                        installed = installed))
                verdicts[fork.name] = assessment.verdict
                if (assessment.isCompatible) anyCompatible = true
            }
            if (!anyCompatible) {
                blocked += "Not compatible with any detected reader"
            }
        }

        return UpdateCandidate(
            installed = installed,
            available = available,
            repository = repository,
            status = if (blocked.isEmpty()) UpdateStatus.UPDATE_AVAILABLE else UpdateStatus.UPDATE_BLOCKED,
            blockedReasons = blocked,
            compatibilityVerdicts = verdicts,
        )
    }

    /** Update candidates ready to be downloaded/installed. */
    fun installable(candidates: List<UpdateCandidate>): List<UpdateCandidate> =
        candidates.filter { it.status == UpdateStatus.UPDATE_AVAILABLE }

    /**
     * Status for a single installed extension, including the cases that
     * [plan] cannot represent as candidates (missing index entry).
     */
    fun statusOf(
        installed: InstalledExtension,
        availableByPackage: Map<String, AvailableExtension>,
        repositories: Map<String, Repository>,
        detectedReaders: List<InstalledReaderApp> = emptyList(),
    ): UpdateStatus {
        val available = availableByPackage[installed.packageName]
            ?: return UpdateStatus.NOT_IN_INDEX
        val repository = repositories[available.repositoryId]
            ?: return UpdateStatus.UNKNOWN
        return buildCandidate(installed, available, repository, detectedReaders).status
    }

    private fun availableForUnknown(installed: InstalledExtension): AvailableExtension? = null
}

/**
 * Builds the canonical download URL for an extension APK inside a
 * repository: `<repoUrl>/apk/<apkName>`.
 */
fun apkUrl(repositoryUrl: String, apkName: String): String =
    "${repositoryUrl.trimEnd('/')}/apk/${apkName}"

/** Result of planning an install: either ready-to-download or a failure. */
sealed interface InstallPlanResult {
    data class Ready(
        val candidate: UpdateCandidate,
        val url: String,
    ) : InstallPlanResult

    data class Rejected(val reason: String) : InstallPlanResult
}

fun planInstall(candidate: UpdateCandidate): InstallPlanResult = when (candidate.status) {
    UpdateStatus.UPDATE_AVAILABLE -> InstallPlanResult.Ready(
        candidate,
        // v2 indexes publish an absolute download URL (GitHub releases
        // etc.); legacy indexes fall back to <repo>/apk/<name>.
        candidate.available.apkUrl ?: apkUrl(candidate.repository.url, candidate.available.apkName),
    )
    UpdateStatus.UPDATE_BLOCKED -> InstallPlanResult.Rejected(
        candidate.blockedReasons.joinToString("; ").ifBlank { "Update is blocked" },
    )
    UpdateStatus.UP_TO_DATE -> InstallPlanResult.Rejected("Already up to date")
    UpdateStatus.NOT_IN_INDEX, UpdateStatus.UNKNOWN ->
        InstallPlanResult.Rejected("No downloadable entry in the index")
}

/** Identity helper used by presentation layers. */
fun UpdateCandidate.extensionId(): ExtensionId = installed.id
