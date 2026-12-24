package app.taiyoshi.domain.repositories

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.common.VersionCode
import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.ExtensionPackageConventions

/**
 * Validates a parsed repository index before it is allowed to influence
 * update decisions or reach the UI. Treats the document as hostile input:
 * bounded sizes, enforced identity rules, no exceptions escaping.
 */
class RepositoryIndexValidator(
    private val maxExtensions: Int = MAX_EXTENSIONS,
    private val maxNameLength: Int = MAX_NAME_LENGTH,
    private val maxSourcesPerExtension: Int = MAX_SOURCES,
) {

    fun validate(
        repositoryId: RepositoryId,
        rawName: String?,
        rawExtensions: List<RawExtension>,
    ): TaiyoshiResult<ValidatedIndex> {
        val name = rawName?.trim().orEmpty()
        if (name.isEmpty() || name.length > maxNameLength) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("Repository name missing or too long", repositoryId.value),
            )
        }
        if (rawExtensions.isEmpty()) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("Repository index contains no extensions", repositoryId.value),
            )
        }
        if (rawExtensions.size > maxExtensions) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation(
                    "Repository index exceeds ${maxExtensions} extensions",
                    repositoryId.value,
                ),
            )
        }

        val seen = HashSet<String>(rawExtensions.size)
        val validated = ArrayList<AvailableExtension>(rawExtensions.size)
        for (raw in rawExtensions) {
            val pkg = raw.packageName.trim()
            if (pkg.isEmpty() || pkg.length > 255 || !PACKAGE_REGEX.matches(pkg)) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Invalid extension package name", pkg.ifEmpty { repositoryId.value }),
                )
            }
            if (ExtensionPackageConventions.parse(pkg) == null) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Package not in a recognized extension namespace", pkg),
                )
            }
            if (!seen.add(pkg)) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Duplicate extension package in index", pkg),
                )
            }

            val language = raw.language.trim().lowercase()
            if (language.isEmpty() || language.length > 16) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Invalid extension language", pkg),
                )
            }

            val versionCode = VersionCode.parse(raw.code)
                ?: return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Invalid extension version code", pkg),
                )

            val versionName = raw.versionName.trim()
            if (versionName.isEmpty() || versionName.length > 64) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Invalid extension version name", pkg),
                )
            }

            val apk = raw.apk.trim()
            if (apk.isEmpty() || apk.length > 255 || apk.contains('/') || apk.contains('\\') ||
                apk.contains("..") || !apk.endsWith(".apk", ignoreCase = true)
            ) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Invalid APK file name", pkg),
                )
            }

            val displayName = raw.name.trim()
            if (displayName.isEmpty() || displayName.length > maxNameLength) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Invalid extension display name", pkg),
                )
            }

            if (raw.sources.size > maxSourcesPerExtension) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Too many sources declared", pkg),
                )
            }

            validated += AvailableExtension(
                packageName = pkg,
                name = displayName,
                language = language,
                versionName = versionName,
                versionCode = versionCode.value,
                apkName = apk,
                repositoryId = repositoryId.value,
                nsfw = raw.nsfw,
                sources = raw.sources,
            )
        }

        return TaiyoshiResult.success(ValidatedIndex(repositoryId, name, validated))
    }

    /** Shape of one raw entry after JSON decoding, before validation. */
    data class RawExtension(
        val packageName: String,
        val name: String,
        val language: String,
        val versionName: String,
        val code: String,
        val apk: String,
        val nsfw: Boolean,
        val sources: List<app.taiyoshi.domain.extensions.ExtensionSource>,
    )

    companion object {
        const val MAX_EXTENSIONS = 10_000
        const val MAX_NAME_LENGTH = 200
        const val MAX_SOURCES = 500

        private val PACKAGE_REGEX = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")
    }
}
