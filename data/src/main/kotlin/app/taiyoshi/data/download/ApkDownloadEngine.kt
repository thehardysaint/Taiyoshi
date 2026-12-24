package app.taiyoshi.data.download

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.network.HttpTransport
import app.taiyoshi.core.security.Hashing
import app.taiyoshi.domain.updates.DiskSpaceGuard
import app.taiyoshi.domain.updates.DownloadTask
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Streams one APK to disk with resume support and disk pre-flight.
 *
 * - Never loads the APK into memory (HttpTransport streams to `.part`).
 * - `resume = true` continues an interrupted transfer via HTTP Range.
 * - Free space is checked before the first byte; exhaustion mid-stream
 *   surfaces as a Storage failure from the underlying write.
 * - The returned artifact is the atomically-renamed final file.
 */
class ApkDownloadEngine(
    private val transport: HttpTransport,
    private val downloadsDir: File,
    private val usableSpace: () -> Long = { downloadsDir.usableSpace },
) {

    data class Downloaded(
        val file: File,
        val sha256: String,
        val sizeBytes: Long,
    )

    fun targetFor(packageName: String): File {
        // Stable name per package → resume works across attempts and
        // process restarts. Package names are validated identifiers.
        require(packageName.isNotBlank() && !packageName.contains('/')) {
            "invalid package name"
        }
        return File(downloadsDir, "$packageName.apk")
    }

    fun partialFor(packageName: String): File =
        File(downloadsDir, targetFor(packageName).name + ".part")

    fun cleanupPartial(packageName: String) {
        partialFor(packageName).delete()
    }

    fun cleanupAll() {
        downloadsDir.listFiles()?.forEach { it.delete() }
    }

    suspend fun download(
        task: DownloadTask,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): TaiyoshiResult<Downloaded> = withContext(Dispatchers.IO) {
        downloadsDir.mkdirs()
        val partial = partialFor(task.packageName)
        val existing = if (partial.isFile) partial.length() else 0L

        // Disk pre-flight: refuse to start when space is short — the
        // task stays QUEUED (caller maps Storage to a hard failure only
        // when the disk is essentially full).
        when (val space = DiskSpaceGuard.check(usableSpace(), task.totalBytes)) {
            is DiskSpaceGuard.Decision.Fail ->
                return@withContext TaiyoshiResult.failure(
                    TaiyoshiFailure.Storage(space.reason),
                )
            is DiskSpaceGuard.Decision.Defer ->
                return@withContext TaiyoshiResult.failure(
                    TaiyoshiFailure.Storage(space.reason),
                )
            DiskSpaceGuard.Decision.Proceed -> Unit
        }

        val target = targetFor(task.packageName)
        val result = transport.downloadTo(
            url = task.url,
            target = target,
            expectedSha256 = null, // index carries no hash; validation gate hashes
            onProgress = onProgress,
            resume = existing > 0,
        )
        when (result) {
            is TaiyoshiResult.Error -> result
            is TaiyoshiResult.Success -> {
                val sha = Hashing.sha256Hex(result.value)
                TaiyoshiResult.success(
                    Downloaded(
                        file = result.value,
                        sha256 = sha,
                        sizeBytes = result.value.length(),
                    ),
                )
            }
        }
    }
}
