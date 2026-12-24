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
     */
    suspend fun downloadTo(
        url: String,
        target: File,
        expectedSha256: String? = null,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): TaiyoshiResult<File> = withContext(Dispatchers.IO) {
        val temp = File(target.parentFile, target.name + ".part")
        try {
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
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
                val declared = body.contentLength()
                if (declared > maxApkBytes) {
                    return@withContext TaiyoshiResult.failure(
                        TaiyoshiFailure.Validation("APK too large ($declared bytes)"),
                    )
                }

                temp.parentFile?.mkdirs()
                var read = 0L
                body.byteStream().use { input ->
                    temp.outputStream().buffered().use { output ->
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
                            onProgress(read, declared)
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
