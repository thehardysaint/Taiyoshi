package app.taiyoshi.domain.updates

import org.junit.Assert.assertTrue
import org.junit.Test

class DiskSpaceGuardTest {

    @Test
    fun plentyOfSpaceProceeds() {
        val d = DiskSpaceGuard.check(
            usableBytes = 10L * 1024 * 1024 * 1024,
            requiredBytes = 50L * 1024 * 1024,
        )
        assertTrue(d is DiskSpaceGuard.Decision.Proceed)
    }

    @Test
    fun unknownSizeStillEnforcesMinimumFree() {
        val ok = DiskSpaceGuard.check(usableBytes = 500L * 1024 * 1024, requiredBytes = -1)
        assertTrue(ok is DiskSpaceGuard.Decision.Proceed)
        val low = DiskSpaceGuard.check(usableBytes = 10L * 1024 * 1024, requiredBytes = -1)
        assertTrue("essentially full disk fails", low is DiskSpaceGuard.Decision.Fail)
    }

    @Test
    fun knownSizeNeedingMoreThanAvailableDefersNotFails() {
        // 100 MB free, wants 95 MB + 16 MB headroom → defer (retry later),
        // not a hard failure — the user may free space.
        val d = DiskSpaceGuard.check(
            usableBytes = 100L * 1024 * 1024,
            requiredBytes = 95L * 1024 * 1024,
        )
        assertTrue(d is DiskSpaceGuard.Decision.Defer)
    }

    @Test
    fun exactlyMinFreeWithRoomProceeds() {
        val d = DiskSpaceGuard.check(
            usableBytes = DiskSpaceGuard.MIN_FREE_BYTES + 1024,
            requiredBytes = -1,
        )
        assertTrue(d is DiskSpaceGuard.Decision.Proceed)
    }
}
