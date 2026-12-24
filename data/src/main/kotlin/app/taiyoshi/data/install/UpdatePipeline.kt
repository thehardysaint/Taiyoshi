package app.taiyoshi.data.install

import android.content.Context
import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.security.ApkValidator
import app.taiyoshi.domain.compatibility.CompatibilityVerdict
import app.taiyoshi.domain.updates.ArtifactAssessment
import app.taiyoshi.domain.updates.CertificateStatus
import app.taiyoshi.domain.updates.GateDecision
import app.taiyoshi.domain.updates.GateLevel
import app.taiyoshi.domain.updates.UpdateCandidate
import app.taiyoshi.domain.updates.UpdateEventKind
import app.taiyoshi.domain.updates.UpdateHistoryEntry
import app.taiyoshi.domain.updates.UpdateHistoryStore
import app.taiyoshi.domain.updates.ValidationGate
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * End-to-end update lifecycle glue: validate → gate → install → record.
 *
 * Every stage is observable through [UpdateHistoryStore] and every
 * security property is evaluated separately ([ArtifactAssessment]);
 * the gate decides what may proceed. A download is recorded as a
 * download — it is never reported as an installation.
 */
class UpdatePipeline(
    private val context: Context,
    private val history: UpdateHistoryStore,
    private val validator: ApkValidator = ApkValidator(),
    private val installer: PackageInstallCoordinator = PackageInstallCoordinator(context),
    private val now: () -> Long = System::currentTimeMillis,
) {

    data class ValidatedUpdate(
        val assessment: ArtifactAssessment,
        val decision: GateDecision,
        val file: File,
    )

    /**
     * Validates a downloaded APK against the candidate and computes the
     * gate decision for [level]. Never throws; validation failures come
     * back as a BLOCKED decision with the problem list.
     */
    suspend fun validate(
        file: File,
        candidate: UpdateCandidate,
        compatibility: CompatibilityVerdict,
        compatibilitySubject: String?,
        level: GateLevel,
        certificateChangeApproved: Boolean = false,
        unverifiedCompatibilityAccepted: Boolean = false,
    ): ValidatedUpdate = withContext(Dispatchers.IO) {
        val expected = candidate.available
        val known = candidate.installed.signingFingerprints.toSet()

        val expectation = ApkValidator.Expectation(
            expectedPackage = expected.packageName,
            expectedVersionCode = expected.versionCode,
            knownFingerprints = known,
            requireKnownCertificate = false, // gate interprets CertificateStatus itself
        )
        val result = validator.validate(file, expectation)

        val assessment = when (result) {
            is TaiyoshiResult.Error -> ArtifactAssessment(
                packageName = expected.packageName,
                expectedVersionCode = expected.versionCode,
                expectedVersionName = expected.versionName.ifBlank { null },
                actualVersionCode = null,
                actualVersionName = null,
                sha256 = "",
                sizeBytes = file.length(),
                structurallyValid = false,
                identityVerified = false,
                certificateStatus = CertificateStatus.NONE_KNOWN,
                repositoryTrusted = candidate.repository.userTrusted,
                compatibility = compatibility,
                compatibilitySubject = compatibilitySubject,
                certificateChangeApproved = certificateChangeApproved,
                unverifiedCompatibilityAccepted = unverifiedCompatibilityAccepted,
                problems = listOf(result.failure.message),
            )
            is TaiyoshiResult.Success -> {
                val report = result.value
                val certStatus = when {
                    known.isEmpty() -> CertificateStatus.NONE_KNOWN
                    report.certificateWasKnown -> CertificateStatus.MATCHED
                    else -> CertificateStatus.CHANGED_REQUIRES_APPROVAL
                }
                val identityOk = report.versionCode?.toLong() == expected.versionCode &&
                    report.packageName == expected.packageName
                ArtifactAssessment(
                    packageName = report.packageName,
                    expectedVersionCode = expected.versionCode,
                    expectedVersionName = expected.versionName.ifBlank { null },
                    actualVersionCode = report.versionCode?.toLong(),
                    actualVersionName = report.versionName,
                    sha256 = report.sha256,
                    sizeBytes = file.length(),
                    structurallyValid = true,
                    identityVerified = identityOk,
                    certificateStatus = certStatus,
                    repositoryTrusted = candidate.repository.userTrusted,
                    compatibility = compatibility,
                    compatibilitySubject = compatibilitySubject,
                    certificateChangeApproved = certificateChangeApproved,
                    unverifiedCompatibilityAccepted = unverifiedCompatibilityAccepted,
                    problems = if (identityOk) {
                        emptyList()
                    } else {
                        listOf(
                            "Version code mismatch: index says ${expected.versionCode}, " +
                                "APK says ${report.versionCode}",
                        )
                    },
                )
            }
        }

        val decision = ValidationGate.evaluate(assessment, level)
        record(
            expected.packageName,
            if (decision == GateDecision.Allowed) {
                UpdateEventKind.VALIDATED
            } else {
                UpdateEventKind.VALIDATION_FAILED
            },
            describe(assessment, decision),
        )
        ValidatedUpdate(assessment, decision, file)
    }

    /**
     * Hands a validated APK to PackageInstaller and suspends for the
     * platform-confirmed result. History records INSTALL_REQUESTED
     * first, then exactly one terminal event.
     */
    suspend fun install(
        file: File,
        candidate: UpdateCandidate,
        onPendingUserAction: (android.content.Intent) -> Unit,
    ): InstallResult {
        val pkg = candidate.available.packageName
        record(pkg, UpdateEventKind.INSTALL_REQUESTED, "handed to PackageInstaller")
        val result = installer.install(file, pkg, onPendingUserAction = onPendingUserAction)
        when (result.kind) {
            InstallResultKind.SUCCESS ->
                record(pkg, UpdateEventKind.INSTALLED, "platform confirmed installation")
            InstallResultKind.CANCELLED ->
                record(pkg, UpdateEventKind.CANCELLED, "user cancelled installation")
            else ->
                record(
                    pkg,
                    UpdateEventKind.INSTALL_FAILED,
                    "${result.kind}: ${result.message}",
                )
        }
        return result
    }

    /** Permission gate for the install step. */
    fun canInstall(): Boolean = installer.canInstall()

    fun permissionSettingsIntent(): android.content.Intent = installer.permissionSettingsIntent()

    private fun describe(assessment: ArtifactAssessment, decision: GateDecision): String =
        buildString {
            append("props=").append(assessment.properties().filterValues { it }.keys)
            when (decision) {
                GateDecision.Allowed -> append(" → allowed")
                is GateDecision.Blocked -> append(" → blocked: ")
                    .append(decision.reasons.joinToString("; "))
                is GateDecision.RequiresConfirmation -> append(" → needs confirmation: ")
                    .append(decision.reasons.joinToString("; "))
            }
        }

    private suspend fun record(pkg: String, kind: UpdateEventKind, detail: String) {
        history.record(
            UpdateHistoryEntry(
                packageName = pkg,
                kind = kind,
                detail = detail,
                at = now(),
            ),
        )
    }
}
