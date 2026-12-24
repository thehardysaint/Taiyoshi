package eu.kanade.tachiyomi.source.model

import android.net.Uri
import eu.kanade.tachiyomi.network.ProgressListener

/**
 * Compile-time stub of the extension API `Page` class (signature-exact
 * constructor used by generated sources). Derived from Mihon's
 * source-api (Apache-2.0); never packaged into generated APKs.
 */
open class Page(
    val index: Int,
    val url: String = "",
    var imageUrl: String? = null,
    var uri: Uri? = null,
) : ProgressListener {

    val number: Int
        get() = index + 1

    override fun update(bytesRead: Long, contentLength: Long, done: Boolean) = Unit
}
