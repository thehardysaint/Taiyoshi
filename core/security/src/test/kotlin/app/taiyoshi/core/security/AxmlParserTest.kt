package app.taiyoshi.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class AxmlParserTest {

    @Test
    fun parsesFullManifest() {
        val bytes = AxmlBuilder.buildManifest(
            packageName = "eu.kanade.tachiyomi.extension.en.example",
            versionCode = 1004207,
            versionName = "1.4.207",
            minSdkVersion = 21,
            applicationLabel = "Example",
        )
        val doc = AxmlParser.parse(bytes)
        assertEquals("eu.kanade.tachiyomi.extension.en.example", doc.packageName)
        assertEquals(1004207, doc.versionCode)
        assertEquals("1.4.207", doc.versionName)
        assertEquals(21, doc.minSdkVersion)
        assertNotNull(doc.manifest)
        assertNotNull(doc.application())
    }

    @Test
    fun toleratesMissingOptionalAttributes() {
        val doc = AxmlParser.parse(AxmlBuilder.buildManifest("a.b.c"))
        assertEquals("a.b.c", doc.packageName)
        assertNull(doc.versionCode)
        assertNull(doc.versionName)
        assertNull(doc.minSdkVersion)
    }

    @Test
    fun rejectsNonXmlBytes() {
        try {
            AxmlParser.parse(ByteArray(64) { 0x42 })
            fail("expected AxmlParseException")
        } catch (expected: AxmlParseException) {
            // ok
        }
    }

    @Test
    fun rejectsTruncatedDocument() {
        val bytes = AxmlBuilder.buildManifest("a.b.c")
        try {
            AxmlParser.parse(bytes.copyOf(12))
            fail("expected AxmlParseException")
        } catch (expected: AxmlParseException) {
            // ok
        }
    }

    @Test
    fun rejectsEmptyInput() {
        try {
            AxmlParser.parse(ByteArray(0))
            fail("expected AxmlParseException")
        } catch (expected: AxmlParseException) {
            // ok
        }
    }

    private fun AxmlParser.Document.application() =
        elements.firstOrNull { it.name == "application" }
}
