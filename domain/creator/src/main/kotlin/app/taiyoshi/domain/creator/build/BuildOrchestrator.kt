package app.taiyoshi.domain.creator.build

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import kotlinx.coroutines.delay

/**
 * Drives one remote build: submit → poll until terminal → (caller
 * downloads via [BuildProvider.download]).
 *
 * The orchestration is pure and provider-agnostic so every path
 * (not-configured, rejection, failure, success, cancellation) is
 * unit-tested with a fake provider and zero network.
 */
class BuildOrchestrator(
    private val provider: BuildProvider,
    private val pollIntervalMs: Long = 2_000L,
    private val maxPolls: Int = 150,
) {

    /**
     * Runs a full build. [onStatus] receives every poll snapshot so
     * the UI can show progress/logs live. Never publishes anything —
     * a success result only means an artifact is ready to download.
     */
    suspend fun build(
        projectId: String,
        files: Map<String, String>,
        onStatus: (BuildStatus) -> Unit = {},
    ): TaiyoshiResult<BuildStatus> {
        if (!provider.isConfigured) {
            val status = BuildStatus(
                state = BuildState.NOT_CONFIGURED,
                message = "No build service configured — add one in Settings to request builds.",
            )
            onStatus(status)
            return TaiyoshiResult.success(status)
        }
        if (files.isEmpty()) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("nothing to build — project has no files"),
            )
        }
        val buildId = provider.submit(projectId, files).getOrElse {
            return it
        }
        repeat(maxPolls) {
            val status = provider.status(buildId).getOrElse { return it }
            onStatus(status.copy(buildId = buildId))
            when (status.state) {
                BuildState.SUCCEEDED, BuildState.FAILED, BuildState.CANCELLED ->
                    return TaiyoshiResult.success(status.copy(buildId = buildId))
                BuildState.NOT_CONFIGURED -> // cannot happen mid-flight; treat as failure
                    return TaiyoshiResult.success(status.copy(buildId = buildId))
                BuildState.QUEUED, BuildState.RUNNING -> delay(pollIntervalMs)
            }
        }
        return TaiyoshiResult.failure(
            TaiyoshiFailure.Network("build did not finish within the polling budget"),
        )
    }

    private inline fun <T> TaiyoshiResult<T>.getOrElse(
        onError: (TaiyoshiResult.Error) -> Nothing,
    ): T = when (this) {
        is TaiyoshiResult.Success -> value
        is TaiyoshiResult.Error -> onError(this)
    }
}
