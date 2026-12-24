package app.taiyoshi.work

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.taiyoshi.MainActivity
import app.taiyoshi.TaiyoshiApp
import app.taiyoshi.domain.repositories.CatalogQuery
import app.taiyoshi.domain.updates.EnqueueResult
import app.taiyoshi.domain.updates.UpdateStatus
import app.taiyoshi.domain.updates.planInstall
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/**
 * Periodic automatic update check.
 *
 * - Refreshes indexes (last-known-good preserved on failure).
 * - Plans candidates against the current catalog + discovery.
 * - Notifies only when updates actually exist (and notifications are on).
 * - Optionally enqueues downloads (auto-download) — NEVER installs:
 *   installation always requires an explicit user action in-app.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as TaiyoshiApp).container
        val settings = container.updaterSettings
        if (!settings.autoUpdateChecks) return Result.success()

        return try {
            // 1. Refresh indexes — failures keep last-known-good data.
            container.repositoryManager.refreshAll()

            // 2. Discover + plan.
            val installed = container.discovery.discoverInstalledExtensions()
            val readers = container.discovery.discoverReaderApps()
            val repos = container.repositoryStore.getRepositories().associateBy { it.id.value }
            val catalog = container.repositoryStore.observeCachedExtensions().first()
            val assembled = CatalogQuery.assemble(catalog)
            val availableByPackage =
                assembled.associate { it.extension.packageName to it.extension }
            val duplicates = assembled.associate {
                it.extension.packageName to it.duplicateRepositoryIds
            }
            val candidates = container.updatePlanner.plan(
                installed = installed,
                availableByPackage = availableByPackage,
                repositories = repos,
                detectedReaders = readers,
                duplicatesByPackage = duplicates,
            )
            val eligible = candidates.filter { it.status == UpdateStatus.UPDATE_AVAILABLE }

            container.preferences.setLastUpdateCheckAt(System.currentTimeMillis())

            // 3. Notify (only real, verified-eligible updates).
            if (eligible.isNotEmpty() && settings.updateNotifications) {
                showAvailableNotification(applicationContext, eligible.size)
            }

            // 4. Auto-download (never auto-install).
            if (settings.autoDownload) {
                for (candidate in eligible) {
                    val plan = planInstall(candidate)
                    if (plan is app.taiyoshi.domain.updates.InstallPlanResult.Ready) {
                        container.downloadCoordinator.enqueue(
                            candidate.available.packageName,
                            plan.url,
                        )
                    }
                }
                container.downloadCoordinator.start()
            }

            Result.success()
        } catch (e: Exception) {
            // Recoverable: ask WorkManager to back off and retry.
            Result.retry()
        }
    }

    private fun showAvailableNotification(context: Context, count: Int) {
        if (!hasNotificationPermission(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(manager)

        val intent = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_DESTINATION, "update_center")
        val pending = PendingIntent.getActivity(
            context,
            1001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("$count extension update${if (count == 1) "" else "s"} available")
            .setContentText("Open the Update Center to review and install.")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun hasNotificationPermission(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel(manager: NotificationManager) {
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            val channel = android.app.NotificationChannel(
                CHANNEL_ID,
                "Update checks",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Notifications when new extension updates are found"
            }
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val UNIQUE_WORK = "update-check"
        const val CHANNEL_ID = "updates"
        const val NOTIFICATION_ID = 2001
    }
}

/**
 * Schedules/reschedules the periodic update check according to the
 * user's frequency setting. Interval changes re-enqueue with
 * UPDATE policy so the new period takes effect.
 */
class WorkManagerUpdateCheckScheduler(
    private val context: Context,
) : app.taiyoshi.domain.updates.UpdateCheckScheduler {

    override fun schedule(intervalHours: Long) {
        val hours = intervalHours.coerceIn(1L, 168L)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
            hours, TimeUnit.HOURS,
        ).setConstraints(constraints).build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UpdateCheckWorker.UNIQUE_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(UpdateCheckWorker.UNIQUE_WORK)
    }

    override fun isScheduled(): Boolean {
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(UpdateCheckWorker.UNIQUE_WORK)
            .get()
        return infos.any { !it.state.isFinished }
    }
}
