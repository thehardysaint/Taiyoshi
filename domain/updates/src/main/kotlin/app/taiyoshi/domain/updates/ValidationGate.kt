package app.taiyoshi.domain.updates

import app.taiyoshi.domain.compatibility.CompatibilityVerdict

/**
 * The five DISTINCT security properties of a downloaded update.
 * A green flag in one row says nothing about the others — a valid
 * archive is not proof that its code is safe, a matching signer is not
 * proof the repository is trusted, and so on.
 */
enum class SecurityProperty {
    /** Archive opens, required entries present, manifest parses. */
    STRUCTURAL_INTEGRITY,
    /** Package id + version match what the repository index promised. */
    IDENTITY_VERIFIED,
    /** Signing certificate continuity with the installed build. */
    SIGNER_MATCHED,
    /** The user has explicitly trusted the providing repository. */
    REPOSITORY_TRUSTED,
    /** Compatibility engine says the selected reader accepts it. */
    COMPATIBILITY_VERIFIED,
}

/** Result of comparing a downloaded APK's signer with known history. */
enum class CertificateStatus {
    /** Signer matches the currently installed build. */
    MATCHED,
    /** Installed build has no recorded certificates (first install). */
    NONE_KNOWN,
    /**
     * Signer differs from the installed build — must never be accepted
     * automatically; requires an explicit, per-artifact user approval.
     */
    CHANGED_REQUIRES_APPROVAL,
}

/**
 * Everything known about one downloaded artifact, kept as separate
 * facts rather than a single "ok" boolean.
 */
data class ArtifactAssessment(
    val packageName: String,
    /** Index-promised identity — never invented when missing. */
    val expectedVersionCode: Long?,
    val expectedVersionName: String?,
    val actualVersionCode: Long?,
    val actualVersionName: String?,
    val sha256: String,
    val sizeBytes: Long,
    val structurallyValid: Boolean,
    val identityVerified: Boolean,
    val certificateStatus: CertificateStatus,
    val repositoryTrusted: Boolean,
    val compatibility: CompatibilityVerdict,
    /** Reader name the compatibility verdict was computed against. */
    val compatibilitySubject: String? = null,
    /** User explicitly approved a certificate change for THIS artifact. */
    val certificateChangeApproved: Boolean = false,
    /** User explicitly accepted an unverified-compatibility update. */
    val unverifiedCompatibilityAccepted: Boolean = false,
    val problems: List<String> = emptyList(),
) {
    fun property(name: SecurityProperty): Boolean = when (name) {
        SecurityProperty.STRUCTURAL_INTEGRITY -> structurallyValid
        SecurityProperty.IDENTITY_VERIFIED -> identityVerified
        SecurityProperty.SIGNER_MATCHED ->
            certificateStatus == CertificateStatus.MATCHED ||
            certificateStatus == CertificateStatus.NONE_KNOWN
        SecurityProperty.REPOSITORY_TRUSTED -> repositoryTrusted
        SecurityProperty.COMPATIBILITY_VERIFIED ->
            compatibility == CompatibilityVerdict.COMPATIBLE
    }

    fun properties(): Map<SecurityProperty, Boolean> =
        SecurityProperty.entries.associateWith { property(it) }
}

/** How an update may proceed right now. */
enum class GateLevel {
    /** Automatic path (background checks, auto-download): strictest. */
    AUTO,
    /** User explicitly tapped Update: unknowns allowed only with confirmation. */
    MANUAL,
}

sealed interface GateDecision {
    /** Proceed to install (possibly after the UI obtained confirmations). */
    data object Allowed : GateDecision

    /**
     * Hard stop: incompatible/unsupported, structural or identity
     * failure, untrusted repository. No confirmation path exists.
     */
    data class Blocked(val reasons: List<String>) : GateDecision

    /**
     * The MANUAL path may proceed only after the user explicitly
     * confirms each reason (cert change, unverified compatibility).
     * Never returned for [GateLevel.AUTO].
     */
    data class RequiresConfirmation(val reasons: List<String>) : GateDecision
}

