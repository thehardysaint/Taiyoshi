package app.taiyoshi.domain.creator.generate

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.project.CreatorProject
import app.taiyoshi.domain.creator.project.Ecosystem
import app.taiyoshi.domain.creator.project.ExtractionMode
import app.taiyoshi.domain.creator.project.FieldRule
import app.taiyoshi.domain.creator.project.PaginationType

/**
 * Adapter for the tachiyomi extension API family (Mihon, Komikku,
 * Tachiyomi-SY, J2K and other lib-capable forks).
 *
 * Conventions verified against Mihon v0.21.3 `ExtensionLoader` and the
 * Keiyoushi extension monorepo:
 *  - applicationId = `eu.kanade.tachiyomi.extension.<lang>.<slug>`-style
 *    package (we emit the project's configured package verbatim);
 *  - manifest `uses-feature tachiyomi.extension` (loader gate);
 *  - `tachiyomi.extension.class` meta-data pointing at a
 *    `SourceFactory` implementation;
 *  - `tachiyomix.extensionLib` float meta-data (1.6 / 1.4);
 *  - versionCode = libDigits*1000 + extVersionCode, versionName =
 *    `<lib>.<extVersionCode>` (Keiyoushi `ExtensionPlugin` formula);
 *  - extension API classes are compileOnly (provided by the reader).
 *
 * 1.4 vs 1.6 differ ONLY in the declared lib metadata; generated code
 * implements the classic request/parse pair plus the 1.6 suspend API,
 * so the same APK works on either when signatures line up — the README
 * states the intended target and readers reject mismatched libs.
 */
class TachiyomiAdapter : EcosystemAdapter {

    override val ecosystem: Ecosystem
        get() = Ecosystem.TACHYOMI_API_1_6 // resolved per-project in toIr

    override val displayName: String = "Tachiyomi extension API"

    override fun toIr(project: CreatorProject): TaiyoshiResult<ExtensionIr> {
        val pkg = project.packageName
        if (!pkg.contains(".extension.")) {
            return fail("Package '$pkg' is not an extension-style package")
        }
        val libVersion = when (project.ecosystem) {
            Ecosystem.TACHYOMI_API_1_6 -> "1.6"
            Ecosystem.TACHYOMI_API_1_4 -> "1.4"
        }
        // Keiyoushi formula: each component zero-padded to 2 digits,
        // concatenated: "1.6" -> "0106" -> 106.
        val libDigits = libVersion.split(".")
            .joinToString("") { part -> part.padStart(2, '0') }
            .toIntOrNull()
            ?: return fail("Cannot derive lib digits for $libVersion")
        val extraction = project.extraction
            ?: return fail("Extraction configuration is missing")

        val rules = SourceRulesIr(
            searchPattern = project.searchUrlPattern,
            popularPattern = project.popular?.urlPattern,
            latestPattern = project.latest?.urlPattern,
            paginationMode = when (project.pagination.type) {
                PaginationType.PAGE_PARAM -> 0
                PaginationType.NEXT_LINK -> 1
            },
            paginationNext = project.pagination.nextSelector,
            listEntry = extraction.list?.entrySelector,
            listTitle = extraction.list?.title?.toIr(),
            listUrl = extraction.list?.url?.toIr(),
            listCover = extraction.list?.cover?.toIr(),
            detailsScope = extraction.details?.scopeSelector,
            detailsTitle = extraction.details?.title?.toIr(),
            detailsCover = extraction.details?.cover?.toIr(),
            detailsDescription = extraction.details?.description?.toIr(),
            detailsGenres = extraction.details?.genres?.toIr(),
            chapterEntry = extraction.chapters?.entrySelector,
            chapterTitle = extraction.chapters?.title?.toIr(),
            chapterUrl = extraction.chapters?.url?.toIr(),
            pageImage = extraction.pages?.image?.toIr(),
        )

        return TaiyoshiResult.success(
            ExtensionIr(
                packageName = pkg,
                slug = pkg.substringAfterLast('.'),
                displayName = project.name,
                language = project.language,
                baseUrl = project.baseUrl,
                author = project.author,
                description = project.description,
                libVersion = libVersion,
                versionCode = libDigits * 1000 + project.extensionVersionCode,
                versionName = "$libVersion.${project.extensionVersionCode}",
                rules = rules,
            ),
        )
    }

