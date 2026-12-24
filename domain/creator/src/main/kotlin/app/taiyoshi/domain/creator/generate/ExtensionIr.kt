package app.taiyoshi.domain.creator.generate

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.project.CreatorProject
import app.taiyoshi.domain.creator.project.Ecosystem

/**
 * Intermediate representation: the ecosystem-neutral, resolved form of
 * a validated visual project. The IR is pure data — it carries no
 * behavior and never contains executable snippets.
 *
 * Pipeline: CreatorProject → validate → ExtensionIr → EcosystemAdapter
 * → generated file tree.
 */
data class ExtensionIr(
    val packageName: String,
    /** Package's last segment — used for the Gradle project name. */
    val slug: String,
    val displayName: String,
    val language: String,
    val baseUrl: String,
    val author: String,
    val description: String,
    /** Extension lib version string, e.g. "1.6". */
    val libVersion: String,
    /** Android versionCode (lib digits * 1000 + project version code). */
    val versionCode: Int,
    /** versionName, e.g. "1.6.1". */
    val versionName: String,
    val rules: SourceRulesIr,
)

/** Declarative extraction/endpoint rules in ecosystem-neutral form. */
data class SourceRulesIr(
    val searchPattern: String?,
    val popularPattern: String?,
    val latestPattern: String?,
    /** 0 = {page} param, 1 = next-link selector. */
    val paginationMode: Int,
    val paginationNext: String?,
    val listEntry: String?,
    val listTitle: RuleIr?,
    val listUrl: RuleIr?,
    val listCover: RuleIr?,
    val detailsScope: String?,
    val detailsTitle: RuleIr?,
    val detailsCover: RuleIr?,
    val detailsDescription: RuleIr?,
    val detailsGenres: RuleIr?,
    val chapterEntry: String?,
    val chapterTitle: RuleIr?,
    val chapterUrl: RuleIr?,
    val pageImage: RuleIr?,
)

/** One rule: selector + mode (0 text, 1 html, 2 attr, 3 url). */
data class RuleIr(
    val selector: String,
    val mode: Int,
    val attr: String?,
    val multiple: Boolean,
    val optional: Boolean,
    val maxResults: Int,
)

/**
 * Turns a validated [CreatorProject] into an [ExtensionIr] and emits
 * the concrete project files for one ecosystem.
 *
 * Adapters must follow that ecosystem's real conventions; they must not
 * assume other forks share the same API.
 */
interface EcosystemAdapter {
    val ecosystem: Ecosystem

    /** Human-readable target description for README/UI. */
    val displayName: String

    /** Resolves project → IR, or fails with a precise message. */
    fun toIr(project: CreatorProject): TaiyoshiResult<ExtensionIr>

    /** Emits the full file tree for [ir] (relative path → content). */
    fun generate(ir: ExtensionIr): Map<String, String>
}
