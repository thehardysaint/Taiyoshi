package app.taiyoshi.data.install

import android.content.Context
import androidx.core.content.FileProvider
import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.network.HttpTransport
import app.taiyoshi.core.network.RepositoryUrls
import app.taiyoshi.core.security.ApkValidator
import app.taiyoshi.domain.updates.UpdateCandidate
import app.taiyoshi.domain.updates.UpdateInstaller
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Downloads, validates, and stages an extension update APK, then hands
 * back a content Uri suitable for Android's package installer.
 *
 * Taiyoshi never installs silently: the caller must launch the
 * ACTION_VIEW install intent, which always requires explicit user
 * confirmation on the system side.
 */
class UpdateInstallCoordinator(
    private val context: Context,
    private val transport: HttpTransport,
    private val validator: ApkValidator = ApkValidator(),
) : UpdateInstaller {

    override suspend fun prepare(candidate: UpdateCandidate): UpdateInstaller.Outcome =
        withContext(Dispatchers.IO) {
            val url = RepositoryUrls.apkUrl(candidate.repository.url, candidate.available.apkName)
            val stagingDir = File(context.cacheDir, "staged-updates").apply { mkdirs() }
            val target = File(
                stagingDir,
                "${candidate.available.packageName}-${candidate.available.versionCode}.apk",
            )

            val downloaded = transport.downloadTo(url, target, expectedSha256 = null)
            if (downloaded is TaiyoshiResult.Error) {
                return@withContext UpdateInstaller.Outcome.Failed(downloaded.failure)
            }

            val validation = validator.validate(
                target,
                ApkValidator.Expectation(
                    expectedPackage = candidate.available.packageName,
                    expectedVersionCode = candidate.available.versionCode,
                    knownFingerprints = candidate.installed.signingFingerprints.toSet(),
                    requireKnownCertificate = candidate.installed.signingFingerprints.isNotEmpty(),
                ),
            )
            when (validation) {
                is TaiyoshiResult.Error -> {
                    target.delete()
                    UpdateInstaller.Outcome.Failed(validation.failure)
                }
                is TaiyoshiResult.Success -> {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        target,
                    )
                    UpdateInstaller.Outcome.ReadyToInstall(
                        contentUri = uri.toString(),
                        apkPath = target.absolutePath,
                        sha256 = validation.value.sha256,
                        reportSummary = "pkg=${validation.value.packageName} " +
                            "v=${validation.value.versionName} " +
                            "certs=${validation.value.certificates.size}",
                    )
                }
            }
        }

    override fun clearStaged() {
        File(context.cacheDir, "staged-updates").listFiles()?.forEach { it.delete() }
    }
}
