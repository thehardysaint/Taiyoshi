package app.taiyoshi.core.security

/**
 * Kotlin face of the Rust engine (`libtaiyoshi-engine.so`).
 *
 * Policy (per project guidelines): the native engine is used only where
 * it brings a measurable benefit — bulk hashing of large APKs and binary
 * archive inspection. Every entry point degrades gracefully to `null`
 * when the library is missing (unit tests, unsupported ABI), and the
 * pure-Kotlin implementations in this module remain fully functional.
 *
 * The library is built for all release ABIs by scripts/compile-native.sh
 * and packaged via the taiyoshi.native-engine Gradle plugin.
 */
object NativeEngine {

    private val loadAttempt: Result<Unit> = runCatching {
        System.loadLibrary(LIBRARY_NAME)
    }

    const val LIBRARY_NAME = "taiyoshi-engine"

    /** True when the native library loaded successfully. */
    val available: Boolean get() = loadAttempt.isSuccess

    /** Native engine version, or a status string when unavailable. */
    val version: String
        get() = if (available) {
            runCatching { nativeVersion() }.getOrDefault("unknown")
        } else {
            "unavailable (Kotlin fallback active)"
        }

    /**
     * SHA-256 of a file computed in Rust; null when the engine is not
     * loaded or the file cannot be read — callers must fall back to
     * [Hashing.sha256Hex].
     */
    fun sha256File(path: String): String? =
        if (available) runCatching { nativeSha256File(path) }.getOrNull() else null

    /**
     * Archive inspection summary as a JSON string (entry counts, large
     * entries, suspicious paths, required-file presence); null when the
     * engine is unavailable or the file is not a readable archive.
     */
    fun inspectArchive(path: String): String? =
        if (available) runCatching { nativeInspectArchive(path) }.getOrNull() else null

    private external fun nativeVersion(): String
    private external fun nativeSha256File(path: String): String
    private external fun nativeInspectArchive(path: String): String
}
