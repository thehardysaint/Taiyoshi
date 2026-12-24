package eu.kanade.tachiyomi.network

/** Compile-time stub derived from Mihon core (Apache-2.0). */
interface ProgressListener {
    fun update(bytesRead: Long, contentLength: Long, done: Boolean)
}
