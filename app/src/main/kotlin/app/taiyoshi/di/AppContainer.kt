package app.taiyoshi.di

import android.content.Context
import android.net.ConnectivityManager
import app.taiyoshi.core.common.Clock
import app.taiyoshi.core.common.DefaultAppDispatchers
import app.taiyoshi.core.common.Logger
import app.taiyoshi.core.database.TaiyoshiDatabase
import app.taiyoshi.core.network.HttpTransport
import app.taiyoshi.core.preferences.UserPreferences
import app.taiyoshi.data.creator.ProjectStore
import app.taiyoshi.data.discovery.PackageManagerExtensionDiscovery
import app.taiyoshi.data.download.ApkDownloadEngine
import app.taiyoshi.data.download.DownloadCoordinator
import app.taiyoshi.data.fetch.NetworkIndexFetcher
import app.taiyoshi.data.install.PackageInstallCoordinator
import app.taiyoshi.data.install.UpdatePipeline
import app.taiyoshi.data.prefs.DatastoreReaderSelection
import app.taiyoshi.data.store.RoomDownloadQueueStore
import app.taiyoshi.data.store.RoomRepositoryStore
import app.taiyoshi.data.store.RoomUpdateHistoryStore
import app.taiyoshi.domain.compatibility.CompatibilityRegistry
import app.taiyoshi.domain.creator.ProjectStorage
import app.taiyoshi.domain.extensions.InstalledExtensionDiscovery
import app.taiyoshi.domain.extensions.ReaderSelection
import app.taiyoshi.domain.repositories.BackgroundRefreshScheduler
import app.taiyoshi.domain.repositories.RepositoryManager
import app.taiyoshi.domain.repositories.RepositoryStore
import app.taiyoshi.domain.updates.DownloadQueue
import app.taiyoshi.domain.updates.UpdateHistoryStore
import app.taiyoshi.domain.updates.UpdatePlanner
import app.taiyoshi.work.WorkManagerUpdateCheckScheduler
import java.io.File
import kotlinx.coroutines.CoroutineScope

/**
 * Manual dependency container (no DI framework on purpose — the graph
 * is small, explicit, and trivially overridable in tests).
 *
 * Construction order matters: low-level core objects first, then data
 * implementations, then domain services built on top of them.
 */
class AppContainer(
    context: Context,
    val logger: Logger,
    val backgroundScheduler: BackgroundRefreshScheduler,
    val applicationScope: CoroutineScope,
) {
    private val appContext = context.applicationContext

    // Core
    val dispatchers = DefaultAppDispatchers
    val clock: Clock = Clock.System
    val preferences = UserPreferences(appContext)
    val database: TaiyoshiDatabase = TaiyoshiDatabase.get(appContext)
    val transport = HttpTransport()

    // Data implementations
    val repositoryStore: RepositoryStore =
        RoomRepositoryStore(database.repositoryDao(), database.cachedExtensionDao())
    val discovery: InstalledExtensionDiscovery = PackageManagerExtensionDiscovery(appContext)
    val projectStorage: ProjectStorage = ProjectStore(appContext)
    val readerSelection: ReaderSelection = DatastoreReaderSelection(preferences)

    // --- Updater (Milestone 3) --------------------------------------------
    val updateHistoryStore: UpdateHistoryStore =
        RoomUpdateHistoryStore(database.updateHistoryDao())

    val downloadQueue: DownloadQueue = DownloadQueue(
        store = RoomDownloadQueueStore(database.downloadQueueDao()),
        maxConcurrent = DownloadQueue.DEFAULT_MAX_CONCURRENT,
        clock = clock,
    )

    val apkDownloadEngine: ApkDownloadEngine = ApkDownloadEngine(
        transport = transport,
        downloadsDir = File(appContext.filesDir, "apk-downloads"),
    )

    /** Volatile settings mirror — cheap reads from the pump loop. */
    val updaterSettings = UpdaterSettings()

    val downloadCoordinator: DownloadCoordinator = DownloadCoordinator(
        queue = downloadQueue,
        engine = apkDownloadEngine,
        history = updateHistoryStore,
        scope = applicationScope,
        wifiOnly = { updaterSettings.wifiOnlyDownloads },
        isMetered = { updaterSettings.isMetered },
    )

    val installCoordinator: PackageInstallCoordinator =
        PackageInstallCoordinator(appContext)

    val updatePipeline: UpdatePipeline = UpdatePipeline(
        context = appContext,
        history = updateHistoryStore,
        installer = installCoordinator,
        now = clock::nowMillis,
    )

    val updateCheckScheduler = WorkManagerUpdateCheckScheduler(appContext)

    // Domain services
    val repositoryManager = RepositoryManager(
        store = repositoryStore,
        fetcher = NetworkIndexFetcher(transport),
        clock = clock,
    )
    val compatibilityRegistry = CompatibilityRegistry()
    val updatePlanner = UpdatePlanner(compatibilityRegistry)

    init {
        // Keep the settings mirror + network metering fresh.
        val connectivity =
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        updaterSettings.isMetered = try {
            connectivity?.isActiveNetworkMetered ?: false
        } catch (_: Exception) {
            false
        }
    }

    fun close() {
        downloadCoordinator.stop()
        database.close()
    }

    /** Live updater settings mirrored from DataStore for fast reads. */
    class UpdaterSettings {
        @Volatile var wifiOnlyDownloads: Boolean = false
        @Volatile var downloadConcurrency: Int = 2
        @Volatile var autoDownload: Boolean = false
        @Volatile var updateNotifications: Boolean = true
        @Volatile var autoUpdateChecks: Boolean = true
        @Volatile var checkIntervalHours: Long = 12L
        @Volatile var isMetered: Boolean = false
    }
}
