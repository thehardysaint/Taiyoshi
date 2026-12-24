package app.taiyoshi.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.taiyoshi.TaiyoshiApp
import app.taiyoshi.domain.repositories.BackgroundRefreshScheduler
import app.taiyoshi.domain.repositories.RefreshOutcome
import java.util.concurrent.TimeUnit

/**
 * Periodic background refresh of all enabled repositories. Failures keep
 * last-known-good data (RepositoryManager guarantees that), so the worker
 * only asks for a retry on partial failure.
 */
class RepositoryRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as TaiyoshiApp).container
        val outcomes = container.repositoryManager.refreshAll()
        val failures = outcomes.filterIsInstance<RefreshOutcome.Failed>().size
        return if (failures == 0) Result.success() else Result.retry()
    }
}

class WorkManagerRefreshScheduler(
    private val context: Context,
) : BackgroundRefreshScheduler {

    override fun schedule() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<RepositoryRefreshWorker>(
            12, TimeUnit.HOURS,
        ).setConstraints(constraints).build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UNIQUE_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK)
    }

    override fun isScheduled(): Boolean {
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(UNIQUE_WORK)
            .get()
        return infos.any { !it.state.isFinished }
    }

    companion object {
        const val UNIQUE_WORK = "repository-refresh"
    }
}
