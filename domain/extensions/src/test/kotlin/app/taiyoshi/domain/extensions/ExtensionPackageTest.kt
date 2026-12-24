package app.taiyoshi.domain.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExtensionPackageTest {

    @Test
    fun parsesCanonicalPackage() {
        val parsed = ExtensionPackageConventions
            .parse("eu.kanade.tachiyomi.extension.en.mangadex")!!
        assertEquals(ExtensionPackageConventions.CANONICAL_PREFIX, parsed.namespace)
        assertEquals("en", parsed.language)
        assertEquals("mangadex", parsed.slug)
    }

    @Test
    fun parsesMultiSegmentSlug() {
        val parsed = ExtensionPackageConventions
            .parse("eu.kanade.tachiyomi.extension.all.some.long.name")!!
        assertEquals("all", parsed.language)
        assertEquals("some.long.name", parsed.slug)
    }

    @Test
    fun fallsBackToGenericExtensionNamespace() {
        val parsed = ExtensionPackageConventions.parse("com.example.extension.en.foo")!!
        assertEquals("com.example.extension", parsed.namespace)
        assertEquals("en", parsed.language)
        assertEquals("foo", parsed.slug)
    }

    @Test
    fun rejectsNonExtensionPackages() {
        assertNull(ExtensionPackageConventions.parse("com.android.chrome"))
        assertNull(ExtensionPackageConventions.parse("eu.kanade.tachiyomi"))
        assertNull(ExtensionPackageConventions.parse("extension.en.foo"))
        assertFalse(ExtensionPackageConventions.isExtensionPackage("app.mihon"))
    }

    @Test
    fun recognizesKnownNamespace() {
        assertTrue(ExtensionPackageConventions.isExtensionPackage("app.mihon.extension.en.foo"))
        assertTrue(ExtensionPackageConventions.isExtensionPackage("com.komikku.extension.ja.bar"))
    }

    @Test
    fun buildPackageRoundtrip() {
        val pkg = ExtensionPackageConventions.buildPackage("en", "my_source")
        assertEquals("eu.kanade.tachiyomi.extension.en.my_source", pkg)
        val parsed = ExtensionPackageConventions.parse(pkg)!!
        assertEquals("en", parsed.language)
        assertEquals("my_source", parsed.slug)
    }

    @Test
    fun buildPackageRejectsInvalidSlug() {
        try {
            ExtensionPackageConventions.buildPackage("en", "bad slug!")
            fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // ok
        }
    }
}
