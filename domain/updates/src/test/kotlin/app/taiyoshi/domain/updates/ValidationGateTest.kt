package app.taiyoshi.domain.updates

import app.taiyoshi.domain.compatibility.CompatibilityVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidationGateTest {

    private fun assessment(
        structural: Boolean = true,
        identity: Boolean = true,
        actualCode: Long? = 2,
        cert: CertificateStatus = CertificateStatus.MATCHED,
        trusted: Boolean = true,
        compat: CompatibilityVerdict = CompatibilityVerdict.COMPATIBLE,
        subject: String? = "Mihon",
        certApproved: Boolean = false,
        compatAccepted: Boolean = false,
        problems: List<String> = emptyList(),
    ) = ArtifactAssessment(
        packageName = "eu.kanade.tachiyomi.extension.en.x",
        expectedVersionCode = 2,
        expectedVersionName = "2.0",
        actualVersionCode = actualCode,
        actualVersionName = "2.0",
        sha256 = "ab".repeat(32),
        sizeBytes = 1_000,
        structurallyValid = structural,
        identityVerified = identity,
        certificateStatus = cert,
        repositoryTrusted = trusted,
        compatibility = compat,
        compatibilitySubject = subject,
        certificateChangeApproved = certApproved,
        unverifiedCompatibilityAccepted = compatAccepted,
        problems = problems,
    )

    private fun reasons(decision: GateDecision): List<String> = when (decision) {
        is GateDecision.Blocked -> decision.reasons
        is GateDecision.RequiresConfirmation -> decision.reasons
        GateDecision.Allowed -> emptyList()
    }

    @Test
    fun allGreenIsAllowedOnBothPaths() {
        val a = assessment()
        assertEquals(GateDecision.Allowed, ValidationGate.evaluate(a, GateLevel.AUTO))
        assertEquals(GateDecision.Allowed, ValidationGate.evaluate(a, GateLevel.MANUAL))
        assertTrue(ValidationGate.isAutoEligible(a))
    }

    @Test
    fun fivePropertiesAreIndependent() {
        val a = assessment(structural = false, cert = CertificateStatus.CHANGED_REQUIRES_APPROVAL)
        val props = a.properties()
        assertEquals(5, props.size)
        assertFalse(props[SecurityProperty.STRUCTURAL_INTEGRITY]!!)
        assertFalse(props[SecurityProperty.SIGNER_MATCHED]!!)
        // …and the untouched rows stay true
        assertTrue(props[SecurityProperty.IDENTITY_VERIFIED]!!)
        assertTrue(props[SecurityProperty.REPOSITORY_TRUSTED]!!)
        assertTrue(props[SecurityProperty.COMPATIBILITY_VERIFIED]!!)
    }

    @Test
    fun structuralOrIdentityFailureIsAlwaysBlocked() {
        val structural = ValidationGate.evaluate(
            assessment(structural = false, problems = listOf("Archive has no entries")),
            GateLevel.MANUAL,
        )
        assertTrue(structural is GateDecision.Blocked)
        assertTrue(reasons(structural).any { it.contains("no entries") })

        val identity = ValidationGate.evaluate(
            assessment(identity = false, actualCode = 3),
            GateLevel.MANUAL,
        )
        assertTrue(identity is GateDecision.Blocked)
        assertTrue(reasons(identity).single().contains("identity mismatch"))
    }

    @Test
    fun untrustedRepositoryIsBlockedOnBothPaths() {
        for (level in GateLevel.entries) {
            val d = ValidationGate.evaluate(assessment(trusted = false), level)
            assertTrue("level=$level", d is GateDecision.Blocked)
            assertTrue(reasons(d).single().contains("not trusted"))
        }
    }

    @Test
    fun incompatibleIsAlwaysBlockedNeverConfirmed() {
        for (level in GateLevel.entries) {
            val d = ValidationGate.evaluate(assessment(compat = CompatibilityVerdict.INCOMPATIBLE), level)
            assertTrue(d is GateDecision.Blocked)
            assertTrue(reasons(d).single().contains("incompatible"))
        }
        val unsupported = ValidationGate.evaluate(
            assessment(compat = CompatibilityVerdict.UNSUPPORTED),
            GateLevel.MANUAL,
        )
        assertTrue(unsupported is GateDecision.Blocked)
    }

    @Test
    fun unknownCompatibilityBlocksAutoButRequiresExplicitConfirmationManual() {
        val a = assessment(compat = CompatibilityVerdict.UNKNOWN)
        val auto = ValidationGate.evaluate(a, GateLevel.AUTO)
        assertTrue(auto is GateDecision.Blocked)
        assertFalse(ValidationGate.isAutoEligible(a))

        val manual = ValidationGate.evaluate(a, GateLevel.MANUAL)
        assertTrue(manual is GateDecision.RequiresConfirmation)
        assertTrue(reasons(manual).single().contains("unknown"))

        // Explicit acceptance flips MANUAL to allowed — never AUTO silently.
        val accepted = a.copy(unverifiedCompatibilityAccepted = true)
        assertEquals(GateDecision.Allowed, ValidationGate.evaluate(accepted, GateLevel.MANUAL))
        assertTrue(
            ValidationGate.evaluate(accepted, GateLevel.AUTO) is GateDecision.Blocked,
        )
    }

    @Test
    fun partialCompatibilityFollowsSameAutoBlockManualConfirmPattern() {
        val a = assessment(compat = CompatibilityVerdict.PARTIAL)
        assertTrue(ValidationGate.evaluate(a, GateLevel.AUTO) is GateDecision.Blocked)
        val manual = ValidationGate.evaluate(a, GateLevel.MANUAL)
        assertTrue(manual is GateDecision.RequiresConfirmation)
        assertTrue(reasons(manual).single().contains("partially"))
    }

    @Test
    fun certificateChangeNeverAutoAccepted() {
        val a = assessment(cert = CertificateStatus.CHANGED_REQUIRES_APPROVAL)
        val auto = ValidationGate.evaluate(a, GateLevel.AUTO)
        assertTrue(auto is GateDecision.Blocked)
        assertTrue(reasons(auto).any { it.contains("Signing certificate changed") })

        val manual = ValidationGate.evaluate(a, GateLevel.MANUAL)
        assertTrue(manual is GateDecision.RequiresConfirmation)

        // Explicit per-artifact approval (user acted on THIS file).
        val approved = a.copy(certificateChangeApproved = true)
        assertEquals(GateDecision.Allowed, ValidationGate.evaluate(approved, GateLevel.MANUAL))
        assertTrue(ValidationGate.evaluate(approved, GateLevel.AUTO) is GateDecision.Blocked)
    }

    @Test
    fun firstInstallWithNoKnownCertificatesIsNotTreatedAsAChange() {
        val a = assessment(cert = CertificateStatus.NONE_KNOWN)
        assertEquals(GateDecision.Allowed, ValidationGate.evaluate(a, GateLevel.AUTO))
        assertTrue(a.property(SecurityProperty.SIGNER_MATCHED))
    }

    @Test
    fun autoBlockedReasonsListEveryOutstandingConfirmation() {
        val a = assessment(
            cert = CertificateStatus.CHANGED_REQUIRES_APPROVAL,
            compat = CompatibilityVerdict.UNKNOWN,
        )
        val auto = ValidationGate.evaluate(a, GateLevel.AUTO)
        assertTrue(auto is GateDecision.Blocked)
        val r = reasons(auto)
        assertTrue(r.any { it.contains("certificate") })
        assertTrue(r.any { it.contains("unknown") })
    }
}
