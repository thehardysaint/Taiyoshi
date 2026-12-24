package app.taiyoshi.core.network

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.security.Hashing
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * HTTP transport used for repository indexes and APK downloads.
 *
 * - Idempotent GETs retry once on connection-level failures.
 * - Downloads stream to a temp file, are size-capped, optionally
 *   hash-verified, and only then atomically renamed into place, so a
 *   failed transfer never leaves a half-written artifact behind.
 * - Cancellation propagates to the underlying OkHttp call.
 */
class HttpTransport(
    private val client: OkHttpClient = HttpClientFactory.create(),
    private val maxIndexBytes: Long = MAX_INDEX_BYTES,
    private val maxApkBytes: Long = MAX_APK_BYTES,
) {

    suspend fun getIndex(url: String): TaiyoshiResult<ByteArray> =
        withContext(Dispatchers.IO) {
            fetchBytes(url, maxIndexBytes, allowRetry = true)
        }

    /**
     * Downloads [url] to [target]. When [expectedSha256] is given, the
     * file is deleted and a security failure reported on mismatch.
     *
     * With [resume] = true an existing `<target>.part` is continued via
     * an HTTP `Range` request when the server supports it ([ResumePlan]
     * decides); otherwise the transfer restarts from zero. The final
     * artifact is only ever produced by an atomic rename.
     */
    suspend fun downloadTo(
        url: String,
        target: File,
        expectedSha256: String? = null,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> },
        resume: Boolean = false,
    ): TaiyoshiResult<File> = withContext(Dispatchers.IO) {
        val temp = File(target.parentFile, target.name + ".part")
        try {
            var existing = if (resume && temp.isFile) temp.length() else 0L
            if (existing > maxApkBytes) {
                // Stale oversized partial — never trusted.
                temp.delete()
                existing = 0L
            }

            val builder = Request.Builder().url(url).header("User-Agent", USER_AGENT)
            if (existing > 0) builder.header("Range", "bytes=$existing-")
            val request = builder.build()
            val call = client.newCall(request)
            // Cancel the OkHttp call if the coroutine is cancelled so
            // the blocking execute() below cannot outlive the caller.
            currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) call.cancel()
            }

            val response = try {
                call.execute()
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                return@withContext TaiyoshiResult.failure(
                    TaiyoshiFailure.Network("Download failed: ${e.message}", url = url, cause = e),
                )
            }
            response.use {
                if (response.code == 416 && existing > 0) {
                    // Stale offset: drop the partial and let the caller retry fresh.
                    temp.delete()
                    return@withContext TaiyoshiResult.failure(
                        TaiyoshiFailure.Network(
                            "Resume offset rejected by server",
                            statusCode = 416,
                            url = url,
                        ),
                    )
                }
                if (!response.isSuccessful) {
                    return@withContext TaiyoshiResult.failure(
                        TaiyoshiFailure.Network(
                            "Unexpected HTTP ${response.code}",
                            statusCode = response.code,
                            url = url,
                        ),
                    )
                }
                val body = response.body ?: return@withContext TaiyoshiResult.failure(
                    TaiyoshiFailure.Network("Empty response body", url = url),
                )

                // Interpret the resume decision against the real status.
                val append: Boolean = when (ResumePlan.decide(existing, response.code)) {
                    ResumePlan.Action.APPEND -> {
                        val matches = ResumePlan.contentRangeMatches(
                            response.header("Content-Range"),
                            existing,
                        )
                        if (!matches) {
                            // Wrong offset — restart rather than corrupt.
                            existing = 0L
                            false
                        } else {
                            true
                        }
                    }
                    ResumePlan.Action.START_FRESH, ResumePlan.Action.RESET_OFFSET -> {
                        existing = 0L
                        false
                    }
                }

                val declared = body.contentLength()
                val total = when {
                    declared < 0L -> -1L
                    append -> existing + declared
                    else -> declared
                }
                if (total > maxApkBytes) {
                    temp.delete()
                    return@withContext TaiyoshiResult.failure(
                        TaiyoshiFailure.Validation("APK too large ($total bytes)"),
                    )
                }

                temp.parentFile?.mkdirs()
                var read = existing
                body.byteStream().use { input ->
                    // Open ONLY the correct stream: opening in truncate
                    // mode while intending to append would destroy the
                    // partial file before the first byte is written.
                    val fileStream = if (append) {
                        java.io.FileOutputStream(temp, true)
                    } else {
                        java.io.FileOutputStream(temp) // truncates stale partial
                    }
                    fileStream.buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            read += n
                            if (read > maxApkBytes) {
                                temp.delete()
                                return@withContext TaiyoshiResult.failure(
                                    TaiyoshiFailure.Validation("APK exceeded size limit"),
                                )
                            }
                            output.write(buffer, 0, n)
                            onProgress(read, total)
                        }
                    }
                }

                if (expectedSha256 != null) {
                    val actual = Hashing.sha256Hex(temp)
                    if (!Hashing.constantTimeEquals(expectedSha256.lowercase(), actual)) {
                        temp.delete()
                        return@withContext TaiyoshiResult.failure(
                            TaiyoshiFailure.Security(
                                "Downloaded APK hash does not match the index",
                                subject = url,
                            ),
                        )
                    }
                }

                if (target.exists() && !target.delete()) {
                    temp.delete()
                    return@withContext TaiyoshiResult.failure(
                        TaiyoshiFailure.Storage("Cannot replace existing artifact"),
                    )
                }
                if (!temp.renameTo(target)) {
                    temp.delete()
                    return@withContext TaiyoshiResult.failure(
                        TaiyoshiFailure.Storage("Cannot finalize downloaded APK"),
                    )
                }
                return@withContext TaiyoshiResult.success(target)
            }
        } catch (e: IOException) {
            temp.delete()
            currentCoroutineContext().ensureActive()
            return@withContext TaiyoshiResult.failure(
                TaiyoshiFailure.Network("Download failed: ${e.message}", url = url, cause = e),
            )
        }
    }

    private suspend fun fetchBytes(
        url: String,
        limit: Long,
        allowRetry: Boolean,
    ): TaiyoshiResult<ByteArray> {
        var attempt = 0
        var lastFailure: TaiyoshiFailure? = null
        while (attempt < 2) {
            attempt++
            currentCoroutineContext().ensureActive()
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            val result = executeOnce(request, limit)
            when (result) {
                is TaiyoshiResult.Success -> return result
                is TaiyoshiResult.Error -> {
                    lastFailure = result.failure
                    val retryable = allowRetry &&
                        (result.failure as? TaiyoshiFailure.Network)?.statusCode == null
                    if (!retryable) return result
                }
            }
        }
        return TaiyoshiResult.failure(
            lastFailure ?: TaiyoshiFailure.Network("Request failed", url = url),
        )
    }

    private fun executeOnce(request: Request, limit: Long): TaiyoshiResult<ByteArray> {
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return TaiyoshiResult.failure(
                        TaiyoshiFailure.Network(
                            "Unexpected HTTP ${response.code}",
                            statusCode = response.code,
                            url = request.url.toString(),
                        ),
                    )
                }
                val body = response.body
                    ?: return TaiyoshiResult.failure(
                        TaiyoshiFailure.Network("Empty response body", url = request.url.toString()),
                    )
                val declared = body.contentLength()
                if (declared > limit) {
                    return TaiyoshiResult.failure(
                        TaiyoshiFailure.Validation("Response too large ($declared bytes)"),
                    )
                }
                val bytes = body.bytes()
                if (bytes.size > limit) {
                    return TaiyoshiResult.failure(
                        TaiyoshiFailure.Validation("Response exceeded ${limit} bytes"),
                    )
                }
                return TaiyoshiResult.success(bytes)
            }
        } catch (e: IOException) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Network(
                    "Connection failed: ${e.message}",
                    url = request.url.toString(),
                    cause = e,
                ),
            )
        }
    }

    companion object {
        const val USER_AGENT = "Taiyoshi/0.1.0 (extension ecosystem manager)"
        const val MAX_INDEX_BYTES = 32L * 1024 * 1024
        const val MAX_APK_BYTES = 200L * 1024 * 1024
    }
}

object HttpClientFactory {
    fun create(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()
}
