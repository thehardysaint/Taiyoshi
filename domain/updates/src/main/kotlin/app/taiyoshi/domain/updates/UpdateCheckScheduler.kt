package app.taiyoshi.domain.updates

/**
 * Port for scheduling periodic background update checks. The WorkManager
 * implementation lives in the app module; settings only talks to this.
 */
interface UpdateCheckScheduler {
    fun schedule(intervalHours: Long)

    fun cancel()

    fun isScheduled(): Boolean
}
