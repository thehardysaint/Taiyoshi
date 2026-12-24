package app.taiyoshi

import android.app.Application
import android.util.Log
import app.taiyoshi.core.common.Logger
import app.taiyoshi.di.AppContainer
import app.taiyoshi.work.WorkManagerRefreshScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Android logcat-backed [Logger]. */
class AndroidLogger : Logger {
    override fun debug(tag: String, message: String) {
        Log.d(tag, message)
    }

    override fun info(tag: String, message: String) {
        Log.i(tag, message)
    }

    override fun warn(tag: String, message: String, throwable: Throwable?) {
        Log.w(tag, message, throwable)
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        Log.e(tag, message, throwable)
    }
}

class TaiyoshiApp : Application() {

    lateinit var container: AppContainer
        private set

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(
            context = this,
            logger = AndroidLogger(),
            backgroundScheduler = WorkManagerRefreshScheduler(this),
            applicationScope = applicationScope,
        )

        // Startup housekeeping: honor background + updater settings.
        applicationScope.launch {
            val backgroundEnabled = container.preferences.backgroundRefreshEnabled.first()
            if (backgroundEnabled) {
                container.backgroundScheduler.schedule()
            } else {
                container.backgroundScheduler.cancel()
            }

            // Mirror updater settings for the download pump + workers.
            container.preferences.wifiOnlyDownloads.collect {
                container.updaterSettings.wifiOnlyDownloads = it
            }
        }
        applicationScope.launch {
            container.preferences.downloadConcurrency.collect {
                container.updaterSettings.downloadConcurrency = it
                container.downloadQueue.maxConcurrent = it
            }
        }
        applicationScope.launch {
            container.preferences.autoDownloadUpdates.collect {
                container.updaterSettings.autoDownload = it
            }
        }
        applicationScope.launch {
            container.preferences.updateNotifications.collect {
                container.updaterSettings.updateNotifications = it
            }
        }
        applicationScope.launch {
            container.preferences.autoUpdateChecks.collect {
                container.updaterSettings.autoUpdateChecks = it
            }
        }
        applicationScope.launch {
            container.preferences.updateCheckIntervalHours.collect { hours ->
                container.updaterSettings.checkIntervalHours = hours
                if (container.updaterSettings.autoUpdateChecks) {
                    container.updateCheckScheduler.schedule(hours)
                }
            }
        }

        // Start the download pump and recover any interrupted queue.
        applicationScope.launch {
            container.downloadQueue.load()
            container.downloadCoordinator.start()
        }
    }

    override fun onTerminate() {
        // Not called on real devices; kept for completeness.
        container.close()
        super.onTerminate()
    }
}
