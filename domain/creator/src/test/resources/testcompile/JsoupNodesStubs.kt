package org.jsoup.nodes

open class Element {
    fun select(cssQuery: String): Elements = Elements()
    fun selectFirst(cssQuery: String): Element? = null
    fun text(): String = ""
    fun html(): String = ""
    fun attr(key: String): String = ""
    fun hasAttr(key: String): Boolean = false
    fun absUrl(attribute: String): String = ""
}

class Document : Element()

class Elements : ArrayList<Element>()
