package app.taiyoshi.domain.creator.build

import app.taiyoshi.core.common.TaiyoshiResult

/** Lifecycle of a requested remote build. */
enum class BuildState {
    /** No build service endpoint configured — honest, never faked. */
    NOT_CONFIGURED,
    QUEUED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
}

/** Status snapshot for one build. */
data class BuildStatus(
    val state: BuildState,
    val buildId: String? = null,
    /** 0..100 when the service reports progress; null otherwise. */
    val progress: Int? = null,
    val message: String = "",
    /** Recent log lines (already bounded by the provider). */
    val logs: List<String> = emptyList(),
    /** Present only when [state] == SUCCEEDED and the artifact is ready. */
    val artifactUrl: String? = null,
    /** Hex sha256 the service promises for the artifact; verified on download. */
    val artifactSha256: String? = null,
)

/**
 * Remote-first build architecture: phones never run Gradle/Kotlin
 * builds. A project's files are handed to a build service, progress is
 * polled, logs inspected, and the APK downloaded and verified before
 * it is ever offered to the install pipeline.
 *
 * Contract (documented in the generated README too):
 *  - `POST {base}/builds`            JSON {projectId, files:{path:content}}
 *                                    → {buildId}
 *  - `GET  {base}/builds/{id}`       → {state, progress?, message?,
 *                                        logs?, artifactUrl?,
 *                                        artifactSha256?}
 *  - artifact download happens through the app's hardened transport
 *    (size-capped, sha256-verified) — never by executing anything.
 */
interface BuildProvider {

    val isConfigured: Boolean

    /** Hands [files] (path → content, forward slashes) to the service. */
    fun submit(projectId: String, files: Map<String, String>): TaiyoshiResult<String>

    fun status(buildId: String): TaiyoshiResult<BuildStatus>

    /**
     * Downloads the artifact for [buildId] into [target], verifying
     * size and (when the service promised one) sha256. Returns the
     * verified file path. NEVER auto-publishes — a successful build
     * only produces a file for the user to inspect.
     */
    fun download(buildId: String, target: java.io.File): TaiyoshiResult<java.io.File>
}