    override fun generate(ir: ExtensionIr): Map<String, String> {
        val files = LinkedHashMap<String, String>()
        val tokens = mapOf(
            "PACKAGE" to ir.packageName,
            "SLUG" to ir.slug,
            "NAME" to KotlinLiteral.xml(ir.displayName),
            "NAME_XML" to KotlinLiteral.xml(ir.displayName),
            "LIB" to ir.libVersion,
            "LANG" to ir.language,
            "BASE_URL" to ir.baseUrl,
            "ECOSYSTEM" to "Tachiyomi extension API ${ir.libVersion}",
            "AUTHOR" to ir.author.ifBlank { "(not set)" },
            "VERSION_CODE" to ir.versionCode.toString(),
            "VERSION_NAME" to KotlinLiteral.string(ir.versionName).trim('"'),
        )

        fun template(name: String): String = ResourceAssets.text("templates/$name")

        files["settings.gradle.kts"] = KotlinLiteral.render(template("settings.gradle.kts.tmpl"), tokens)
        files["build.gradle.kts"] = KotlinLiteral.render(template("root.build.gradle.kts.tmpl"), tokens)
        files["gradle.properties"] = template("gradle.properties.tmpl")
        files["app/build.gradle.kts"] = KotlinLiteral.render(template("app.build.gradle.kts.tmpl"), tokens)
        files["app/src/main/AndroidManifest.xml"] =
            KotlinLiteral.render(template("app.Manifest.xml.tmpl"), tokens)
        files["app/proguard-rules.pro"] = KotlinLiteral.render(template("proguard-rules.pro.tmpl"), tokens)

        val pkgPath = ir.packageName.replace('.', '/')
        val kotlinDir = "app/src/main/kotlin/$pkgPath"
        files["$kotlinDir/VisualSource.kt"] =
            KotlinLiteral.render(template("VisualSource.kt.tmpl"), mapOf("PACKAGE" to ir.packageName))
        files["$kotlinDir/VisualRules.kt"] = renderRules(ir)

        files["stub/build.gradle.kts"] = template("stub.build.gradle.kts.tmpl")
        files["stub/src/main/AndroidManifest.xml"] = template("stub.Manifest.xml.tmpl")
        for (stubPath in ResourceAssets.STUB_SOURCES) {
            val suffix = stubPath.removePrefix("stub/")
            files["stub/src/main/java/$suffix"] = ResourceAssets.text(stubPath)
        }

        files["README.md"] = KotlinLiteral.render(template("README.md.tmpl"), tokens)
        return files
    }

    /**
     * Emits the data-only rules object. Every value is a literal produced
     * by [KotlinLiteral] — configuration can never become code.
     */
    private fun renderRules(ir: ExtensionIr): String {
        val r = ir.rules
        fun rule(value: RuleIr?): String = when (value) {
            null -> "null"
            else ->
                "Rule(" +
                    "${KotlinLiteral.string(value.selector)}, " +
                    "${value.mode}, " +
                    "${KotlinLiteral.nullableString(value.attr)}, " +
                    "${KotlinLiteral.bool(value.multiple)}, " +
                    "${KotlinLiteral.bool(value.optional)}, " +
                    "${value.maxResults}" +
                    ")"
        }
        return buildString {
            appendLine("// GENERATED by Taiyoshi Visual Builder — data only.")
            appendLine("// Regenerating overwrites this file; do not hand-edit.")
            appendLine("package ${ir.packageName}")
            appendLine()
            appendLine("object VisualRules {")
            appendLine("    const val NAME: String = ${KotlinLiteral.string(ir.displayName)}")
            appendLine("    const val LANG: String = ${KotlinLiteral.string(ir.language)}")
            appendLine("    const val BASE_URL: String = ${KotlinLiteral.string(ir.baseUrl)}")
            appendLine("    const val HAS_LATEST: Boolean = ${KotlinLiteral.bool(r.latestPattern != null)}")
            appendLine("    val SEARCH_PATTERN: String? = ${KotlinLiteral.nullableString(r.searchPattern)}")
            appendLine("    val POPULAR_PATTERN: String? = ${KotlinLiteral.nullableString(r.popularPattern)}")
            appendLine("    val LATEST_PATTERN: String? = ${KotlinLiteral.nullableString(r.latestPattern)}")
            appendLine("    const val PAGINATION_MODE: Int = ${r.paginationMode}")
            appendLine("    val PAGINATION_NEXT: String? = ${KotlinLiteral.nullableString(r.paginationNext)}")
            appendLine("    val LIST_ENTRY: String? = ${KotlinLiteral.nullableString(r.listEntry)}")
            appendLine("    val LIST_TITLE: Rule? = ${rule(r.listTitle)}")
            appendLine("    val LIST_URL: Rule? = ${rule(r.listUrl)}")
            appendLine("    val LIST_COVER: Rule? = ${rule(r.listCover)}")
            appendLine("    val DETAILS_SCOPE: String? = ${KotlinLiteral.nullableString(r.detailsScope)}")
            appendLine("    val DETAILS_TITLE: Rule? = ${rule(r.detailsTitle)}")
            appendLine("    val DETAILS_COVER: Rule? = ${rule(r.detailsCover)}")
            appendLine("    val DETAILS_DESCRIPTION: Rule? = ${rule(r.detailsDescription)}")
            appendLine("    val DETAILS_GENRES: Rule? = ${rule(r.detailsGenres)}")
            appendLine("    val CHAPTER_ENTRY: String? = ${KotlinLiteral.nullableString(r.chapterEntry)}")
            appendLine("    val CHAPTER_TITLE: Rule? = ${rule(r.chapterTitle)}")
            appendLine("    val CHAPTER_URL: Rule? = ${rule(r.chapterUrl)}")
            appendLine("    val PAGE_IMAGE: Rule? = ${rule(r.pageImage)}")
            appendLine("}")
        }
    }

    private fun FieldRule.toIr(): RuleIr = RuleIr(
        selector = selector,
        mode = when (mode) {
            ExtractionMode.TEXT -> 0
            ExtractionMode.HTML -> 1
            ExtractionMode.ATTR -> 2
            ExtractionMode.URL -> 3
        },
        attr = attribute,
        multiple = multiple,
        optional = optional,
        maxResults = maxResults,
    )

    private fun fail(message: String): TaiyoshiResult<ExtensionIr> =
        TaiyoshiResult.failure(TaiyoshiFailure.Validation(message))
}
