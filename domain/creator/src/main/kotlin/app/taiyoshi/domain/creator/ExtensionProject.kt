package app.taiyoshi.domain.creator

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.extensions.ExtensionPackageConventions

/** Which creator workflow produced/consumes a project. */
enum class CreatorMode { VISUAL, DEVELOPER }

/** One content source declared inside a new extension project. */
data class SourceDefinition(
    val id: Long,
    val name: String,
    val language: String,
    val baseUrl: String,
)

/**
 * Fully-specified description of an extension project. The visual
 * builder fills this in; the scaffolder turns it into files.
 */
data class ExtensionProjectDescriptor(
    val displayName: String,
    val slug: String,
    val language: String,
    val namespace: String = ExtensionPackageConventions.CANONICAL_PREFIX,
    val mode: CreatorMode = CreatorMode.VISUAL,
    val sources: List<SourceDefinition> = emptyList(),
    val extensionApiMajor: Int = 1,
    val extensionApiMinor: Int = 4,
) {
    val packageName: String
        get() = ExtensionPackageConventions.buildPackage(language, slug, namespace)
}

/** Validation of a descriptor before any file is written. */
object ProjectDescriptorValidator {
    private val SLUG_REGEX = Regex("[a-z][a-z0-9_]*")
    private val LANG_REGEX = Regex("[a-z]{2,8}(-[A-Za-z0-9]{2,8})?")

    fun validate(descriptor: ExtensionProjectDescriptor): TaiyoshiResult<ExtensionProjectDescriptor> {
        if (descriptor.displayName.isBlank() || descriptor.displayName.length > 100) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("Display name must be 1..100 characters"),
            )
        }
        if (!SLUG_REGEX.matches(descriptor.slug)) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("Slug must be lowercase snake_case starting with a letter"),
            )
        }
        if (!LANG_REGEX.matches(descriptor.language)) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("Language must be a BCP-47-like code, e.g. en, pt-BR, all"),
            )
        }
        if (descriptor.sources.isEmpty()) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("At least one source is required"),
            )
        }
        if (descriptor.sources.size > 50) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("At most 50 sources per extension"),
            )
        }
        val ids = descriptor.sources.map { it.id }
        if (ids.distinct().size != ids.size) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("Source ids must be unique"),
            )
        }
        for (source in descriptor.sources) {
            if (source.name.isBlank() || source.name.length > 100) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Source name must be 1..100 characters"),
                )
            }
            if (source.baseUrl.isBlank() || !source.baseUrl.startsWith("http")) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Source '${source.name}' needs an http(s) baseUrl"),
                )
            }
        }
        return TaiyoshiResult.success(descriptor)
    }
}
