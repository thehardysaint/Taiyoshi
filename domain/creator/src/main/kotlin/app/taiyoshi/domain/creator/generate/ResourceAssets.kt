package app.taiyoshi.domain.creator.generate

import java.io.IOException

/**
 * Classpath access to the bundled generator assets (templates + API
 * stub sources). Assets are plain files under
 * `domain/creator/src/main/resources/generator/` so their content is
 * never escaped or rewritten in Kotlin sources.
 */
object ResourceAssets {

    private const val BASE = "generator/"

    fun text(path: String): String {
        val stream = ResourceAssets::class.java.classLoader
            .getResourceAsStream(BASE + path)
            ?: throw IOException("Generator asset missing: $path")
        return stream.use { it.readBytes().decodeToString() }
    }

    fun has(path: String): Boolean =
        ResourceAssets::class.java.classLoader.getResource(BASE + path) != null

    /** Relative paths of all stub sources (stable order). */
    val STUB_SOURCES: List<String> = listOf(
        "stub/eu/kanade/tachiyomi/source/Source.kt",
        "stub/eu/kanade/tachiyomi/source/SourceFactory.kt",
        "stub/eu/kanade/tachiyomi/source/online/HttpSource.kt",
        "stub/eu/kanade/tachiyomi/source/model/Filter.kt",
        "stub/eu/kanade/tachiyomi/source/model/FilterList.kt",
        "stub/eu/kanade/tachiyomi/source/model/MangasPage.kt",
        "stub/eu/kanade/tachiyomi/source/model/Page.kt",
        "stub/eu/kanade/tachiyomi/source/model/SChapter.kt",
        "stub/eu/kanade/tachiyomi/source/model/SChapterImpl.kt",
        "stub/eu/kanade/tachiyomi/source/model/SManga.kt",
        "stub/eu/kanade/tachiyomi/source/model/SMangaImpl.kt",
        "stub/eu/kanade/tachiyomi/source/model/SMangaUpdate.kt",
        "stub/eu/kanade/tachiyomi/source/model/UpdateStrategy.kt",
        "stub/eu/kanade/tachiyomi/network/ProgressListener.kt",
    )
}
