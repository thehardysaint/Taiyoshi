package app.taiyoshi.domain.repositories

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.common.VersionCode
import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.ContentWarning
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
        signingKeyFingerprint: String? = null,
    ): TaiyoshiResult<ValidatedIndex> {
        val name = rawName?.trim().orEmpty()
        if (name.isEmpty() || name.length > maxNameLength) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("Repository name missing or too long", repositoryId.value),
            )
        }
        // Repository-provided signing fingerprint: kept only when it is a
        // well-formed SHA-256 hex digest; malformed values are dropped
        // rather than trusted (never trust repository metadata blindly).
        val fingerprint = signingKeyFingerprint?.trim().orEmpty()
            .takeIf { FINGERPRINT_REGEX.matches(it) }.orEmpty()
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
                apk.contains("..")
            ) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Invalid APK file name", pkg),
                )
            }
            val apkUrl = raw.apkUrl?.trim()?.takeIf { it.isNotEmpty() }
            if (apkUrl != null) {
                if (apkUrl.length > MAX_URL_LENGTH || !isHttpUrl(apkUrl)) {
                    return TaiyoshiResult.failure(
                        TaiyoshiFailure.Validation("Invalid APK download URL", pkg),
                    )
                }
            } else if (!apk.endsWith(".apk", ignoreCase = true)) {
                // Legacy filename entries must look like APKs; v2 entries
                // always carry an absolute URL which is checked above.
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Invalid APK file name", pkg),
                )
            }

            val iconUrl = raw.iconUrl?.trim()?.takeIf { it.isNotEmpty() }
            if (iconUrl != null && (iconUrl.length > MAX_URL_LENGTH || !isHttpUrl(iconUrl))) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Invalid icon URL", pkg),
                )
            }

            val description = raw.description?.trim()?.takeIf { it.isNotEmpty() }
            if (description != null && description.length > MAX_DESCRIPTION_LENGTH) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Extension description too long", pkg),
                )
            }

            // Optional extension-library level: dropped (not rejected)
            // when malformed so one bad optional field cannot take a
            // whole healthy repository offline.
            val extensionLib = raw.extensionLib?.trim()?.takeIf { LIB_REGEX.matches(it) }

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
                nsfw = raw.nsfw || raw.contentWarning == ContentWarning.NSFW,
                sources = raw.sources,
                description = description,
                apkUrl = apkUrl,
                iconUrl = iconUrl,
                extensionLib = extensionLib,
                contentWarning = raw.contentWarning,
                signingKeyFingerprint = fingerprint.takeIf { it.isNotEmpty() },
            )
        }

        return TaiyoshiResult.success(ValidatedIndex(repositoryId, name, validated))
    }

    /** Shape of one raw entry after decoding, before validation. */
    data class RawExtension(
        val packageName: String,
        val name: String,
        val language: String,
        val versionName: String,
        val code: String,
        val apk: String,
        val nsfw: Boolean,
        val sources: List<app.taiyoshi.domain.extensions.ExtensionSource>,
        /** Declared extension library level, e.g. "1.6"; null when absent. */
        val extensionLib: String? = null,
        val iconUrl: String? = null,
        val apkUrl: String? = null,
        val contentWarning: ContentWarning = ContentWarning.UNSPECIFIED,
        val description: String? = null,
    )

    companion object {
        const val MAX_EXTENSIONS = 10_000
        const val MAX_NAME_LENGTH = 200
        const val MAX_SOURCES = 500
        const val MAX_URL_LENGTH = 2048
        const val MAX_DESCRIPTION_LENGTH = 1000

        private val PACKAGE_REGEX = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")
        private val LIB_REGEX = Regex("\\d{1,3}(\\.\\d{1,3})?")
        private val FINGERPRINT_REGEX = Regex("[0-9a-fA-F]{64}")

        internal fun isHttpUrl(url: String): Boolean = try {
            val uri = java.net.URI(url)
            (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }
}
