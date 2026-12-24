package app.taiyoshi.data.creator.build

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.build.BuildEndpoint
import app.taiyoshi.domain.creator.build.BuildState
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import okio.Buffer

/**
 * Remote build provider against a LOCAL fixture server (no live
 * services): submission payload, status parsing, honest
 * NOT_CONFIGURED behaviour, and the APK zip-magic gate on download.
 */
class RemoteBuildProviderTest {

    private lateinit var server: MockWebServer
    private lateinit var provider: RemoteBuildProvider

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        provider = RemoteBuildProvider(
            endpoint = server.url("/").toString().trimEnd('/'),
            client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build(),
        )
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    @Test
    fun notConfiguredProviderRefusesWithoutNetwork() {
        val blank = RemoteBuildProvider(endpoint = "")
        assertFalse(blank.isConfigured)
        assertTrue(blank.submit("p", mapOf("a" to "b")) is TaiyoshiResult.Error)
        assertTrue(blank.status("b1") is TaiyoshiResult.Error)
        assertTrue(
            blank.download("b1", java.io.File(System.getProperty("java.io.tmpdir"), "x.apk"))
                is TaiyoshiResult.Error,
        )
    }

    @Test
    fun configurableProviderReportsHonestNotConfigured() {
        val endpoint = BuildEndpoint() // empty by default
        val configurable = ConfigurableBuildProvider(endpoint)
        assertFalse(configurable.isConfigured)
        assertTrue(configurable.submit("p", emptyMap()) is TaiyoshiResult.Error)

        endpoint.url = "https://build.example"
        assertTrue(configurable.isConfigured)
    }

    @Test
    fun submitPostsProjectTreeAndReturnsBuildId() {
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"buildId":"b-42"}"""))
        val result = provider.submit(
            "proj-1",
            mapOf(
                "settings.gradle.kts" to "rootProject.name = \"x\"",
                "app/src/A.kt" to "class A { val s = \"\$dollar\" }",
            ),
        )
        val buildId = (result as TaiyoshiResult.Success).value
        assertEquals("b-42", buildId)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertTrue(request.path!!.endsWith("/builds"))
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"projectId\":\"proj-1\""))
        assertTrue(body.contains("settings.gradle.kts"))
        assertTrue("content must survive JSON escaping", body.contains("${'$'}dollar"))
    }

    @Test
    fun submitFailureOnHttpError() {
        server.enqueue(MockResponse().setResponseCode(503).setBody("busy"))
        val result = provider.submit("p", mapOf("a" to "b"))
        assertTrue(result is TaiyoshiResult.Error)
    }

    @Test
    fun statusParsesProgressLogsAndArtifact() {
        server.enqueue(
            MockResponse().setBody(
                """{"state":"RUNNING","progress":42,"message":"compiling","logs":["a","b"]}""",
            ),
        )
        val running = (provider.status("b-1") as TaiyoshiResult.Success).value
        assertEquals(BuildState.RUNNING, running.state)
        assertEquals(42, running.progress)
        assertEquals(listOf("a", "b"), running.logs)

        server.enqueue(
            MockResponse().setBody(
                """{"state":"SUCCEEDED","progress":100,"artifactUrl":"%s/a.apk","artifactSha256":"%s"}"""
                    .format(server.url("/").toString().trimEnd('/'), "ab".repeat(32)),
            ),
        )
        val done = (provider.status("b-1") as TaiyoshiResult.Success).value
        assertEquals(BuildState.SUCCEEDED, done.state)
        assertTrue(done.artifactUrl!!.endsWith("/a.apk"))
        assertEquals("ab".repeat(32), done.artifactSha256)
    }

    @Test
    fun unknownStateKeepsPollingAsRunning() {
        server.enqueue(MockResponse().setBody("""{"state":"weird"}"""))
        val status = (provider.status("b-1") as TaiyoshiResult.Success).value
        assertEquals(BuildState.RUNNING, status.state)
    }

    @Test
    fun downloadRejectsNonZipArtifact() {
        server.enqueue(
            MockResponse().setBody(
                """{"state":"SUCCEEDED","artifactUrl":"%s/a.apk"}"""
                    .format(server.url("/").toString().trimEnd('/')),
            ),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("this is not a zip"))
        val target = java.io.File(
            System.getProperty("java.io.tmpdir"),
            "taiyoshi-artifact-${System.nanoTime()}.apk",
        )
        try {
            val result = provider.download("b-1", target)
            assertTrue("non-zip artifact must be rejected", result is TaiyoshiResult.Error)
            assertFalse("rejected artifact must be deleted", target.exists())
        } finally {
            target.delete()
        }
    }

    @Test
    fun downloadAcceptsZipMagicArtifact() {
        server.enqueue(
            MockResponse().setBody(
                """{"state":"SUCCEEDED","artifactUrl":"%s/a.apk"}"""
                    .format(server.url("/").toString().trimEnd('/')),
            ),
        )
        val zipBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(zipBytes)))
        val target = java.io.File(
            System.getProperty("java.io.tmpdir"),
            "taiyoshi-artifact-${System.nanoTime()}.apk",
        )
        try {
            val result = provider.download("b-1", target)
            assertTrue("zip artifact must pass", result is TaiyoshiResult.Success)
            assertTrue(target.length() >= 4)
        } finally {
            target.delete()
        }
    }
}
