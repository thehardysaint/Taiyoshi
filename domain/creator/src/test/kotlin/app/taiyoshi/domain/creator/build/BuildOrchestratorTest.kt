package app.taiyoshi.domain.creator.build

import app.taiyoshi.core.common.TaiyoshiResult
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

class BuildOrchestratorTest {

    private class FakeProvider(
        override val isConfigured: Boolean = true,
        private val statuses: List<BuildStatus>,
        private val submitFails: Boolean = false,
    ) : BuildProvider {
        val submitted = mutableListOf<Pair<String, Map<String, String>>>()
        var downloaded: String? = null
        private var cursor = 0

        override fun submit(projectId: String, files: Map<String, String>): TaiyoshiResult<String> {
            if (submitFails) {
                return TaiyoshiResult.failure(
                    app.taiyoshi.core.common.TaiyoshiFailure.Validation("nope"),
                )
            }
            submitted += projectId to files
            return TaiyoshiResult.success("b-1")
        }

        override fun status(buildId: String): TaiyoshiResult<BuildStatus> {
            val next = statuses.getOrElse(cursor) { statuses.last() }
            cursor++
            return TaiyoshiResult.success(next)
        }

        override fun download(buildId: String, target: File): TaiyoshiResult<File> {
            downloaded = buildId
            return TaiyoshiResult.success(target)
        }
    }

    private val files = mapOf("app/build.gradle.kts" to "plugins {}")

    @Test
    fun notConfiguredIsHonestAndDoesNotSubmit() = runBlocking {
        val provider = FakeProvider(isConfigured = false, statuses = emptyList())
        val seen = mutableListOf<BuildStatus>()
        val result = BuildOrchestrator(provider).build("p1", files) { seen += it }
        val status = (result as TaiyoshiResult.Success).value
        assertEquals(BuildState.NOT_CONFIGURED, status.state)
        assertTrue("must not submit when not configured", provider.submitted.isEmpty())
        assertEquals(listOf(BuildState.NOT_CONFIGURED), seen.map { it.state })
    }

    @Test
    fun emptyFilesRejectedBeforeSubmit() = runBlocking {
        val provider = FakeProvider(statuses = emptyList())
        val result = BuildOrchestrator(provider).build("p1", emptyMap())
        assertTrue(result is TaiyoshiResult.Error)
        assertTrue(provider.submitted.isEmpty())
    }

    @Test
    fun submitFailurePropagates() = runBlocking {
        val provider = FakeProvider(statuses = emptyList(), submitFails = true)
        val result = BuildOrchestrator(provider).build("p1", files)
        assertTrue(result is TaiyoshiResult.Error)
    }

    @Test
    fun pollsUntilSucceededAndReportsProgress() = runBlocking {
        val provider = FakeProvider(
            statuses = listOf(
                BuildStatus(BuildState.QUEUED, progress = 0),
                BuildStatus(BuildState.RUNNING, progress = 40, logs = listOf("compiling")),
                BuildStatus(
                    BuildState.SUCCEEDED,
                    progress = 100,
                    artifactUrl = "https://build.example/a.apk",
                    artifactSha256 = "ab".repeat(32),
                ),
            ),
        )
        val seen = mutableListOf<BuildStatus>()
        val result = BuildOrchestrator(provider, pollIntervalMs = 1).build("p1", files) { seen += it }
        val final = (result as TaiyoshiResult.Success).value
        assertEquals(BuildState.SUCCEEDED, final.state)
        assertEquals("b-1", final.buildId)
        assertEquals(listOf(BuildState.QUEUED, BuildState.RUNNING, BuildState.SUCCEEDED), seen.map { it.state })
        assertEquals(listOf("compiling"), seen[1].logs)
        assertEquals("https://build.example/a.apk", final.artifactUrl)
        assertEquals(1, provider.submitted.size)
    }

    @Test
    fun failedBuildSurfacesWithoutDownload() = runBlocking {
        val provider = FakeProvider(
            statuses = listOf(BuildStatus(BuildState.FAILED, message = "gradle error")),
        )
        val result = BuildOrchestrator(provider, pollIntervalMs = 1).build("p1", files)
        val final = (result as TaiyoshiResult.Success).value
        assertEquals(BuildState.FAILED, final.state)
        assertEquals("gradle error", final.message)
        assertTrue("failed build must not download", provider.downloaded == null)
    }

    @Test
    fun statusErrorAborts() = runBlocking {
        val provider = object : BuildProvider {
            override val isConfigured = true
            override fun submit(projectId: String, files: Map<String, String>) =
                TaiyoshiResult.success("b-9")
            override fun status(buildId: String): TaiyoshiResult<BuildStatus> =
                TaiyoshiResult.failure(
                    app.taiyoshi.core.common.TaiyoshiFailure.Network("gone"),
                )
            override fun download(buildId: String, target: File) = TaiyoshiResult.success(target)
        }
        val result = BuildOrchestrator(provider, pollIntervalMs = 1).build("p1", files)
        assertTrue(result is TaiyoshiResult.Error)
    }
}
