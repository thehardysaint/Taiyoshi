package app.taiyoshi.domain.compatibility

import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.InstalledReaderApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatibilityAdapterTest {

    private fun ext(
        pkg: String = "eu.kanade.tachiyomi.extension.en.foo",
        version: String = "1.4.10",
        extensionLib: String? = "1.6",
    ) = AvailableExtension(
        packageName = pkg,
        name = "Foo",
        language = "en",
        versionName = version,
        versionCode = 10,
        apkName = "tachiyomi-en.foo-v1.4.10.apk",
        repositoryId = "repo",
        extensionLib = extensionLib,
    )

    private fun reader(packageName: String) = InstalledReaderApp(
        packageName = packageName,
        label = "Reader",
        versionName = "1.0",
        versionCode = 1,
    )

    private val registry = CompatibilityRegistry()

    private fun codes(a: CompatibilityAssessment): Set<EvidenceCode> = a.evidence.map { it.code }.toSet()

    // --- COMPATIBLE --------------------------------------------------------

    @Test
    fun mihonCompatibleWhenInstalledAndLibEvidenced() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(
            ext(extensionLib = "1.6"),
            CompatibilityContext(installedReader = reader("app.mihon")),
        )
        assertEquals(CompatibilityVerdict.COMPATIBLE, assessment.verdict)
        assertEquals(Confidence.HIGH, assessment.confidence)
        assertTrue(codes(assessment).contains(EvidenceCode.NAMESPACE_SUPPORTED))
        assertTrue(codes(assessment).contains(EvidenceCode.LIB_SUPPORTED))
        assertTrue(codes(assessment).contains(EvidenceCode.READER_DETECTED))
        // Evidence must cite the source of the lib band.
        assertTrue(assessment.evidenceText().contains("SUPPORTED_LIB_VERSIONS"))
    }

    @Test
    fun rulesBasedCompatibleWhenReaderNotInstalledIsMediumConfidence() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(ext(extensionLib = "1.6"), CompatibilityContext())
        assertEquals(CompatibilityVerdict.COMPATIBLE, assessment.verdict)
        assertEquals(Confidence.MEDIUM, assessment.confidence)
        assertTrue(codes(assessment).contains(EvidenceCode.READER_NOT_DETECTED))
    }

    // --- INCOMPATIBLE ------------------------------------------------------

    @Test
    fun mihonIncompatibleWhenLibOutsideEvidencedSet() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(
            ext(extensionLib = "1.4"),
            CompatibilityContext(installedReader = reader("app.mihon")),
        )
        assertEquals(CompatibilityVerdict.INCOMPATIBLE, assessment.verdict)
        assertEquals(Confidence.HIGH, assessment.confidence)
        assertTrue(codes(assessment).contains(EvidenceCode.LIB_UNSUPPORTED))
    }

    @Test
    fun mihonIncompatibleWithOtherForksNamespace() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(
            ext(pkg = "com.komikku.extension.en.foo"),
            CompatibilityContext(installedReader = reader("app.mihon")),
        )
        assertEquals(CompatibilityVerdict.INCOMPATIBLE, assessment.verdict)
        assertEquals(Confidence.HIGH, assessment.confidence)
        assertTrue(codes(assessment).contains(EvidenceCode.NAMESPACE_UNSUPPORTED))
    }

    // --- UNSUPPORTED -------------------------------------------------------

    @Test
    fun foreignNamespaceIsUnsupported() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(
            ext(pkg = "com.vendor.extension.en.foo"),
            CompatibilityContext(installedReader = reader("app.mihon")),
        )
        assertEquals(CompatibilityVerdict.UNSUPPORTED, assessment.verdict)
        assertTrue(codes(assessment).contains(EvidenceCode.FOREIGN_NAMESPACE))
    }

    // --- PARTIAL -----------------------------------------------------------

    @Test
    fun partialWhenReaderInstalledButLegacyIndexHasNoLibEvidence() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(
            ext(extensionLib = null),
            CompatibilityContext(installedReader = reader("app.mihon")),
        )
        assertEquals(CompatibilityVerdict.PARTIAL, assessment.verdict)
        assertEquals(Confidence.LOW, assessment.confidence)
        assertTrue(codes(assessment).contains(EvidenceCode.LIB_MISSING))
    }

    @Test
    fun partialWhenForkLibBandIsUnverified() {
        // J2K has no verified SUPPORTED_LIB_VERSIONS yet: a declared lib
        // must not be silently accepted OR rejected.
        val adapter = registry.adapterFor(ReaderFork.TACHIYOMI_J2K)
        val assessment = adapter.assess(
            ext(extensionLib = "1.6"),
            CompatibilityContext(installedReader = reader("eu.kanade.tachiyomi.j2k")),
        )
        assertEquals(CompatibilityVerdict.PARTIAL, assessment.verdict)
        assertTrue(codes(assessment).contains(EvidenceCode.LIB_BAND_UNVERIFIED))
    }

    // --- UNKNOWN (must stay unknown) ---------------------------------------

    @Test
    fun unknownWhenNeitherReaderNorLibEvidenceExists() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(ext(extensionLib = null), CompatibilityContext())
        assertEquals(CompatibilityVerdict.UNKNOWN, assessment.verdict)
        assertTrue(codes(assessment).contains(EvidenceCode.READER_NOT_DETECTED))
        assertTrue(codes(assessment).contains(EvidenceCode.LIB_MISSING))
    }

    @Test
    fun unknownWhenPackageNamespaceCannotBeParsed() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(
            ext(pkg = "notanextension"),
            CompatibilityContext(installedReader = reader("app.mihon")),
        )
        assertEquals(CompatibilityVerdict.UNKNOWN, assessment.verdict)
        assertTrue(codes(assessment).contains(EvidenceCode.NAMESPACE_UNPARSEABLE))
    }

    // --- registry / detection ----------------------------------------------

    @Test
    fun registryMapsForksToAdapters() {
        assertEquals(ReaderFork.MIHON, registry.adapterFor(ReaderFork.MIHON).fork)
        assertTrue(registry.all.size >= 7)
        val adapters = registry.adaptersForPackage("eu.kanade.tachiyomi.extension.en.foo")
        assertTrue(adapters.any { it.fork == ReaderFork.MIHON })
        assertTrue(adapters.any { it.fork == ReaderFork.TACHIYOMI })
        val unknown = registry.adaptersForPackage("com.vendor.extension.en.bar")
        assertTrue(unknown.isEmpty() || unknown.any { it.fork == ReaderFork.GENERIC })
    }

    @Test
    fun forkDetectionFromApplicationIdIncludingSuffixVariants() {
        assertEquals(ReaderFork.MIHON, ReaderFork.fromApplicationId("app.mihon"))
        assertEquals(ReaderFork.MIHON, ReaderFork.fromApplicationId("app.mihon.foss"))
        assertEquals(ReaderFork.MIHON, ReaderFork.fromApplicationId("app.mihon.dev"))
        assertEquals(ReaderFork.KOMIKKU, ReaderFork.fromApplicationId("app.komikku"))
        assertEquals(ReaderFork.KOMIKKU, ReaderFork.fromApplicationId("app.komikku.rt"))
        assertEquals(ReaderFork.TACHIYOMI, ReaderFork.fromApplicationId("eu.kanade.tachiyomi"))
        assertEquals(ReaderFork.TACHIYOMI_J2K, ReaderFork.fromApplicationId("eu.kanade.tachiyomi.j2k"))
        assertEquals(ReaderFork.TACHIYOMI_AZ, ReaderFork.fromApplicationId("eu.kanade.tachiyomi.az"))
        assertEquals(ReaderFork.TACHIYOMI_SY, ReaderFork.fromApplicationId("eu.kanade.tachiyomi.sy"))
        assertEquals(ReaderFork.GENERIC, ReaderFork.fromApplicationId("com.random.reader"))
    }

    @Test
    fun extensionApiLevelParsing() {
        assertEquals(104, ExtensionApiLevel.fromVersionName("1.4.207")!!.ordinal)
        assertEquals("1.4", ExtensionApiLevel.fromVersionName("1.4.207").toString())
        assertNull(ExtensionApiLevel.fromVersionName("custom"))
        assertNull(ExtensionApiLevel.fromVersionName("1"))
        assertEquals(ExtensionApiLevel(1, 6), ExtensionApiLevel.fromLibString("1.6"))
        assertNull(ExtensionApiLevel.fromLibString(null))
        assertNull(ExtensionApiLevel.fromLibString("custom"))
        assertTrue(ExtensionApiLevel(1, 5) < ExtensionApiLevel(1, 6))
    }

    @Test
    fun genericAdapterOnlyClaimsCanonicalNamespace() {
        val generic = registry.adapterFor(ReaderFork.GENERIC)
        assertTrue(generic.supportsNamespace("eu.kanade.tachiyomi.extension"))
        assertFalse(generic.supportsNamespace("com.vendor.extension"))
        val parsedNs = app.taiyoshi.domain.extensions.ExtensionPackageConventions
            .parse("eu.kanade.tachiyomi.extension.en.foo")!!.namespace
        assertTrue(generic.supportsNamespace(parsedNs))
    }

    @Test
    fun evidencedLibBandsMatchUpstreamSources() {
        assertEquals(setOf(ExtensionApiLevel(1, 6)), registry.adapterFor(ReaderFork.MIHON).supportedLibLevels())
        assertEquals(
            setOf(ExtensionApiLevel(1, 4), ExtensionApiLevel(1, 6)),
            registry.adapterFor(ReaderFork.KOMIKKU).supportedLibLevels(),
        )
        assertEquals(
            setOf(ExtensionApiLevel(1, 4), ExtensionApiLevel(1, 6)),
            registry.adapterFor(ReaderFork.TACHIYOMI_SY).supportedLibLevels(),
        )
        // Unverified forks must NOT claim a band.
        assertNull(registry.adapterFor(ReaderFork.TACHIYOMI).supportedLibLevels())
        assertNull(registry.adapterFor(ReaderFork.TACHIYOMI_J2K).supportedLibLevels())
        assertNull(registry.adapterFor(ReaderFork.TACHIYOMI_AZ).supportedLibLevels())
        assertNull(registry.adapterFor(ReaderFork.GENERIC).supportedLibLevels())
    }
}
