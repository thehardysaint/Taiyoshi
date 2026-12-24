package app.taiyoshi.domain.repositories

/**
 * Port for scheduling periodic repository refreshes outside the UI.
 * The app module implements this with WorkManager; tests use a fake.
 */
interface BackgroundRefreshScheduler {
    /** (Re)schedules periodic refresh; idempotent. */
    fun schedule()

    fun cancel()

    fun isScheduled(): Boolean
}
