package app.taiyoshi.core.network

/**
 * Pure decision logic for resuming an interrupted APK download.
 *
 * A partial transfer lives in `<target>.part`. On the next attempt we
 * send `Range: bytes=<existing>-` — but the server decides what actually
 * happens, and this table is the single place that interprets it:
 *
 *  - `206 Partial Content` → append (verify Content-Range offset).
 *  - `200 OK`             → the server ignored the Range header;
 *                           truncate and start fresh (never append to
 *                           a full-body response).
 *  - `416 Range Not Satisfiable` → our offset is stale or the file
 *                           changed upstream; start fresh.
 *  - anything else        → caller maps it to a normal HTTP failure.
 *
 * Never append blindly: appending a 200 body onto existing bytes would
 * corrupt the APK, and validation would (at best) catch it later.
 */
object ResumePlan {

    enum class Action {
        /** Truncate any `.part` and download the whole body. */
        START_FRESH,
        /** Keep existing bytes, append the response body. */
        APPEND,
        /** Offset unusable — caller should restart fresh. */
        RESET_OFFSET,
    }

    fun decide(existingBytes: Long, statusCode: Int): Action = when {
        existingBytes <= 0L -> Action.START_FRESH
        statusCode == 206 -> Action.APPEND
        statusCode == 200 -> Action.START_FRESH
        statusCode == 416 -> Action.RESET_OFFSET
        else -> Action.START_FRESH
    }

    /**
     * Validates a `Content-Range: bytes start-end/total` header against
     * the local offset. Missing or mismatched start → false (caller
     * restarts rather than corrupting the file).
     */
    fun contentRangeMatches(contentRange: String?, expectedStart: Long): Boolean {
        if (contentRange == null) return false
        val spec = contentRange.trim().removePrefix("bytes").trim()
        val start = spec.substringBefore('/', "").substringBefore('-', "").trim()
        val parsed = start.toLongOrNull() ?: return false
        return parsed == expectedStart
    }
}
