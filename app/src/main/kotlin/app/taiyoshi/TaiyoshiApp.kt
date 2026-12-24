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
        )

        // Startup housekeeping: clear staged APKs, honor background setting.
        container.installer.clearStaged()
        applicationScope.launch {
            val backgroundEnabled = container.preferences.backgroundRefreshEnabled.first()
            if (backgroundEnabled) {
                container.backgroundScheduler.schedule()
            } else {
                container.backgroundScheduler.cancel()
            }
        }
    }

    override fun onTerminate() {
        // Not called on real devices; kept for completeness.
        container.close()
        super.onTerminate()
    }
}
