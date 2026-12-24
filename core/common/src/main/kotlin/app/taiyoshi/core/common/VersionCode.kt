package app.taiyoshi.core.common

/**
 * Integer version code as used by Android `versionCode` and repository
 * `code` fields. Parsing never throws: malformed input yields null so
 * callers can surface a validation failure instead of crashing.
 */
@JvmInline
value class VersionCode(val value: Long) : Comparable<VersionCode> {
    override fun compareTo(other: VersionCode): Int = value.compareTo(other.value)

    override fun toString(): String = value.toString()

    companion object {
        fun parse(raw: String?): VersionCode? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val digits = trimmed.takeWhile { it.isDigit() }
            if (digits.isEmpty()) return null
            return digits.toLongOrNull()?.let(::VersionCode)
        }
    }
}

/**
 * Dotted version with optional pre-release suffix, e.g. `1.4.207`,
 * `2.0.0-beta.1`. Compared numerically per segment; a release outranks
 * a pre-release of the same numeric prefix.
 */
data class SemanticVersion(
    val segments: List<Int>,
    val preRelease: String? = null,
) : Comparable<SemanticVersion> {

    override fun compareTo(other: SemanticVersion): Int {
        val size = maxOf(segments.size, other.segments.size)
        for (i in 0 until size) {
            val a = segments.getOrElse(i) { 0 }
            val b = other.segments.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return when {
            preRelease == null && other.preRelease == null -> 0
            preRelease == null -> 1
            other.preRelease == null -> -1
            else -> preRelease.compareTo(other.preRelease)
        }
    }

    override fun toString(): String =
        segments.joinToString(".") + (preRelease?.let { "-$it" } ?: "")

    companion object {
        fun parse(raw: String?): SemanticVersion? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val (numbers, suffix) = trimmed.split("-", limit = 2).let { parts ->
                parts[0] to parts.getOrNull(1)
            }
            val segments = numbers.split(".")
                .map { it.takeWhile { c -> c.isDigit() } }
                .map { it.toIntOrNull() ?: return null }
            if (segments.isEmpty()) return null
            return SemanticVersion(segments, suffix?.takeIf { it.isNotBlank() })
        }
    }
}
