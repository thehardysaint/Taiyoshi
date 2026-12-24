package app.taiyoshi.domain.creator.generate

import app.taiyoshi.domain.creator.project.Capability
import app.taiyoshi.domain.creator.project.ChapterExtraction
import app.taiyoshi.domain.creator.project.CreatorProject
import app.taiyoshi.domain.creator.project.DetailsExtraction
import app.taiyoshi.domain.creator.project.Ecosystem
import app.taiyoshi.domain.creator.project.ExtractionConfig
import app.taiyoshi.domain.creator.project.ExtractionMode
import app.taiyoshi.domain.creator.project.FieldRule
import app.taiyoshi.domain.creator.project.ListExtraction
import app.taiyoshi.domain.creator.project.ListingConfig
import app.taiyoshi.domain.creator.project.PageExtraction
import app.taiyoshi.domain.creator.project.PaginationConfig
import app.taiyoshi.domain.creator.project.PaginationType
import java.io.File

/**
 * Emits a representative sample project for the jvm-verify compile
 * check: the generated Kotlin is compiled against API stubs to prove
 * the whole tree is syntactically and type-correct.
 *
 * Usage: GenerateSampleMain <output-dir>
 */
fun main(args: Array<String>) {
    val outDir = File(args.firstOrNull() ?: error("usage: GenerateSampleMain <outDir>"))
    val project = CreatorProject(
        id = "sample",
        name = "Sample Manga \"Site\" ${'$'}{danger}",
        packageName = "eu.kanade.tachiyomi.extension.en.sample_site",
        language = "en",
        author = "Taiyoshi",
        description = "Compile-check sample",
        baseUrl = "https://sample.example",
        ecosystem = Ecosystem.TACHYOMI_API_1_6,
        extensionVersionCode = 1,
        capabilities = setOf(Capability.SEARCH, Capability.PAGINATION),
        searchUrlPattern = "/search?q={query}&page={page}",
        popular = ListingConfig("/popular?page={page}"),
        latest = ListingConfig("/latest?page={page}"),
        pagination = PaginationConfig(PaginationType.PAGE_PARAM),
        extraction = ExtractionConfig(
            list = ListExtraction(
                entrySelector = "div.manga",
                title = FieldRule("a.title"),
                url = FieldRule("a.title", ExtractionMode.URL),
                cover = FieldRule("img", ExtractionMode.URL, attribute = "src", optional = true),
            ),
            details = DetailsExtraction(
                scopeSelector = "div#info",
                title = FieldRule("h1"),
                description = FieldRule("p.synopsis", optional = true),
                genres = FieldRule("span.genre", multiple = true, optional = true),
            ),
            chapters = ChapterExtraction(
                entrySelector = "li.chapter",
                title = FieldRule("a"),
                url = FieldRule("a", ExtractionMode.URL),
            ),
            pages = PageExtraction(
                image = FieldRule(
                    "#reader img",
                    ExtractionMode.URL,
                    attribute = "data-src",
                    multiple = true,
                ),
            ),
        ),
    )

    val result = ProjectGenerator().generate(project)
    if (!result.success) {
        System.err.println("generation failed:")
        result.report.errors.forEach { System.err.println("  - ${it.field}: ${it.message}") }
        kotlin.system.exitProcess(1)
    }
    outDir.deleteRecursively()
    for ((path, content) in result.files) {
        val target = File(outDir, path)
        require(
            target.canonicalPath.startsWith(outDir.canonicalPath + File.separator) ||
                target.canonicalPath == outDir.canonicalPath,
        ) { "path escapes output dir: $path" }
        target.parentFile?.mkdirs()
        target.writeText(content)
    }
    println("generated ${result.files.size} files into $outDir")
}
