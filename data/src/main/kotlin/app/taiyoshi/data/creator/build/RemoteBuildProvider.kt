package app.taiyoshi.data.creator.build

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.common.json.JsonWriter
import app.taiyoshi.core.network.HttpTransport
import app.taiyoshi.domain.creator.build.BuildProvider
import app.taiyoshi.domain.creator.build.BuildState
import app.taiyoshi.domain.creator.build.BuildStatus
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * HTTP implementation of the [BuildProvider] contract (see
 * `BuildModels.kt` for the wire format).
 *
 * - [isConfigured] is false when the user has not supplied a service
 *   endpoint — the orchestrator then reports NOT_CONFIGURED honestly
 *   instead of pretending to build.
 * - `submit` posts the whole project tree as JSON (bounded by
 *   [MAX_SUBMIT_BYTES]).
 * - `download` streams through [HttpTransport.downloadTo] so it gets
 *   the same size caps, hash verification and atomic rename as APK
 *   updates. **Compilation success never publishes** — the artifact
 *   only lands in the caller's target file for inspection/export.
 */
class RemoteBuildProvider(
    private val endpoint: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build(),
    private val transport: HttpTransport = HttpTransport(),
) : BuildProvider {

    companion object {
        const val MAX_SUBMIT_BYTES = 16L * 1024 * 1024
    }

    override val isConfigured: Boolean
        get() = endpoint.startsWith("https://") || endpoint.startsWith("http://")

    override fun submit(projectId: String, files: Map<String, String>): TaiyoshiResult<String> =
        withContextBlocking {
            if (!isConfigured) {
                return@withContextBlocking TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("build service not configured"),
                )
            }
            // JsonWriter.escape() escapes the string BODY only — the
            // surrounding quotes are the caller's job.
            fun quoted(value: String): String = "\"${JsonWriter.escape(value)}\""
            val payload = buildString {
                append("{\"projectId\":")
                append(quoted(projectId))
                append(",\"files\":{")
                var first = true
                for ((path, content) in files) {
                    if (!first) append(',')
                    first = false
                    append(quoted(path))
                    append(':')
                    append(quoted(content))
                }
                append("}}")
            }
            if (payload.length > MAX_SUBMIT_BYTES) {
                return@withContextBlocking TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("project too large for remote build"),
                )
            }
            val request = Request.Builder()
                .url("$endpoint/builds")
                .header("Content-Type", "application/json")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContextBlocking TaiyoshiResult.failure(
                            TaiyoshiFailure.Network(
                                "build service rejected submission (HTTP ${response.code})",
                                statusCode = response.code,
                                url = request.url.toString(),
                            ),
                        )
                    }
                    val body = response.body?.string() ?: ""
                    val buildId = extractString(body, "buildId")
                    if (buildId == null) {
                        return@withContextBlocking TaiyoshiResult.failure(
                            TaiyoshiFailure.Network("build service response missing buildId"),
                        )
                    }
                    TaiyoshiResult.success(buildId)
                }
            } catch (e: IOException) {
                TaiyoshiResult.failure(
                    TaiyoshiFailure.Network("build service unreachable: ${e.message}", cause = e),
                )
            }
        }

    override fun status(buildId: String): TaiyoshiResult<BuildStatus> =
        withContextBlocking {
            if (!isConfigured) {
                return@withContextBlocking TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("build service not configured"),
                )
            }
            val request = Request.Builder()
                .url("$endpoint/builds/${java.net.URLEncoder.encode(buildId, "UTF-8")}")
                .get()
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContextBlocking TaiyoshiResult.failure(
                            TaiyoshiFailure.Network(
                                "status request failed (HTTP ${response.code})",
                                statusCode = response.code,
                                url = request.url.toString(),
                            ),
                        )
                    }
                    val body = response.body?.string() ?: ""
                    TaiyoshiResult.success(parseStatus(body, buildId))
                }
            } catch (e: IOException) {
                TaiyoshiResult.failure(
                    TaiyoshiFailure.Network("build service unreachable: ${e.message}", cause = e),
                )
            }
        }

    override fun download(buildId: String, target: File): TaiyoshiResult<File> =
        withContextBlocking {
            val status = status(buildId).getOrElse {
                return@withContextBlocking it
            }
            val url = status.artifactUrl
                ?: return@withContextBlocking TaiyoshiResult.failure(
                    TaiyoshiFailure.NotFound("no artifact ready for build $buildId"),
                )
            when (val fetched = transport.downloadTo(url, target, expectedSha256 = status.artifactSha256)) {
                is TaiyoshiResult.Error -> fetched
                is TaiyoshiResult.Success -> {
                    // Defense in depth: the artifact must be a zip/APK
                    // before anyone offers it to the install flow.
                    val file = fetched.value
                    val head = ByteArray(4)
                    file.inputStream().use { it.read(head) }
                    if (head.contentEquals(byteArrayOf(0x50, 0x4B, 0x03, 0x04))) {
                        TaiyoshiResult.success(file)
                    } else {
                        file.delete()
                        TaiyoshiResult.failure(
                            TaiyoshiFailure.Validation("artifact is not an APK/zip"),
                        )
                    }
                }
            }
        }

    // ------------------------------------------------------------------

    private fun parseStatus(body: String, buildId: String): BuildStatus {
        val state = when (extractString(body, "state")?.uppercase()) {
            "QUEUED" -> BuildState.QUEUED
            "RUNNING" -> BuildState.RUNNING
            "SUCCEEDED" -> BuildState.SUCCEEDED
            "FAILED" -> BuildState.FAILED
            "CANCELLED" -> BuildState.CANCELLED
            else -> BuildState.RUNNING // unknown-but-alive: keep polling
        }
        return BuildStatus(
            state = state,
            buildId = buildId,
            progress = extractNumber(body, "progress")?.toInt(),
            message = extractString(body, "message") ?: "",
            logs = extractStringArray(body, "logs"),
            artifactUrl = extractString(body, "artifactUrl"),
            artifactSha256 = extractString(body, "artifactSha256"),
        )
    }

    /** Minimal flat-JSON extraction — avoids a full parse dependency. */
    private fun extractString(body: String, key: String): String? {
        val needle = "\"$key\":\""
        val start = body.indexOf(needle)
        if (start < 0) return null
        val from = start + needle.length
        val sb = StringBuilder()
        var i = from
        while (i < body.length) {
            val c = body[i]
            when {
                c == '\\' && i + 1 < body.length -> {
                    val n = body[i + 1]
                    when (n) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> Unit
                        'u' -> if (i + 5 < body.length) {
                            body.substring(i + 2, i + 6).toIntOrNull(16)
                                ?.let { sb.append(it.toChar()) }
                            i += 4
                        }
                        else -> sb.append(n)
                    }
                    i += 2
                }
                c == '"' -> return sb.toString()
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return null
    }

    private fun extractNumber(body: String, key: String): Number? {
        val needle = "\"$key\":"
        val start = body.indexOf(needle)
        if (start < 0) return null
        val from = start + needle.length
        val end = (from until body.length).firstOrNull { !body[it].isDigit() && body[it] != '.' }
            ?: body.length
        val raw = body.substring(from, end)
        return raw.toDoubleOrNull() ?: raw.toLongOrNull()
    }

    private fun extractStringArray(body: String, key: String): List<String> {
        val needle = "\"$key\":"
        val start = body.indexOf(needle)
        if (start < 0) return emptyList()
        val open = body.indexOf('[', start)
        if (open < 0) return emptyList()
        val close = body.indexOf(']', open)
        if (close < 0) return emptyList()
        val inner = body.substring(open + 1, close)
        val result = mutableListOf<String>()
        var i = 0
        while (i < inner.length) {
            if (inner[i] == '"') {
                // parse the quoted run manually (handles \n, \t, \\)
                val sb = StringBuilder()
                var j = i + 1
                while (j < inner.length && inner[j] != '"') {
                    if (inner[j] == '\\' && j + 1 < inner.length) {
                        when (inner[j + 1]) {
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            else -> sb.append(inner[j + 1])
                        }
                        j += 2
                    } else {
                        sb.append(inner[j])
                        j++
                    }
                }
                result.add(sb.toString())
                i = j + 1
            } else {
                i++
            }
        }
        return result
    }

    private inline fun <T> TaiyoshiResult<T>.getOrElse(
        onError: (TaiyoshiResult.Error) -> Nothing,
    ): T = when (this) {
        is TaiyoshiResult.Success -> value
        is TaiyoshiResult.Error -> onError(this)
    }

    // The BuildProvider contract is synchronous by design (it mirrors
    // the OkHttp calls underneath); callers on the VM layer wrap it
    // with their own dispatchers.
    private fun <T> withContextBlocking(block: suspend () -> T): T =
        kotlinx.coroutines.runBlocking { block() }
}
