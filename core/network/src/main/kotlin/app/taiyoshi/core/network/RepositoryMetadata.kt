package app.taiyoshi.core.network

import kotlinx.serialization.Serializable

/**
 * Optional repository metadata document (`repo.json`) published next to
 * an index. Typed decoding uses Kotlin Serialization; the hot index path
 * uses the bounded parser in core/common.
 */
@Serializable
data class RepositoryMetadataDto(
    val name: String? = null,
    val author: String? = null,
    val url: String? = null,
    val icon: String? = null,
    val description: String? = null,
    val source: String? = null,
)

/** Resolves the canonical index URL for a repository base URL. */
object RepositoryUrls {
    const val INDEX_FILE = "index.min.json"
    const val METADATA_FILE = "repo.json"

    fun indexUrl(baseUrl: String): String = "${baseUrl.trimEnd('/')}/$INDEX_FILE"

    fun metadataUrl(baseUrl: String): String = "${baseUrl.trimEnd('/')}/$METADATA_FILE"

    fun apkUrl(baseUrl: String, apkName: String): String {
        require(!apkName.contains('/') && !apkName.contains("..")) { "invalid apk name" }
        return "${baseUrl.trimEnd('/')}/apk/$apkName"
    }
}