/**
 * Pre-installation gate. Rules:
 *
 *  1. Structural or identity failure → Blocked (always).
 *  2. Repository not user-trusted → Blocked (trust is a user decision
 *     made in Repositories, never implied by a successful download).
 *  3. Compatibility INCOMPATIBLE/UNSUPPORTED → Blocked (always).
 *  4. Certificate change without per-artifact approval → Blocked on
 *     AUTO, RequiresConfirmation on MANUAL.
 *  5. Compatibility UNKNOWN/PARTIAL → Blocked on AUTO, RequiresConfirmation
 *     on MANUAL — unknown is never silently compatible.
 *  6. Everything green → Allowed.
 */
object ValidationGate {

    fun evaluate(assessment: ArtifactAssessment, level: GateLevel): GateDecision {
        val hard = mutableListOf<String>()
        if (!assessment.structurallyValid) {
            hard += assessment.problems
            if (hard.isEmpty()) hard += "APK failed structural validation"
        }
        if (!assessment.identityVerified) {
            hard += buildString {
                append("Package identity mismatch")
                assessment.expectedVersionCode?.let {
                    append(" (index says v").append(it).append(')')
                }
                assessment.actualVersionCode?.let {
                    append(", APK says v").append(it)
                }
            }
        }
        if (!assessment.repositoryTrusted) {
            hard += "Repository is not trusted — grant trust before updating"
        }
        when (assessment.compatibility) {
            CompatibilityVerdict.INCOMPATIBLE, CompatibilityVerdict.UNSUPPORTED -> {
                val subject = assessment.compatibilitySubject ?: "the selected reader"
                val label = when (assessment.compatibility) {
                    CompatibilityVerdict.UNSUPPORTED -> "unsupported"
                    else -> "incompatible"
                }
                hard += "Extension is $label for $subject"
            }
            else -> Unit
        }
        if (hard.isNotEmpty()) return GateDecision.Blocked(hard)

        // Outstanding confirmations. Per-artifact manual approvals only
        // count on the MANUAL path — the AUTO path never consumes them.
        val certChanged =
            assessment.certificateStatus == CertificateStatus.CHANGED_REQUIRES_APPROVAL
        val compatUnverified = assessment.compatibility != CompatibilityVerdict.COMPATIBLE
        val subject = assessment.compatibilitySubject ?: "the selected reader"
        val certMessage = "Signing certificate changed — review and approve explicitly"
        val compatMessage = when (assessment.compatibility) {
            CompatibilityVerdict.UNKNOWN ->
                "Compatibility with $subject is unknown — confirm to proceed anyway"
            CompatibilityVerdict.PARTIAL ->
                "Compatibility with $subject is only partially verified — confirm to proceed"
            else -> "Compatibility could not be verified" // unreachable: hard-blocked above
        }

        if (level == GateLevel.AUTO) {
            // Strict: no manual flags apply. Unknown signer continuity or
            // unverified compatibility blocks background eligibility.
            val autoBlocks = buildList {
                if (certChanged) add(certMessage)
                if (compatUnverified) add(compatMessage)
            }
            return if (autoBlocks.isEmpty()) {
                GateDecision.Allowed
            } else {
                GateDecision.Blocked(
                    listOf("Automatic update requires verified compatibility and signer continuity") +
                        autoBlocks,
                )
            }
        }

        val remaining = buildList {
            if (certChanged && !assessment.certificateChangeApproved) add(certMessage)
            if (compatUnverified && !assessment.unverifiedCompatibilityAccepted) add(compatMessage)
        }
        return if (remaining.isEmpty()) {
            GateDecision.Allowed
        } else {
            GateDecision.RequiresConfirmation(remaining)
        }
    }

    /** Convenience: is this assessment eligible for the AUTO path? */
    fun isAutoEligible(assessment: ArtifactAssessment): Boolean =
        evaluate(assessment, GateLevel.AUTO) == GateDecision.Allowed
}
