// TEST-ONLY compile stubs for org.jsoup — used by the jvm-verify
// generated-project compile check. Never shipped; real builds resolve
// org.jsoup:jsoup from Maven Central.
package org.jsoup

import org.jsoup.nodes.Document

object Jsoup {
    fun parse(html: String, baseUri: String): Document = Document()
}
