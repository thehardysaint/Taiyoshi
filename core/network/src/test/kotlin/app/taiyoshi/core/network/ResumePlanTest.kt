package app.taiyoshi.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumePlanTest {

    @Test
    fun noPartialAlwaysStartsFresh() {
        assertEquals(ResumePlan.Action.START_FRESH, ResumePlan.decide(0, 200))
        assertEquals(ResumePlan.Action.START_FRESH, ResumePlan.decide(-5, 206))
    }

    @Test
    fun partialContentMeansAppend() {
        assertEquals(ResumePlan.Action.APPEND, ResumePlan.decide(1_000, 206))
    }

    @Test
    fun serverIgnoringRangeRestartsNeverAppends() {
        // A 200 body must NEVER be appended onto existing bytes —
        // that would silently corrupt the APK.
        assertEquals(ResumePlan.Action.START_FRESH, ResumePlan.decide(1_000, 200))
    }

    @Test
    fun unsatisfiableRangeResetsOffset() {
        assertEquals(ResumePlan.Action.RESET_OFFSET, ResumePlan.decide(1_000, 416))
    }

    @Test
    fun contentRangeMustMatchLocalOffset() {
        assertTrue(ResumePlan.contentRangeMatches("bytes 1000-1999/5000", 1_000))
        assertTrue(ResumePlan.contentRangeMatches("bytes 1000-1999/*", 1_000))
        assertFalse("wrong start", ResumePlan.contentRangeMatches("bytes 0-999/5000", 1_000))
        assertFalse("missing header", ResumePlan.contentRangeMatches(null, 1_000))
        assertFalse("garbage", ResumePlan.contentRangeMatches("nonsense", 1_000))
        assertFalse("negative", ResumePlan.contentRangeMatches("bytes -1-9/10", 0))
    }
}
