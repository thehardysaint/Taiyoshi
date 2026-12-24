package app.taiyoshi.data.creator.build

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.build.BuildEndpoint
import app.taiyoshi.domain.creator.build.BuildProvider
import app.taiyoshi.domain.creator.build.BuildStatus
import java.io.File

/**
 * [BuildProvider] that delegates to a [RemoteBuildProvider] for the
 * current endpoint, or reports "not configured" honestly when no
 * endpoint is set (never fakes a build).
 */
class ConfigurableBuildProvider(
    private val endpoint: BuildEndpoint,
) : BuildProvider {

    override val isConfigured: Boolean
        get() = endpoint.url.startsWith("https://") || endpoint.url.startsWith("http://")

    private fun delegate(): RemoteBuildProvider? =
        if (isConfigured) RemoteBuildProvider(endpoint.url) else null

    override fun submit(projectId: String, files: Map<String, String>): TaiyoshiResult<String> {
        val d = delegate() ?: return TaiyoshiResult.failure(
            TaiyoshiFailure.Validation("build service not configured"),
        )
        return d.submit(projectId, files)
    }

    override fun status(buildId: String): TaiyoshiResult<BuildStatus> {
        val d = delegate() ?: return TaiyoshiResult.failure(
            TaiyoshiFailure.Validation("build service not configured"),
        )
        return d.status(buildId)
    }

    override fun download(buildId: String, target: File): TaiyoshiResult<File> {
        val d = delegate() ?: return TaiyoshiResult.failure(
            TaiyoshiFailure.Validation("build service not configured"),
        )
        return d.download(buildId, target)
    }
}
