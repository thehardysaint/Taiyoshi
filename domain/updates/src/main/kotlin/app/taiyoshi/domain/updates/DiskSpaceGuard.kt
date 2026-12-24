package app.taiyoshi.domain.updates

/**
 * Pre-flight disk-space check. Downloads refuse to start (and remain
 * QUEUED — they are not failures) when free space cannot comfortably
 * fit the artifact plus headroom; an exhaustion event *during* a
 * transfer surfaces as a Storage failure from the engine.
 */
object DiskSpaceGuard {

    /** Minimum free space required to even attempt a download. */
    const val MIN_FREE_BYTES = 64L * 1024 * 1024

    /** Headroom kept above the artifact size. */
    const val HEADROOM_BYTES = 16L * 1024 * 1024

    sealed interface Decision {
        /** Enough space (or size unknown — engine enforces stream caps). */
        data object Proceed : Decision

        /** Stay QUEUED; try again when more space is available. */
        data class Defer(val reason: String) : Decision

        /** Hard failure — surface to the user. */
        data class Fail(val reason: String) : Decision
    }

    fun check(
        usableBytes: Long,
        requiredBytes: Long = -1L,
        minFree: Long = MIN_FREE_BYTES,
        headroom: Long = HEADROOM_BYTES,
    ): Decision = when {
        usableBytes < minFree ->
            Decision.Fail(
                "Insufficient disk space: ${usableBytes / (1024 * 1024)} MB free " +
                    "(need at least ${minFree / (1024 * 1024)} MB)",
            )
        requiredBytes > 0 && usableBytes < requiredBytes + headroom ->
            Decision.Defer(
                "Not enough free space for a ${requiredBytes / (1024 * 1024)} MB download",
            )
        else -> Decision.Proceed
    }
}
