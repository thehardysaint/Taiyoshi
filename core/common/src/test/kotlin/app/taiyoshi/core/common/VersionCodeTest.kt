package app.taiyoshi.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionCodeTest {

    @Test
    fun parsesDigits() {
        assertEquals(VersionCode(207), VersionCode.parse("207"))
        assertEquals(VersionCode(1004207), VersionCode.parse(" 1004207 "))
    }

    @Test
    fun rejectsGarbage() {
        assertNull(VersionCode.parse(null))
        assertNull(VersionCode.parse(""))
        assertNull(VersionCode.parse("abc"))
        assertNull(VersionCode.parse("-5"))
    }

    @Test
    fun comparesNumerically() {
        assertTrue(VersionCode(10) < VersionCode(99))
        assertTrue(VersionCode.parse("207")!! > VersionCode(206))
    }

    @Test
    fun semanticVersionParsesAndCompares() {
        val a = SemanticVersion.parse("1.4.207")!!
        val b = SemanticVersion.parse("1.4.208")!!
        assertTrue(a < b)
        assertEquals("1.4.207", a.toString())
    }

    @Test
    fun releaseOutranksPrerelease() {
        val release = SemanticVersion.parse("2.0.0")!!
        val beta = SemanticVersion.parse("2.0.0-beta.1")!!
        assertTrue(release > beta)
        assertNull(SemanticVersion.parse(""))
        assertNull(SemanticVersion.parse("not-a-version"))
    }

    @Test
    fun shorterSegmentsCompareAsZero() {
        val a = SemanticVersion.parse("1.4")!!
        val b = SemanticVersion.parse("1.4.0")!!
        assertEquals(0, a.compareTo(b))
    }
}
