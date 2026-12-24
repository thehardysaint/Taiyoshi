package app.taiyoshi.data.install

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Final classification of an install attempt (platform-confirmed). */
enum class InstallResultKind {
    /** PackageInstaller confirmed the new version is active. */
    SUCCESS,
    /** Platform reported a failure — see message. */
    FAILURE,
    /** User dismissed/cancelled the system confirmation or install. */
    CANCELLED,
    /** Install blocked (policy / restricted user / unknown sources). */
    BLOCKED,
    /** Conflicting install (signature or package state). */
    CONFLICT,
    /** Device rejected the APK (minSdk, ABI, etc.). */
    INCOMPATIBLE,
    /** The system asked the user to approve first (not final). */
    PENDING_USER_ACTION,
    /** Unknown/unmapped status — never reported as success. */
    UNKNOWN,
}

data class InstallResult(
    val kind: InstallResultKind,
    val message: String,
    val sessionId: Int = -1,
) {
    val isSuccess: Boolean get() = kind == InstallResultKind.SUCCESS
}

/**
 * Runs Android's supported PackageInstaller session flow and *observes*
 * the platform's result callback — success is only ever reported after
 * the system says so.
 *
 * Boundaries:
 *  - Requires REQUEST_INSTALL_PACKAGES: when the user has not granted
 *    it, returns [checkPermission] = false and the UI directs them to
 *    the system "install unknown apps" screen.
 *  - [InstallResultKind.PENDING_USER_ACTION] surfaces the system
 *    confirmation Intent; after the user decides, the same session
 *    callback delivers the final result.
 *  - User dismissal maps to CANCELLED, never to success.
 */
class PackageInstallCoordinator(
    private val context: Context,
) {

    /** True when this app may hand APKs to the package installer. */
    fun canInstall(): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            @Suppress("DEPRECATION")
            Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.INSTALL_NON_MARKET_APPS,
                0,
            ) == 1
        }
    } catch (_: Exception) {
        false
    }

    /** Settings intent that grants the install-unknown-apps permission. */
    fun permissionSettingsIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            )
        } else {
            @Suppress("DEPRECATION")
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }

    /**
     * Commits [apk] for [packageName] and suspends until the platform
     * delivers a final result (or [timeoutMillis] elapses → UNKNOWN,
     * which callers must treat as "not installed").
     *
     * [onPendingUserAction] receives the system confirmation Intent so
     * the UI can launch it; the final result still arrives here.
     */
    suspend fun install(
        apk: File,
        packageName: String,
        timeoutMillis: Long = 10 * 60 * 1000L,
        onPendingUserAction: (Intent) -> Unit = {},
    ): InstallResult {
        if (!canInstall()) {
            return InstallResult(
                InstallResultKind.BLOCKED,
                "Install permission not granted",
            )
        }
        if (!apk.isFile || apk.length() == 0L) {
            return InstallResult(InstallResultKind.FAILURE, "APK file missing or empty")
        }

        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(packageName)

        val sessionId = try {
            installer.createSession(params)
        } catch (e: Exception) {
            return InstallResult(
                InstallResultKind.FAILURE,
                "Cannot create install session: ${e.message}",
            )
        }

        val session = try {
            installer.openSession(sessionId)
        } catch (e: Exception) {
            return InstallResult(
                InstallResultKind.FAILURE,
                "Cannot open install session: ${e.message}",
            )
        }

        try {
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                    out.flush()
                }
                session.fsync(out)
            }
        } catch (e: Exception) {
            session.close()
            abandon(installer, sessionId)
            return InstallResult(
                InstallResultKind.FAILURE,
                "Cannot write APK to session: ${e.message}",
            )
        }

        val result = CompletableDeferred<InstallResult>()
        val action = "$ACTION_PREFIX.$sessionId"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    ?: "status=$status"
                when (status) {
                    PackageInstaller.STATUS_SUCCESS -> {
                        result.complete(
                            InstallResult(InstallResultKind.SUCCESS, "Installed", sessionId),
                        )
                    }
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        @Suppress("DEPRECATION")
                        val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                        if (confirm != null) onPendingUserAction(confirm)
                        // Final result arrives in a later callback.
                    }
                    PackageInstaller.STATUS_FAILURE_ABORTED -> {
                        result.complete(
                            InstallResult(InstallResultKind.CANCELLED, "User cancelled", sessionId),
                        )
                    }
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> {
                        result.complete(
                            InstallResult(InstallResultKind.BLOCKED, message, sessionId),
                        )
                    }
                    PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                        result.complete(
                            InstallResult(InstallResultKind.CONFLICT, message, sessionId),
                        )
                    }
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                        result.complete(
                            InstallResult(InstallResultKind.INCOMPATIBLE, message, sessionId),
                        )
                    }
                    PackageInstaller.STATUS_FAILURE -> {
                        result.complete(
                            InstallResult(InstallResultKind.FAILURE, message, sessionId),
                        )
                    }
                    else -> {
                        result.complete(
                            InstallResult(InstallResultKind.UNKNOWN, message, sessionId),
                        )
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(action),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        try {
            val intent = Intent(action).setPackage(context.packageName)
            // FLAG_MUTABLE exists only on S+; pre-S PendingIntents are
            // mutable by default and the system callback fills extras in.
            val mutability = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or mutability
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        } catch (e: Exception) {
            context.unregisterReceiver(receiver)
            abandon(installer, sessionId)
            return InstallResult(
                InstallResultKind.FAILURE,
                "Cannot commit install session: ${e.message}",
            )
        } finally {
            session.close()
        }

        val final = withTimeoutOrNull(timeoutMillis) { result.await() }
            ?: InstallResult(
                InstallResultKind.UNKNOWN,
                "Timed out waiting for install result",
                sessionId,
            )
        try {
            context.unregisterReceiver(receiver)
        } catch (_: Exception) {
            // already unregistered
        }
        return final
    }

    private fun abandon(installer: PackageInstaller, sessionId: Int) {
        try {
            installer.abandonSession(sessionId)
        } catch (_: Exception) {
            // best effort
        }
    }

    companion object {
        private const val ACTION_PREFIX = "app.taiyoshi.INSTALL_RESULT"
        private const val DEFAULT_BUFFER_SIZE = 64 * 1024
    }
}
