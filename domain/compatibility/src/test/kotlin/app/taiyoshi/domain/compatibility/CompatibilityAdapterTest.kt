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
    ) = AvailableExtension(
        packageName = pkg,
        name = "Foo",
        language = "en",
        versionName = version,
        versionCode = 10,
        apkName = "tachiyomi-en.foo-v1.4.10.apk",
        repositoryId = "repo",
    )

    private fun reader(packageName: String) = InstalledReaderApp(
        packageName = packageName,
        label = "Reader",
        versionName = "1.0",
        versionCode = 1,
    )

    private val registry = CompatibilityRegistry()

    @Test
    fun mihonCompatibleWhenInstalledAndInRange() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(
            ext(),
            CompatibilityContext(installedReader = reader("app.mihon")),
        )
        assertEquals(CompatibilityVerdict.COMPATIBLE, assessment.verdict)
        assertTrue(assessment.reasons.contains(CompatibilityReason.NAMESPACE_SUPPORTED))
        assertTrue(assessment.reasons.contains(CompatibilityReason.API_LEVEL_SUPPORTED))
    }

    @Test
    fun unknownWhenReaderNotInstalled() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(ext(), CompatibilityContext())
        assertEquals(CompatibilityVerdict.UNKNOWN, assessment.verdict)
        assertTrue(assessment.reasons.contains(CompatibilityReason.READER_NOT_DETECTED))
    }

    @Test
    fun incompatibleWhenApiExceedsForkRange() {
        val adapter = registry.adapterFor(ReaderFork.TACHIYOMI_J2K)
        val assessment = adapter.assess(
            ext(version = "1.9.1"),
            CompatibilityContext(installedReader = reader("eu.kanade.tachiyomi.j2k")),
        )
        assertEquals(CompatibilityVerdict.INCOMPATIBLE, assessment.verdict)
        assertTrue(assessment.reasons.contains(CompatibilityReason.API_LEVEL_OUT_OF_RANGE))
    }

    @Test
    fun incompatibleWhenNamespaceUnsupported() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(
            ext(pkg = "com.unknownvendor.extension.en.foo"),
            CompatibilityContext(installedReader = reader("app.mihon")),
        )
        assertEquals(CompatibilityVerdict.INCOMPATIBLE, assessment.verdict)
        assertTrue(assessment.reasons.contains(CompatibilityReason.NAMESPACE_UNSUPPORTED))
    }

    @Test
    fun unknownWhenApiUndeterminable() {
        val adapter = registry.adapterFor(ReaderFork.MIHON)
        val assessment = adapter.assess(
            ext(version = "custom-build"),
            CompatibilityContext(installedReader = reader("app.mihon")),
        )
        assertEquals(CompatibilityVerdict.UNKNOWN, assessment.verdict)
        assertTrue(assessment.reasons.contains(CompatibilityReason.API_LEVEL_UNDETERMINED))
    }

    @Test
    fun registryMapsForksToAdapters() {
        assertEquals(ReaderFork.MIHON, registry.adapterFor(ReaderFork.MIHON).fork)
        assertTrue(registry.all.size >= 7)
        // Canonical package is visible to every adapter that supports it
        val adapters = registry.adaptersForPackage("eu.kanade.tachiyomi.extension.en.foo")
        assertTrue(adapters.any { it.fork == ReaderFork.MIHON })
        assertTrue(adapters.any { it.fork == ReaderFork.TACHIYOMI })
        // Unknown namespace package still maps through fallback heuristic
        val unknown = registry.adaptersForPackage("com.vendor.extension.en.bar")
        assertTrue(unknown.isEmpty() || unknown.any { it.fork == ReaderFork.GENERIC })
    }

    @Test
    fun forkDetectionFromApplicationId() {
        assertEquals(ReaderFork.MIHON, ReaderFork.fromApplicationId("app.mihon"))
        assertEquals(ReaderFork.TACHIYOMI, ReaderFork.fromApplicationId("eu.kanade.tachiyomi"))
        assertEquals(ReaderFork.GENERIC, ReaderFork.fromApplicationId("com.random.reader"))
    }

    @Test
    fun extensionApiLevelParsing() {
        assertEquals(104, ExtensionApiLevel.fromVersionName("1.4.207")!!.ordinal)
        assertEquals("1.4", ExtensionApiLevel.fromVersionName("1.4.207").toString())
        assertNull(ExtensionApiLevel.fromVersionName("custom"))
        assertNull(ExtensionApiLevel.fromVersionName("1"))
        assertTrue(ExtensionApiLevel(1, 5) < ExtensionApiLevel(1, 6))
    }

    @Test
    fun genericAdapterOnlyClaimsCanonicalNamespace() {
        val generic = registry.adapterFor(ReaderFork.GENERIC)
        // supportsNamespace takes namespaces, not full package names
        assertTrue(generic.supportsNamespace("eu.kanade.tachiyomi.extension"))
        assertFalse(generic.supportsNamespace("com.vendor.extension"))
        // …and the package-level path still resolves through parsing
        val parsedNs = app.taiyoshi.domain.extensions.ExtensionPackageConventions
            .parse("eu.kanade.tachiyomi.extension.en.foo")!!.namespace
        assertTrue(generic.supportsNamespace(parsedNs))
    }
}
