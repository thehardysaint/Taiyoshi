package eu.kanade.tachiyomi.source.online

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.security.MessageDigest

/**
 * Compile-time stub of the extension API `HttpSource` class.
 *
 * Only members referenced by generated sources are declared; bodies are
 * placeholders because this file is `compileOnly` and NEVER packaged —
 * at runtime the reader supplies the real class. Signatures are copied
 * from Mihon v0.21.3 source-api (Apache-2.0).
 */
abstract class HttpSource : Source {

    abstract val baseUrl: String

    open fun getHomeUrl(): String = baseUrl

    open val versionId: Int = 1

    override val id: Long by lazy { generateId(name, lang, versionId) }

    val headers: Headers by lazy { headersBuilder().build() }

    open val client: OkHttpClient get() = OkHttpClient()

    protected fun generateId(name: String, lang: String, versionId: Int): Long {
        val key = "${name.lowercase()}/$lang/$versionId"
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        return (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }
            .reduce(Long::or) and Long.MAX_VALUE
    }

    protected open fun headersBuilder(): Headers.Builder = Headers.Builder()

    protected open fun popularMangaRequest(page: Int): Request =
        throw UnsupportedOperationException()

    protected open fun popularMangaParse(response: Response): MangasPage =
        throw UnsupportedOperationException()

    protected open fun searchMangaRequest(
        page: Int,
        query: String,
        filters: FilterList,
    ): Request = throw UnsupportedOperationException()

    protected open fun searchMangaParse(response: Response): MangasPage =
        throw UnsupportedOperationException()

    protected open fun latestUpdatesRequest(page: Int): Request =
        throw UnsupportedOperationException()

    protected open fun latestUpdatesParse(response: Response): MangasPage =
        throw UnsupportedOperationException()

    open fun mangaDetailsRequest(manga: SManga): Request =
        Request.Builder().url(manga.url).build()

    protected open fun mangaDetailsParse(response: Response): SManga =
        throw UnsupportedOperationException()

    protected open fun chapterListRequest(manga: SManga): Request =
        Request.Builder().url(manga.url).build()

    protected open fun chapterListParse(response: Response): List<SChapter> =
        throw UnsupportedOperationException()

    protected open fun pageListRequest(chapter: SChapter): Request =
        Request.Builder().url(chapter.url).build()

    protected open fun pageListParse(response: Response): List<Page> =
        throw UnsupportedOperationException()

    protected open fun imageUrlRequest(page: Page): Request =
        Request.Builder().url(page.url).build()

    protected open fun imageUrlParse(response: Response): String =
        throw UnsupportedOperationException()

    protected open fun imageRequest(page: Page): Request =
        Request.Builder().url(page.imageUrl ?: page.url).build()

    open fun getMangaUrl(manga: SManga): String = "${baseUrl}/${manga.url}"

    open fun getChapterUrl(chapter: SChapter): String = "${baseUrl}/${chapter.url}"
}
